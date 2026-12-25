package com.touchbridge.app.core.model

enum class DiagnosticStatus {
    IDLE,
    IN_PROGRESS,
    PASSED,
    FAILED,
    UNAVAILABLE,
    STOPPED,
}

data class MediaProjectionDiagnosticState(
    val status: DiagnosticStatus = DiagnosticStatus.IDLE,
    val notificationPermissionGranted: Boolean = true,
    val isCapturing: Boolean = false,
    val framesCaptured: Long = 0L,
    val captureWidth: Int = 0,
    val captureHeight: Int = 0,
    val captureDpi: Int = 0,
    val lastFrameTimestampMs: Long? = null,
    val statusMessage: String = "Screen capture has not been requested.",
    val lastError: String? = null,
)
