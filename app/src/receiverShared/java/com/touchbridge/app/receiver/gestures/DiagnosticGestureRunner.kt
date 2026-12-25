package com.touchbridge.app.receiver.gestures

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper

sealed interface GestureDispatchResult {
    data class Completed(val description: String) : GestureDispatchResult
    data class Cancelled(val description: String) : GestureDispatchResult
    data class Rejected(val reason: String) : GestureDispatchResult
}

data class GestureValidationResult(
    val isValid: Boolean,
    val errorReason: String? = null,
)

/**
 * Validates and dispatches single-stroke AccessibilityService gestures for M0 diagnostics.
 */
object DiagnosticGestureRunner {

    private const val MIN_DURATION_MS = 1L
    private const val MAX_DURATION_MS = 10_000L
    private const val DEFAULT_TAP_DURATION_MS = 60L

    fun validatePoint(
        x: Float,
        y: Float,
        maxWidth: Float? = null,
        maxHeight: Float? = null,
    ): GestureValidationResult {
        if (!x.isFinite() || !y.isFinite()) {
            return GestureValidationResult(false, "Gesture coordinates must be finite numbers.")
        }
        if (x < 0f || y < 0f) {
            return GestureValidationResult(false, "Gesture coordinates cannot be negative ($x, $y).")
        }
        if (maxWidth != null && maxWidth > 0f && x > maxWidth) {
            return GestureValidationResult(false, "X coordinate $x exceeds display width $maxWidth.")
        }
        if (maxHeight != null && maxHeight > 0f && y > maxHeight) {
            return GestureValidationResult(false, "Y coordinate $y exceeds display height $maxHeight.")
        }
        return GestureValidationResult(true)
    }

    fun validateDuration(durationMs: Long): GestureValidationResult {
        if (durationMs !in MIN_DURATION_MS..MAX_DURATION_MS) {
            return GestureValidationResult(
                false,
                "Gesture duration $durationMs ms must be between $MIN_DURATION_MS and $MAX_DURATION_MS ms."
            )
        }
        return GestureValidationResult(true)
    }

    fun dispatchTap(
        service: AccessibilityService,
        x: Float,
        y: Float,
        maxWidth: Float? = null,
        maxHeight: Float? = null,
        onResult: (GestureDispatchResult) -> Unit,
    ) {
        val pointCheck = validatePoint(x, y, maxWidth, maxHeight)
        if (!pointCheck.isValid) {
            onResult(GestureDispatchResult.Rejected(pointCheck.errorReason ?: "Invalid coordinates."))
            return
        }

        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, DEFAULT_TAP_DURATION_MS)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchInternal(service, gesture, "Tap at (${x.toInt()}, ${y.toInt()})", onResult)
    }

    fun dispatchSwipe(
        service: AccessibilityService,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long,
        maxWidth: Float? = null,
        maxHeight: Float? = null,
        onResult: (GestureDispatchResult) -> Unit,
    ) {
        val startCheck = validatePoint(startX, startY, maxWidth, maxHeight)
        if (!startCheck.isValid) {
            onResult(GestureDispatchResult.Rejected(startCheck.errorReason ?: "Invalid start point."))
            return
        }
        val endCheck = validatePoint(endX, endY, maxWidth, maxHeight)
        if (!endCheck.isValid) {
            onResult(GestureDispatchResult.Rejected(endCheck.errorReason ?: "Invalid end point."))
            return
        }
        val durationCheck = validateDuration(durationMs)
        if (!durationCheck.isValid) {
            onResult(GestureDispatchResult.Rejected(durationCheck.errorReason ?: "Invalid duration."))
            return
        }

        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchInternal(
            service = service,
            gesture = gesture,
            label = "Swipe (${startX.toInt()}, ${startY.toInt()}) -> (${endX.toInt()}, ${endY.toInt()}) in ${durationMs}ms",
            onResult = onResult,
        )
    }

    private fun dispatchInternal(
        service: AccessibilityService,
        gesture: GestureDescription,
        label: String,
        onResult: (GestureDispatchResult) -> Unit,
    ) {
        val callback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                onResult(GestureDispatchResult.Completed(label))
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                onResult(GestureDispatchResult.Cancelled(label))
            }
        }

        val accepted = service.dispatchGesture(gesture, callback, Handler(Looper.getMainLooper()))
        if (!accepted) {
            onResult(GestureDispatchResult.Rejected("AccessibilityService.dispatchGesture returned false."))
        }
    }
}
