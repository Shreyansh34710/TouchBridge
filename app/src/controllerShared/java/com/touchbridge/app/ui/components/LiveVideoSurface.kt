package com.touchbridge.app.ui.components

import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.touchbridge.app.core.streaming.MediaFramePacket
import kotlinx.coroutines.flow.SharedFlow
import java.util.concurrent.Executors

/**
 * Hardware-accelerated AVC (H.264) SurfaceView decoder for low-latency live screen mirroring.
 */
@Composable
fun LiveVideoSurface(
    videoWidthPx: Int,
    videoHeightPx: Int,
    framesFlow: SharedFlow<MediaFramePacket>,
    initialCodecConfig: () -> MediaFramePacket?,
    modifier: Modifier = Modifier,
    onSurfaceAttached: () -> Unit = {},
) {
    val controller = remember { H264SurfaceDecoderController() }
    val latestOnSurfaceAttached by rememberUpdatedState(onSurfaceAttached)

    LaunchedEffect(videoWidthPx, videoHeightPx) {
        if (videoWidthPx >= 2 && videoHeightPx >= 2) {
            controller.updateTargetDimensions(videoWidthPx, videoHeightPx, initialCodecConfig())
        }
    }

    LaunchedEffect(framesFlow) {
        framesFlow.collect { packet ->
            controller.enqueuePacket(packet, initialCodecConfig())
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            controller.release()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            SurfaceView(context).apply {
                holder.addCallback(
                    object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            controller.attachSurface(holder.surface, initialCodecConfig())
                            latestOnSurfaceAttached()
                        }

                        override fun surfaceChanged(
                            holder: SurfaceHolder,
                            format: Int,
                            width: Int,
                            height: Int,
                        ) {
                            controller.attachSurface(holder.surface, initialCodecConfig())
                            latestOnSurfaceAttached()
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            controller.detachSurface()
                        }
                    },
                )
            }
        },
    )
}

private class H264SurfaceDecoderController {
    private val executor = Executors.newSingleThreadExecutor()
    private val bufferInfo = MediaCodec.BufferInfo()

    @Volatile private var activeSurface: Surface? = null
    private var decoder: MediaCodec? = null
    private var configuredWidth = 0
    private var configuredHeight = 0
    private var targetWidth = 0
    private var targetHeight = 0
    private var configured = false

    fun attachSurface(surface: Surface, fallbackConfig: MediaFramePacket?) {
        executor.execute {
            activeSurface = surface
            if (targetWidth >= 2 && targetHeight >= 2) {
                reconfigureIfNeeded(targetWidth, targetHeight, fallbackConfig)
            }
        }
    }

    fun detachSurface() {
        executor.execute {
            activeSurface = null
            releaseDecoderLocked()
        }
    }

    fun updateTargetDimensions(width: Int, height: Int, fallbackConfig: MediaFramePacket?) {
        executor.execute {
            targetWidth = width
            targetHeight = height
            if (activeSurface?.isValid == true) {
                reconfigureIfNeeded(width, height, fallbackConfig)
            }
        }
    }

    fun enqueuePacket(packet: MediaFramePacket, fallbackConfig: MediaFramePacket?) {
        executor.execute {
            targetWidth = packet.widthPx
            targetHeight = packet.heightPx
            val surface = activeSurface ?: return@execute
            if (!surface.isValid) return@execute

            reconfigureIfNeeded(
                width = packet.widthPx,
                height = packet.heightPx,
                codecConfig = if (packet.isCodecConfig) packet else fallbackConfig,
            )

            val codec = decoder ?: return@execute
            if (!configured) return@execute

            feedAndDrain(codec, packet)
        }
    }

    private fun reconfigureIfNeeded(width: Int, height: Int, codecConfig: MediaFramePacket?) {
        val surface = activeSurface ?: return
        if (!surface.isValid || width < 2 || height < 2) return
        if (configured && configuredWidth == width && configuredHeight == height && decoder != null) {
            return
        }

        releaseDecoderLocked()
        runCatching {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
            val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, surface, null, 0)
            codec.start()
            decoder = codec
            configuredWidth = width
            configuredHeight = height
            configured = true
            if (codecConfig != null && codecConfig.payload.isNotEmpty()) {
                feedAndDrain(codec, codecConfig)
            }
        }.onFailure {
            releaseDecoderLocked()
        }
    }

    private fun feedAndDrain(codec: MediaCodec, packet: MediaFramePacket) {
        try {
            val inIdx = codec.dequeueInputBuffer(8_000L)
            if (inIdx >= 0) {
                val inBuf = codec.getInputBuffer(inIdx)
                if (inBuf != null) {
                    inBuf.clear()
                    val copyLen = minOf(inBuf.capacity(), packet.payload.size)
                    inBuf.put(packet.payload, 0, copyLen)
                    var codecFlags = 0
                    if (packet.isCodecConfig) codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_CODEC_CONFIG
                    if (packet.isKeyFrame) codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                    codec.queueInputBuffer(inIdx, 0, copyLen, packet.ptsUs, codecFlags)
                }
            }
            var outIdx = codec.dequeueOutputBuffer(bufferInfo, 0L)
            while (outIdx >= 0) {
                val render = bufferInfo.size > 0
                codec.releaseOutputBuffer(outIdx, render)
                outIdx = codec.dequeueOutputBuffer(bufferInfo, 0L)
            }
        } catch (_: Throwable) {
            // Reconfigure cleanly on next packet/keyframe.
            releaseDecoderLocked()
        }
    }

    private fun releaseDecoderLocked() {
        configured = false
        configuredWidth = 0
        configuredHeight = 0
        val codec = decoder
        decoder = null
        if (codec != null) {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }
    }

    fun release() {
        executor.execute {
            activeSurface = null
            releaseDecoderLocked()
        }
        executor.shutdown()
    }
}
