package com.touchbridge.app.core.streaming

import com.touchbridge.app.core.model.StreamQualityPreset
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.nio.ByteBuffer
import kotlin.math.roundToInt

data class StreamQualitySpec(
    val preset: StreamQualityPreset,
    val maxLongSidePx: Int,
    val bitrateBps: Int,
    val fpsLimit: Int,
    val iFrameIntervalSec: Int = 1,
)

fun StreamQualityPreset.toStreamSpec(): StreamQualitySpec = when (this) {
    StreamQualityPreset.LOW_480P -> StreamQualitySpec(
        preset = this,
        maxLongSidePx = 854,
        bitrateBps = 2_000_000,
        fpsLimit = 30,
        iFrameIntervalSec = 1,
    )
    StreamQualityPreset.BALANCED_720P -> StreamQualitySpec(
        preset = this,
        maxLongSidePx = 1280,
        bitrateBps = 4_500_000,
        fpsLimit = 60,
        iFrameIntervalSec = 1,
    )
    StreamQualityPreset.HIGH_1080P -> StreamQualitySpec(
        preset = this,
        maxLongSidePx = 1920,
        bitrateBps = 8_000_000,
        fpsLimit = 60,
        iFrameIntervalSec = 1,
    )
}

enum class StreamControlAction {
    START,
    STOP,
    REQUEST_KEYFRAME,
    SET_QUALITY,
}

data class ScreenStreamClientState(
    val receiverSupportsScreenStream: Boolean = false,
    val active: Boolean = false,
    val consentPending: Boolean = false,
    val connectedToMediaSocket: Boolean = false,
    val mediaPort: Int = 0,
    val streamToken: String? = null,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val rotationDeg: Int = 0,
    val fpsLimit: Int = 60,
    val bitrateBps: Int = 4_500_000,
    val qualityPreset: StreamQualityPreset = StreamQualityPreset.BALANCED_720P,
    val liveFps: Int = 0,
    val liveKbps: Int = 0,
    val framesReceived: Long = 0L,
    val reason: String? = null,
)

data class MediaFramePacket(
    val widthPx: Int,
    val heightPx: Int,
    val rotationDeg: Int,
    val flags: Int,
    val ptsUs: Long,
    val payload: ByteArray,
) {
    val isCodecConfig: Boolean get() = (flags and MediaFrameWire.FLAG_CODEC_CONFIG) != 0
    val isKeyFrame: Boolean get() = (flags and MediaFrameWire.FLAG_KEY_FRAME) != 0

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MediaFramePacket) return false
        return widthPx == other.widthPx &&
            heightPx == other.heightPx &&
            rotationDeg == other.rotationDeg &&
            flags == other.flags &&
            ptsUs == other.ptsUs &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = widthPx
        result = 31 * result + heightPx
        result = 31 * result + rotationDeg
        result = 31 * result + flags
        result = 31 * result + ptsUs.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

object MediaFrameWire {
    const val MAGIC = 0x54424834 // 'TBH4'
    const val HEADER_BYTES = 28
    const val MAX_FRAME_PAYLOAD_BYTES = 2 * 1024 * 1024 // 2 MiB safety cap per encoded frame
    const val FLAG_CODEC_CONFIG = 1
    const val FLAG_KEY_FRAME = 2

    fun encodeHeader(packet: MediaFramePacket): ByteArray {
        require(packet.widthPx in 2..16_384 && packet.heightPx in 2..16_384) {
            "Invalid video frame dimensions ${packet.widthPx}x${packet.heightPx}"
        }
        require(packet.payload.size <= MAX_FRAME_PAYLOAD_BYTES) {
            "Encoded frame exceeds max cap: ${packet.payload.size}"
        }
        return ByteBuffer.allocate(HEADER_BYTES)
            .putInt(MAGIC)
            .putInt(packet.widthPx)
            .putInt(packet.heightPx)
            .putInt(packet.rotationDeg)
            .putInt(packet.flags)
            .putLong(packet.ptsUs)
            .putInt(packet.payload.size)
            .array()
    }

    fun writePacket(out: DataOutputStream, packet: MediaFramePacket) {
        require(packet.widthPx in 2..16_384 && packet.heightPx in 2..16_384) {
            "Invalid video frame dimensions ${packet.widthPx}x${packet.heightPx}"
        }
        require(packet.payload.size in 0..MAX_FRAME_PAYLOAD_BYTES) {
            "Frame payload size out of bounds: ${packet.payload.size}"
        }
        out.writeInt(MAGIC)
        out.writeInt(packet.widthPx)
        out.writeInt(packet.heightPx)
        out.writeInt(packet.rotationDeg)
        out.writeInt(packet.flags)
        out.writeLong(packet.ptsUs)
        out.writeInt(packet.payload.size)
        if (packet.payload.isNotEmpty()) {
            out.write(packet.payload)
        }
        out.flush()
    }

    fun readPacket(input: DataInputStream): MediaFramePacket {
        val magic = input.readInt()
        if (magic != MAGIC) {
            throw IllegalStateException("Unexpected media stream header magic=0x${magic.toString(16)}")
        }
        val width = input.readInt()
        val height = input.readInt()
        val rotation = input.readInt()
        val flags = input.readInt()
        val ptsUs = input.readLong()
        val len = input.readInt()

        if (width !in 2..16_384 || height !in 2..16_384) {
            throw IllegalStateException("Out-of-bounds stream frame resolution ${width}x$height")
        }
        if (len !in 0..MAX_FRAME_PAYLOAD_BYTES) {
            throw IllegalStateException("Out-of-bounds stream payload length $len")
        }
        val buf = ByteArray(len)
        if (len > 0) {
            input.readFully(buf)
        }
        return MediaFramePacket(
            widthPx = width,
            heightPx = height,
            rotationDeg = rotation,
            flags = flags,
            ptsUs = ptsUs,
            payload = buf,
        )
    }

    fun readLineBounded(input: DataInputStream, maxBytes: Int = 256): String {
        val bytes = ByteArray(maxBytes)
        var count = 0
        while (count < maxBytes) {
            val b = input.read()
            if (b == -1) throw EOFException("Stream ended during auth line read")
            if (b == '\n'.code) {
                return String(bytes, 0, count, Charsets.UTF_8).trimEnd('\r')
            }
            bytes[count++] = b.toByte()
        }
        throw IllegalStateException("Media stream auth line exceeded $maxBytes bytes")
    }
}

data class VideoViewportRect(
    val leftPx: Float,
    val topPx: Float,
    val widthPx: Float,
    val heightPx: Float,
)

data class NormalizedTouchPoint(
    val xNorm: Float,
    val yNorm: Float,
)

/**
 * Computes aspect-fit centered video bounds inside a container so letterbox/pillarbox margins
 * are excluded cleanly when rendering or mapping touch coordinates.
 */
fun computeAspectFitRect(
    containerWidthPx: Float,
    containerHeightPx: Float,
    videoWidthPx: Int,
    videoHeightPx: Int,
): VideoViewportRect {
    if (containerWidthPx <= 0f || containerHeightPx <= 0f || videoWidthPx <= 0 || videoHeightPx <= 0) {
        return VideoViewportRect(0f, 0f, containerWidthPx.coerceAtLeast(0f), containerHeightPx.coerceAtLeast(0f))
    }
    val containerAspect = containerWidthPx / containerHeightPx
    val videoAspect = videoWidthPx.toFloat() / videoHeightPx.toFloat()
    return if (videoAspect > containerAspect) {
        val w = containerWidthPx
        val h = (containerWidthPx / videoAspect).coerceAtLeast(1f)
        val top = (containerHeightPx - h) / 2f
        VideoViewportRect(leftPx = 0f, topPx = top, widthPx = w, heightPx = h)
    } else {
        val h = containerHeightPx
        val w = (containerHeightPx * videoAspect).coerceAtLeast(1f)
        val left = (containerWidthPx - w) / 2f
        VideoViewportRect(leftPx = left, topPx = 0f, widthPx = w, heightPx = h)
    }
}

/**
 * Maps container pointer coordinates to normalized [0f, 1f] coordinates inside the active
 * video rectangle, returning null if the tap falls outside the rendered video (inside letterbox).
 */
fun mapContainerTouchToNormalized(
    touchXPx: Float,
    touchYPx: Float,
    containerWidthPx: Float,
    containerHeightPx: Float,
    videoWidthPx: Int,
    videoHeightPx: Int,
    clampToEdge: Boolean = false,
): NormalizedTouchPoint? {
    val rect = computeAspectFitRect(containerWidthPx, containerHeightPx, videoWidthPx, videoHeightPx)
    if (rect.widthPx <= 0f || rect.heightPx <= 0f) return null
    val rawX = (touchXPx - rect.leftPx) / rect.widthPx
    val rawY = (touchYPx - rect.topPx) / rect.heightPx
    if (!clampToEdge && (rawX !in 0f..1f || rawY !in 0f..1f)) {
        return null
    }
    return NormalizedTouchPoint(
        xNorm = rawX.coerceIn(0f, 1f),
        yNorm = rawY.coerceIn(0f, 1f),
    )
}

fun scaleEvenStreamDimensions(displayWidth: Int, displayHeight: Int, maxLongSidePx: Int): Pair<Int, Int> {
    val safeW = displayWidth.coerceAtLeast(2)
    val safeH = displayHeight.coerceAtLeast(2)
    val longSide = maxOf(safeW, safeH)
    val scale = if (longSide > maxLongSidePx) maxLongSidePx.toFloat() / longSide.toFloat() else 1f
    val w = (((safeW * scale).roundToInt() / 2) * 2).coerceAtLeast(2)
    val h = (((safeH * scale).roundToInt() / 2) * 2).coerceAtLeast(2)
    return w to h
}
