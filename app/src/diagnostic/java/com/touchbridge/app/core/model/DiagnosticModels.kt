package com.touchbridge.app.core.model

data class AccessibilityDiagnosticState(
    val isEnabledInSettings: Boolean = false,
    val isServiceConnected: Boolean = false,
    val canPerformGestures: Boolean = false,
    val gestureStatus: DiagnosticStatus = DiagnosticStatus.IDLE,
    val gestureMessage: String = "No test gesture dispatched yet.",
    val verifiedTargetHits: Int = 0,
    val lastTargetHitTimestampMs: Long? = null,
    val overlayVisible: Boolean = false,
    val overlayStatus: DiagnosticStatus = DiagnosticStatus.IDLE,
    val overlayMessage: String = "Overlay is hidden.",
    val overlayPositionX: Float = 0f,
    val overlayPositionY: Float = 0f,
    val overlayPassthroughHits: Int = 0,
    val lastError: String? = null,
)

data class NetworkDiagnosticState(
    val localIpv4Addresses: List<String> = emptyList(),
    val isListenerRunning: Boolean = false,
    val listenerPort: Int = 47832,
    val listenerHits: Int = 0,
    val listenerMessage: String = "Diagnostic echo listener is stopped.",
    val probeTargetHost: String = "127.0.0.1",
    val probeTargetPort: String = "47832",
    val probeStatus: DiagnosticStatus = DiagnosticStatus.IDLE,
    val lastProbeRttMs: Long? = null,
    val lastProbePeerInfo: String? = null,
    val probeMessage: String = "No reachability probe run yet.",
    val lastError: String? = null,
)
