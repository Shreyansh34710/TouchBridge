package com.touchbridge.app.streaming.capture

import com.touchbridge.app.core.model.StreamQualityPreset
import com.touchbridge.app.core.streaming.MediaFramePacket
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LiveStreamRuntimeSnapshot(
    val streaming: Boolean = false,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val rotationDeg: Int = 0,
    val qualityPreset: StreamQualityPreset = StreamQualityPreset.BALANCED_720P,
    val lastReason: String? = null,
)

/**
 * In-process bridge linking ReceiverViewModel/ReceiverControlServer with MediaProjectionForegroundService
 * without storing Context references inside connectivity classes.
 */
object LiveStreamRuntimeBridge {

    interface Consumer {
        fun onStreamStarted(widthPx: Int, heightPx: Int, rotationDeg: Int, preset: StreamQualityPreset)
        fun onStreamGeometryChanged(widthPx: Int, heightPx: Int, rotationDeg: Int, preset: StreamQualityPreset)
        fun onEncodedFrame(packet: MediaFramePacket)
        fun onStreamStopped(reason: String)
    }

    private val lock = Any()
    @Volatile private var consumer: Consumer? = null
    @Volatile private var pendingRequestKeyframe: (() -> Unit)? = null

    private val _snapshot = MutableStateFlow(LiveStreamRuntimeSnapshot())
    val snapshot: StateFlow<LiveStreamRuntimeSnapshot> = _snapshot.asStateFlow()

    fun attachConsumer(c: Consumer?) {
        synchronized(lock) {
            consumer = c
        }
    }

    fun registerKeyframeTrigger(trigger: (() -> Unit)?) {
        pendingRequestKeyframe = trigger
    }

    fun requestKeyframe() {
        pendingRequestKeyframe?.invoke()
    }

    fun notifyStreamStarted(
        widthPx: Int,
        heightPx: Int,
        rotationDeg: Int,
        preset: StreamQualityPreset,
    ) {
        _snapshot.value = LiveStreamRuntimeSnapshot(
            streaming = true,
            widthPx = widthPx,
            heightPx = heightPx,
            rotationDeg = rotationDeg,
            qualityPreset = preset,
            lastReason = "Live stream encoding active (${widthPx}x$heightPx).",
        )
        consumer?.onStreamStarted(widthPx, heightPx, rotationDeg, preset)
    }

    fun notifyGeometryChanged(
        widthPx: Int,
        heightPx: Int,
        rotationDeg: Int,
        preset: StreamQualityPreset,
    ) {
        _snapshot.value = LiveStreamRuntimeSnapshot(
            streaming = true,
            widthPx = widthPx,
            heightPx = heightPx,
            rotationDeg = rotationDeg,
            qualityPreset = preset,
            lastReason = "Orientation/quality adapted (${widthPx}x$heightPx).",
        )
        consumer?.onStreamGeometryChanged(widthPx, heightPx, rotationDeg, preset)
    }

    fun publishFrame(packet: MediaFramePacket) {
        consumer?.onEncodedFrame(packet)
    }

    fun notifyStreamStopped(reason: String) {
        pendingRequestKeyframe = null
        _snapshot.value = _snapshot.value.copy(
            streaming = false,
            lastReason = reason,
        )
        consumer?.onStreamStopped(reason)
    }
}
