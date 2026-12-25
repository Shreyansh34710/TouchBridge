package com.touchbridge.app.streaming.capture

import com.touchbridge.app.core.model.DiagnosticStatus
import com.touchbridge.app.core.model.MediaProjectionDiagnosticState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Shared runtime state for MediaProjection foreground capture diagnostics.
 */
object MediaProjectionStateStore {
    private val _state = MutableStateFlow(MediaProjectionDiagnosticState())
    val state: StateFlow<MediaProjectionDiagnosticState> = _state.asStateFlow()

    fun updateNotificationPermission(granted: Boolean) {
        _state.update { it.copy(notificationPermissionGranted = granted) }
    }

    fun markStarting() {
        _state.update {
            it.copy(
                status = DiagnosticStatus.IN_PROGRESS,
                isCapturing = false,
                framesCaptured = 0L,
                lastFrameTimestampMs = null,
                statusMessage = "Starting MediaProjection foreground service...",
                lastError = null,
            )
        }
    }

    fun markActive(width: Int, height: Int, dpi: Int) {
        _state.update {
            it.copy(
                status = DiagnosticStatus.PASSED,
                isCapturing = true,
                captureWidth = width,
                captureHeight = height,
                captureDpi = dpi,
                statusMessage = "Capture active (${width}x$height @ ${dpi}dpi). Waiting for frames...",
                lastError = null,
            )
        }
    }

    fun recordFrame() {
        val now = System.currentTimeMillis()
        _state.update { current ->
            val nextCount = current.framesCaptured + 1L
            current.copy(
                status = DiagnosticStatus.PASSED,
                isCapturing = true,
                framesCaptured = nextCount,
                lastFrameTimestampMs = now,
                statusMessage = "Capture active (${current.captureWidth}x${current.captureHeight}): $nextCount frame(s) received.",
            )
        }
    }

    fun markStopped(reason: String) {
        _state.update {
            it.copy(
                status = DiagnosticStatus.STOPPED,
                isCapturing = false,
                statusMessage = reason,
            )
        }
    }

    fun markFailed(error: String) {
        _state.update {
            it.copy(
                status = DiagnosticStatus.FAILED,
                isCapturing = false,
                statusMessage = "MediaProjection capture failed.",
                lastError = error,
            )
        }
    }
}
