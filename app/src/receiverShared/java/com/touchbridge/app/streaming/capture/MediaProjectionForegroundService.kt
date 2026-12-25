package com.touchbridge.app.streaming.capture

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.touchbridge.app.MainActivity
import com.touchbridge.app.R
import com.touchbridge.app.core.model.StreamQualityPreset
import com.touchbridge.app.core.streaming.MediaFramePacket
import com.touchbridge.app.core.streaming.MediaFrameWire
import com.touchbridge.app.core.streaming.scaleEvenStreamDimensions
import com.touchbridge.app.core.streaming.toStreamSpec
import kotlin.math.roundToInt

data class CaptureDimensions(
    val width: Int,
    val height: Int,
)

/**
 * Computes scaled even capture dimensions capped at maxLongSide (e.g., 1280 for ~720p).
 */
fun computeCaptureDimensions(
    displayWidth: Int,
    displayHeight: Int,
    maxLongSide: Int = 1280,
): CaptureDimensions {
    val safeW = displayWidth.coerceAtLeast(2)
    val safeH = displayHeight.coerceAtLeast(2)
    val longSide = maxOf(safeW, safeH)
    val scale = if (longSide > maxLongSide) maxLongSide.toFloat() / longSide.toFloat() else 1f
    val scaledW = ((safeW * scale).roundToInt() / 2) * 2
    val scaledH = ((safeH * scale).roundToInt() / 2) * 2
    return CaptureDimensions(
        width = scaledW.coerceAtLeast(2),
        height = scaledH.coerceAtLeast(2),
    )
}

/**
 * Foreground service managing a single-use MediaProjection diagnostic capture lifecycle.
 * Strictly registers MediaProjection.Callback before VirtualDisplay creation and releases
 * all resources when capture stops or permission is revoked.
 */
class MediaProjectionForegroundService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var imageThread: HandlerThread? = null
    private var videoEncoder: MediaCodec? = null
    private var encoderInputSurface: Surface? = null
    private var drainThread: HandlerThread? = null
    @Volatile private var isLiveStreaming = false
    @Volatile private var currentQualityPreset = StreamQualityPreset.BALANCED_720P
    @Volatile private var streamWidthPx = 0
    @Volatile private var streamHeightPx = 0
    @Volatile private var streamRotationDeg = 0
    private var callbackRegistered = false
    private var cleanedUp = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            cleanupResources("Capture stopped by system or user revocation.")
            stopForegroundAndSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_CAPTURE, ACTION_STOP_LIVE_STREAM -> {
                cleanupResources("Capture stopped by user.")
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }

            ACTION_START_CAPTURE -> {
                startForegroundWithNotification()
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = extractResultData(intent)
                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    MediaProjectionStateStore.markFailed("Missing or denied MediaProjection consent token.")
                    stopForegroundAndSelf()
                    return START_NOT_STICKY
                }
                startProjectionCapture(resultCode, resultData)
                return START_NOT_STICKY
            }

            ACTION_START_LIVE_STREAM -> {
                startForegroundWithNotification()
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = extractResultData(intent)
                val presetName = intent.getStringExtra(EXTRA_QUALITY_PRESET)
                currentQualityPreset = StreamQualityPreset.entries.firstOrNull { it.name == presetName }
                    ?: StreamQualityPreset.BALANCED_720P
                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    LiveStreamRuntimeBridge.notifyStreamStopped("MediaProjection consent denied or missing.")
                    stopForegroundAndSelf()
                    return START_NOT_STICKY
                }
                startProjectionLiveStream(resultCode, resultData)
                return START_NOT_STICKY
            }

            ACTION_UPDATE_STREAM_QUALITY -> {
                val presetName = intent.getStringExtra(EXTRA_QUALITY_PRESET)
                val nextPreset = StreamQualityPreset.entries.firstOrNull { it.name == presetName }
                if (nextPreset != null && isLiveStreaming) {
                    applyLiveQualityUpdate(nextPreset)
                }
                return START_NOT_STICKY
            }

            ACTION_REQUEST_KEYFRAME -> {
                requestEncoderSyncFrame()
                return START_NOT_STICKY
            }

            else -> {
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isLiveStreaming && mediaProjection != null) {
            reconfigureLiveEncoderForCurrentDisplay()
        }
    }

    override fun onDestroy() {
        if (!cleanedUp) {
            cleanupResources("Capture service destroyed.")
        }
        super.onDestroy()
    }

    private fun startForegroundWithNotification() {
        createNotificationChannel()
        val notification = buildNotification()
        val fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    private fun startProjectionCapture(resultCode: Int, resultData: Intent) {
        cleanupResources(updateStateReason = null)
        cleanedUp = false

        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = manager.getMediaProjection(resultCode, resultData)
            if (projection == null) {
                MediaProjectionStateStore.markFailed("MediaProjectionManager returned null.")
                stopForegroundAndSelf()
                return
            }

            mediaProjection = projection
            projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))
            callbackRegistered = true

            val (displayW, displayH, dpi) = getDisplayMetrics()
            val target = computeCaptureDimensions(displayW, displayH)

            val thread = HandlerThread("TouchBridgeCaptureDiag").apply { start() }
            imageThread = thread
            val imageHandler = Handler(thread.looper)

            val reader = ImageReader.newInstance(target.width, target.height, PixelFormat.RGBA_8888, 2)
            reader.setOnImageAvailableListener({ r ->
                val image = try {
                    r.acquireLatestImage()
                } catch (_: IllegalStateException) {
                    null
                }
                if (image != null) {
                    // Never read, store, or log pixel buffer contents.
                    image.close()
                    MediaProjectionStateStore.recordFrame()
                }
            }, imageHandler)
            imageReader = reader

            virtualDisplay = projection.createVirtualDisplay(
                VIRTUAL_DISPLAY_NAME,
                target.width,
                target.height,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                imageHandler,
            )

            MediaProjectionStateStore.markActive(target.width, target.height, dpi)
        } catch (t: Throwable) {
            cleanupResources(updateStateReason = null)
            MediaProjectionStateStore.markFailed(
                "${t.javaClass.simpleName}: ${t.message ?: "Unable to start MediaProjection."}"
            )
            stopForegroundAndSelf()
        }
    }

    private fun startProjectionLiveStream(resultCode: Int, resultData: Intent) {
        cleanupResources(updateStateReason = null)
        cleanedUp = false

        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = manager.getMediaProjection(resultCode, resultData)
            if (projection == null) {
                LiveStreamRuntimeBridge.notifyStreamStopped("MediaProjectionManager returned null.")
                stopForegroundAndSelf()
                return
            }

            mediaProjection = projection
            projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))
            callbackRegistered = true

            val (displayW, displayH, dpi) = getDisplayMetrics()
            val rotDeg = getDisplayRotationDegrees()
            val spec = currentQualityPreset.toStreamSpec()
            val (targetW, targetH) = scaleEvenStreamDimensions(displayW, displayH, spec.maxLongSidePx)

            startH264VirtualDisplayPipeline(projection, targetW, targetH, dpi, rotDeg, spec, isReconfigure = false)
            LiveStreamRuntimeBridge.registerKeyframeTrigger { requestEncoderSyncFrame() }
        } catch (t: Throwable) {
            val msg = "${t.javaClass.simpleName}: ${t.message ?: "Unable to start live stream."}"
            Log.w("TouchBridgeMP", "Live stream startup failed: $msg")
            cleanupResources(updateStateReason = msg)
            LiveStreamRuntimeBridge.notifyStreamStopped(msg)
            stopForegroundAndSelf()
        }
    }

    private fun startH264VirtualDisplayPipeline(
        projection: MediaProjection,
        targetW: Int,
        targetH: Int,
        dpi: Int,
        rotDeg: Int,
        spec: com.touchbridge.app.core.streaming.StreamQualitySpec,
        isReconfigure: Boolean,
    ) {
        stopEncoderAndDisplayOnly()

        val codec = createAvcEncoder(targetW, targetH, spec.bitrateBps, spec.fpsLimit, spec.iFrameIntervalSec)
        val inputSurface = codec.createInputSurface()
        codec.start()

        val vDisplay = projection.createVirtualDisplay(
            LIVE_VIRTUAL_DISPLAY_NAME,
            targetW,
            targetH,
            dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            inputSurface,
            null,
            null,
        )

        videoEncoder = codec
        encoderInputSurface = inputSurface
        virtualDisplay = vDisplay
        streamWidthPx = targetW
        streamHeightPx = targetH
        streamRotationDeg = rotDeg
        isLiveStreaming = true

        val thread = HandlerThread("TouchBridgeH264Drain").apply { start() }
        drainThread = thread
        Handler(thread.looper).post {
            drainEncoderLoop(codec, targetW, targetH, rotDeg)
        }

        if (isReconfigure) {
            LiveStreamRuntimeBridge.notifyGeometryChanged(targetW, targetH, rotDeg, spec.preset)
        } else {
            LiveStreamRuntimeBridge.notifyStreamStarted(targetW, targetH, rotDeg, spec.preset)
        }
    }

    private fun createAvcEncoder(
        width: Int,
        height: Int,
        bitrateBps: Int,
        fps: Int,
        iFrameIntervalSec: Int,
    ): MediaCodec {
        fun baseFormat(includeLowLatency: Boolean): MediaFormat {
            return MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, iFrameIntervalSec)
                setInteger(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
                if (includeLowLatency) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        setInteger(MediaFormat.KEY_LATENCY, 0)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                    }
                }
            }
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        return try {
            codec.configure(baseFormat(includeLowLatency = true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec
        } catch (_: Throwable) {
            runCatching { codec.release() }
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(baseFormat(includeLowLatency = false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
        }
    }

    private fun drainEncoderLoop(codec: MediaCodec, width: Int, height: Int, rotDeg: Int) {
        val info = MediaCodec.BufferInfo()
        while (isLiveStreaming && videoEncoder === codec) {
            val outIndex = try {
                codec.dequeueOutputBuffer(info, 20_000L)
            } catch (_: Throwable) {
                break
            }
            if (outIndex >= 0) {
                try {
                    if (info.size > 0) {
                        val buf = codec.getOutputBuffer(outIndex)
                        if (buf != null) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val payload = ByteArray(info.size)
                            buf.get(payload)
                            var flags = 0
                            if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                flags = flags or MediaFrameWire.FLAG_CODEC_CONFIG
                            }
                            if ((info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) {
                                flags = flags or MediaFrameWire.FLAG_KEY_FRAME
                            }
                            LiveStreamRuntimeBridge.publishFrame(
                                MediaFramePacket(
                                    widthPx = width,
                                    heightPx = height,
                                    rotationDeg = rotDeg,
                                    flags = flags,
                                    ptsUs = info.presentationTimeUs,
                                    payload = payload,
                                ),
                            )
                        }
                    }
                } finally {
                    runCatching { codec.releaseOutputBuffer(outIndex, false) }
                }
            }
        }
    }

    private fun applyLiveQualityUpdate(nextPreset: StreamQualityPreset) {
        val projection = mediaProjection ?: return
        val prevPreset = currentQualityPreset
        currentQualityPreset = nextPreset
        val spec = nextPreset.toStreamSpec()
        val (displayW, displayH, dpi) = getDisplayMetrics()
        val rotDeg = getDisplayRotationDegrees()
        val (nextW, nextH) = scaleEvenStreamDimensions(displayW, displayH, spec.maxLongSidePx)
        if (nextW == streamWidthPx && nextH == streamHeightPx && prevPreset.toStreamSpec().fpsLimit == spec.fpsLimit) {
            val bundle = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, spec.bitrateBps)
            }
            runCatching { videoEncoder?.setParameters(bundle) }
            LiveStreamRuntimeBridge.notifyGeometryChanged(nextW, nextH, rotDeg, nextPreset)
            requestEncoderSyncFrame()
        } else {
            runCatching {
                startH264VirtualDisplayPipeline(projection, nextW, nextH, dpi, rotDeg, spec, isReconfigure = true)
            }
        }
    }

    private fun reconfigureLiveEncoderForCurrentDisplay() {
        val projection = mediaProjection ?: return
        val (displayW, displayH, dpi) = getDisplayMetrics()
        val rotDeg = getDisplayRotationDegrees()
        val spec = currentQualityPreset.toStreamSpec()
        val (nextW, nextH) = scaleEvenStreamDimensions(displayW, displayH, spec.maxLongSidePx)
        if (nextW == streamWidthPx && nextH == streamHeightPx && rotDeg == streamRotationDeg) {
            return
        }
        runCatching {
            startH264VirtualDisplayPipeline(projection, nextW, nextH, dpi, rotDeg, spec, isReconfigure = true)
        }
    }

    private fun requestEncoderSyncFrame() {
        val codec = videoEncoder ?: return
        val bundle = Bundle().apply {
            putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
        }
        runCatching { codec.setParameters(bundle) }
    }

    private fun stopEncoderAndDisplayOnly() {
        isLiveStreaming = false
        try {
            virtualDisplay?.release()
        } catch (_: Throwable) {
        }
        virtualDisplay = null

        try {
            videoEncoder?.stop()
        } catch (_: Throwable) {
        }
        try {
            videoEncoder?.release()
        } catch (_: Throwable) {
        }
        videoEncoder = null

        try {
            encoderInputSurface?.release()
        } catch (_: Throwable) {
        }
        encoderInputSurface = null

        try {
            drainThread?.quitSafely()
        } catch (_: Throwable) {
        }
        drainThread = null
    }

    private fun cleanupResources(updateStateReason: String?) {
        if (cleanedUp && updateStateReason == null) return
        cleanedUp = true

        val wasLive = isLiveStreaming
        stopEncoderAndDisplayOnly()

        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
        } catch (_: Throwable) {
        }
        imageReader = null

        try {
            imageThread?.quitSafely()
        } catch (_: Throwable) {
        }
        imageThread = null

        val projection = mediaProjection
        if (projection != null) {
            if (callbackRegistered) {
                try {
                    projection.unregisterCallback(projectionCallback)
                } catch (_: Throwable) {
                }
                callbackRegistered = false
            }
            try {
                projection.stop()
            } catch (_: Throwable) {
            }
        }
        mediaProjection = null

        if (updateStateReason != null) {
            MediaProjectionStateStore.markStopped(updateStateReason)
            if (wasLive) {
                LiveStreamRuntimeBridge.notifyStreamStopped(updateStateReason)
            }
        }
    }

    private fun getDisplayRotationDegrees(): Int {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val rot = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        return when (rot) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.capture_notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.capture_notification_channel_desc)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, MediaProjectionForegroundService::class.java).apply {
                action = ACTION_STOP_CAPTURE
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(getString(R.string.capture_notification_title))
            .setContentText(getString(R.string.capture_notification_text))
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(0, getString(R.string.capture_notification_stop), stopIntent)
            .build()
    }

    private fun getDisplayMetrics(): Triple<Int, Int, Int> {
        val dm = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        if (display != null) {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            display.getRealMetrics(metrics)
            var w = metrics.widthPixels
            var h = metrics.heightPixels
            val dpi = metrics.densityDpi
            if (w > 0 && h > 0) {
                // On some devices (e.g., Samsung One UI), non-visual Service contexts report
                // unrotated physical panel dimensions even when display.rotation is 90°/270°.
                val rot = display.rotation
                val mode = display.mode
                val isRotated = rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270
                val naturalPortrait = mode.physicalWidth < mode.physicalHeight
                val naturalLandscape = mode.physicalWidth > mode.physicalHeight
                if (isRotated && ((naturalPortrait && w < h) || (naturalLandscape && w > h))) {
                    val tmp = w
                    w = h
                    h = tmp
                }
                return Triple(w, h, dpi)
            }
        }
        val windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dpi = resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            Triple(bounds.width(), bounds.height(), dpi)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
        }
    }

    private fun extractResultData(intent: Intent): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
    }

    companion object {
        private const val CHANNEL_ID = "touchbridge_capture_diagnostic"
        private const val NOTIFICATION_ID = 4101
        private const val VIRTUAL_DISPLAY_NAME = "TouchBridgeDiagnosticDisplay"
        private const val LIVE_VIRTUAL_DISPLAY_NAME = "TouchBridgeLiveStreamDisplay"

        const val ACTION_START_CAPTURE = "com.touchbridge.app.action.START_DIAG_CAPTURE"
        const val ACTION_STOP_CAPTURE = "com.touchbridge.app.action.STOP_DIAG_CAPTURE"
        const val ACTION_START_LIVE_STREAM = "com.touchbridge.app.action.START_LIVE_STREAM"
        const val ACTION_STOP_LIVE_STREAM = "com.touchbridge.app.action.STOP_LIVE_STREAM"
        const val ACTION_UPDATE_STREAM_QUALITY = "com.touchbridge.app.action.UPDATE_STREAM_QUALITY"
        const val ACTION_REQUEST_KEYFRAME = "com.touchbridge.app.action.REQUEST_STREAM_KEYFRAME"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val EXTRA_QUALITY_PRESET = "extra_quality_preset"

        fun createStartIntent(context: Context, resultCode: Int, resultData: Intent): Intent {
            return Intent(context, MediaProjectionForegroundService::class.java).apply {
                action = ACTION_START_CAPTURE
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
            }
        }

        fun createStopIntent(context: Context): Intent {
            return Intent(context, MediaProjectionForegroundService::class.java).apply {
                action = ACTION_STOP_CAPTURE
            }
        }

        fun createStartLiveStreamIntent(
            context: Context,
            resultCode: Int,
            resultData: Intent,
            qualityPreset: StreamQualityPreset,
        ): Intent {
            return Intent(context, MediaProjectionForegroundService::class.java).apply {
                action = ACTION_START_LIVE_STREAM
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
                putExtra(EXTRA_QUALITY_PRESET, qualityPreset.name)
            }
        }

        fun createStopLiveStreamIntent(context: Context): Intent {
            return Intent(context, MediaProjectionForegroundService::class.java).apply {
                action = ACTION_STOP_LIVE_STREAM
            }
        }

        fun createUpdateStreamQualityIntent(context: Context, qualityPreset: StreamQualityPreset): Intent {
            return Intent(context, MediaProjectionForegroundService::class.java).apply {
                action = ACTION_UPDATE_STREAM_QUALITY
                putExtra(EXTRA_QUALITY_PRESET, qualityPreset.name)
            }
        }

        fun createRequestKeyframeIntent(context: Context): Intent {
            return Intent(context, MediaProjectionForegroundService::class.java).apply {
                action = ACTION_REQUEST_KEYFRAME
            }
        }
    }
}
