package com.touchbridge.app.core.session

enum class SessionPhase(val label: String) {
    IDLE("Idle"),
    DISCOVERING("Discovering"),
    PAIRING("Pairing"),
    AWAITING_APPROVAL("Awaiting Approval"),
    CONNECTING("Connecting"),
    CONNECTED("Connected"),
    RECONNECTING("Reconnecting"),
    DISCONNECTING("Disconnecting"),
    DISCONNECTED("Disconnected"),
    REJECTED("Rejected"),
    ERROR("Error"),
}

sealed interface SessionState {
    val phase: SessionPhase

    val isConnected: Boolean
        get() = this is Connected

    val displayLabel: String
        get() = when (this) {
            Idle -> "Not Connected (Idle)"
            Discovering -> "Discovering Receivers"
            Pairing -> "Pairing Device"
            is AwaitingApproval -> if (verificationCode.isBlank()) {
                "Awaiting approval from $targetLabel"
            } else {
                "Awaiting approval ($verificationCode) from $targetLabel"
            }
            is Connecting -> "Connecting to $targetLabel"
            is Connected -> "Connected to $peerDeviceName"
            is Reconnecting -> "Reconnecting to $peerDeviceName (Attempt $attempt)"
            is Disconnecting -> "Disconnecting"
            is Disconnected -> if (reason.isBlank()) "Disconnected" else "Disconnected: $reason"
            is Rejected -> if (reason.isBlank()) "Pairing or session rejected" else "Rejected: $reason"
            is Error -> "Error: $reason"
        }

    data object Idle : SessionState {
        override val phase: SessionPhase = SessionPhase.IDLE
    }

    data object Discovering : SessionState {
        override val phase: SessionPhase = SessionPhase.DISCOVERING
    }

    data object Pairing : SessionState {
        override val phase: SessionPhase = SessionPhase.PAIRING
    }

    data class AwaitingApproval(
        val targetLabel: String,
        val verificationCode: String = "",
    ) : SessionState {
        override val phase: SessionPhase = SessionPhase.AWAITING_APPROVAL
    }

    data class Connecting(val targetLabel: String) : SessionState {
        override val phase: SessionPhase = SessionPhase.CONNECTING
    }

    data class Connected(
        val peerDeviceName: String,
        val sessionId: String,
        val authenticatedAtEpochMs: Long,
    ) : SessionState {
        override val phase: SessionPhase = SessionPhase.CONNECTED
    }

    data class Reconnecting(
        val peerDeviceName: String,
        val attempt: Int,
    ) : SessionState {
        override val phase: SessionPhase = SessionPhase.RECONNECTING
    }

    data class Disconnecting(val reason: String = "User requested disconnect") : SessionState {
        override val phase: SessionPhase = SessionPhase.DISCONNECTING
    }

    data class Disconnected(val reason: String = "Not connected") : SessionState {
        override val phase: SessionPhase = SessionPhase.DISCONNECTED
    }

    data class Rejected(val reason: String = "Rejected") : SessionState {
        override val phase: SessionPhase = SessionPhase.REJECTED
    }

    data class Error(
        val reason: String,
        val recoverable: Boolean = true,
    ) : SessionState {
        override val phase: SessionPhase = SessionPhase.ERROR
    }
}

data class SessionAuthProof(
    val sessionId: String,
    val peerDeviceName: String,
    val authenticated: Boolean,
)

/**
 * Receiver hardware/OS readiness kept strictly separate from SessionState.
 * Accessibility or network readiness never implies an active controller connection.
 */
data class ReceiverReadinessState(
    val accessibilityEnabledInSettings: Boolean = false,
    val accessibilityServiceConnected: Boolean = false,
    val canPerformGestures: Boolean = false,
    val notificationPermissionGranted: Boolean = true,
    val mediaProjectionActive: Boolean = false,
    val localNetworkAvailable: Boolean = false,
    val localIpv4Addresses: List<String> = emptyList(),
) {
    val isAccessibilityReady: Boolean
        get() = accessibilityEnabledInSettings && accessibilityServiceConnected && canPerformGestures

    val isReadyForSessionSetup: Boolean
        get() = isAccessibilityReady && localNetworkAvailable
}
