package com.touchbridge.app.core.control

import kotlin.math.hypot

sealed interface FullScreenHoldEvent {
    data object None : FullScreenHoldEvent
    data object ToggleFullScreen : FullScreenHoldEvent
    data class RemoteTap(val xPx: Float, val yPx: Float) : FullScreenHoldEvent
    data class RemoteLongPress(val xPx: Float, val yPx: Float) : FullScreenHoldEvent
}

/**
 * Pure, clock-injectable single-finger gesture recognizer distinguishing:
 * - Short tap (< longPressMinMs) -> RemoteTap on release
 * - Medium stationary hold (longPressMinMs until holdDurationMs) -> RemoteLongPress on release
 * - Continuous stationary hold (>= holdDurationMs, default 10s) -> single ToggleFullScreen
 *   consumed locally without dispatching any remote tap or long press.
 * - Pointer movement beyond touchSlopPx -> cancels pending hold so drags/swipes pass through.
 */
class FullScreenHoldRecognizer(
    val holdDurationMs: Long = DEFAULT_HOLD_DURATION_MS,
    val longPressMinMs: Long = DEFAULT_LONG_PRESS_MIN_MS,
    val touchSlopPx: Float = DEFAULT_TOUCH_SLOP_PX,
) {
    private var active = false
    private var moved = false
    private var toggledThisPress = false
    private var downX = 0f
    private var downY = 0f
    private var downTimeMs = 0L

    var progress: Float = 0f
        private set

    val isHolding: Boolean
        get() = active && !moved

    fun onDown(xPx: Float, yPx: Float, nowMs: Long) {
        active = true
        moved = false
        toggledThisPress = false
        downX = xPx
        downY = yPx
        downTimeMs = nowMs
        progress = 0f
    }

    fun onMove(xPx: Float, yPx: Float, nowMs: Long): FullScreenHoldEvent {
        if (!active) return FullScreenHoldEvent.None
        val dist = hypot((xPx - downX).toDouble(), (yPx - downY).toDouble()).toFloat()
        if (dist > touchSlopPx) {
            moved = true
            progress = 0f
            return FullScreenHoldEvent.None
        }
        return onTick(nowMs)
    }

    fun onTick(nowMs: Long): FullScreenHoldEvent {
        if (!active || moved || toggledThisPress) {
            return FullScreenHoldEvent.None
        }
        val elapsed = (nowMs - downTimeMs).coerceAtLeast(0L)
        progress = (elapsed.toFloat() / holdDurationMs.toFloat()).coerceIn(0f, 1f)
        if (elapsed >= holdDurationMs) {
            toggledThisPress = true
            progress = 0f
            return FullScreenHoldEvent.ToggleFullScreen
        }
        return FullScreenHoldEvent.None
    }

    fun onUp(nowMs: Long): FullScreenHoldEvent {
        if (!active) return FullScreenHoldEvent.None
        val wasMoved = moved
        val wasToggled = toggledThisPress
        val elapsed = (nowMs - downTimeMs).coerceAtLeast(0L)
        val x = downX
        val y = downY
        reset()

        if (wasToggled || wasMoved) {
            return FullScreenHoldEvent.None
        }
        return if (elapsed >= longPressMinMs) {
            FullScreenHoldEvent.RemoteLongPress(x, y)
        } else {
            FullScreenHoldEvent.RemoteTap(x, y)
        }
    }

    fun onCancel() {
        reset()
    }

    private fun reset() {
        active = false
        moved = false
        toggledThisPress = false
        downX = 0f
        downY = 0f
        downTimeMs = 0L
        progress = 0f
    }

    companion object {
        const val DEFAULT_HOLD_DURATION_MS = 10_000L
        const val DEFAULT_LONG_PRESS_MIN_MS = 500L
        const val DEFAULT_TOUCH_SLOP_PX = 24f
    }
}
