package com.touchbridge.app.core.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface SessionTransitionResult {
    data class Accepted(val newState: SessionState) : SessionTransitionResult
    data class Rejected(
        val currentState: SessionState,
        val attemptedPhase: SessionPhase,
        val reason: String,
    ) : SessionTransitionResult
}

/**
 * Thread-safe deterministic state machine governing TouchBridge session lifecycle.
 * Prevents entering Connected without explicit authentication proof from Connecting or Reconnecting.
 */
class SessionStateMachine(initialState: SessionState = SessionState.Idle) {

    init {
        require(initialState !is SessionState.Connected) {
            "SessionStateMachine cannot initialize directly in Connected state."
        }
    }

    private val lock = Any()
    private val _state = MutableStateFlow(initialState)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    fun transitionTo(target: SessionState): SessionTransitionResult {
        synchronized(lock) {
            val current = _state.value
            if (target is SessionState.Connected) {
                return SessionTransitionResult.Rejected(
                    currentState = current,
                    attemptedPhase = target.phase,
                    reason = "Connected state requires authenticateAndConnect() with valid proof.",
                )
            }

            if (target is SessionState.Error && target.reason.isBlank()) {
                return SessionTransitionResult.Rejected(
                    currentState = current,
                    attemptedPhase = target.phase,
                    reason = "Error state requires a non-blank reason.",
                )
            }

            if (target is SessionState.AwaitingApproval && target.targetLabel.isBlank()) {
                return SessionTransitionResult.Rejected(
                    currentState = current,
                    attemptedPhase = target.phase,
                    reason = "AwaitingApproval state requires a non-blank target label.",
                )
            }

            if (target is SessionState.Rejected && target.reason.isBlank()) {
                return SessionTransitionResult.Rejected(
                    currentState = current,
                    attemptedPhase = target.phase,
                    reason = "Rejected state requires a non-blank reason.",
                )
            }

            if (target is SessionState.Connecting && target.targetLabel.isBlank()) {
                return SessionTransitionResult.Rejected(
                    currentState = current,
                    attemptedPhase = target.phase,
                    reason = "Connecting state requires a non-blank target label.",
                )
            }

            if (target is SessionState.Reconnecting && target.attempt < 1) {
                return SessionTransitionResult.Rejected(
                    currentState = current,
                    attemptedPhase = target.phase,
                    reason = "Reconnecting attempt must be >= 1.",
                )
            }

            val allowed = ALLOWED_TRANSITIONS[current.phase].orEmpty()
            if (target.phase !in allowed) {
                return SessionTransitionResult.Rejected(
                    currentState = current,
                    attemptedPhase = target.phase,
                    reason = "Invalid transition from ${current.phase} to ${target.phase}.",
                )
            }

            _state.value = target
            return SessionTransitionResult.Accepted(target)
        }
    }

    fun authenticateAndConnect(
        proof: SessionAuthProof,
        timestampEpochMs: Long = System.currentTimeMillis(),
    ): SessionTransitionResult {
        synchronized(lock) {
            val current = _state.value
            if (current.phase != SessionPhase.CONNECTING && current.phase != SessionPhase.RECONNECTING) {
                return SessionTransitionResult.Rejected(
                    currentState = current,
                    attemptedPhase = SessionPhase.CONNECTED,
                    reason = "Cannot enter Connected from ${current.phase}; must be Connecting or Reconnecting.",
                )
            }
            if (!proof.authenticated) {
                return SessionTransitionResult.Rejected(
                    currentState = current,
                    attemptedPhase = SessionPhase.CONNECTED,
                    reason = "Authentication proof is not verified.",
                )
            }
            if (proof.sessionId.isBlank() || proof.peerDeviceName.isBlank()) {
                return SessionTransitionResult.Rejected(
                    currentState = current,
                    attemptedPhase = SessionPhase.CONNECTED,
                    reason = "Authenticated session requires non-blank sessionId and peerDeviceName.",
                )
            }

            val connected = SessionState.Connected(
                peerDeviceName = proof.peerDeviceName.trim(),
                sessionId = proof.sessionId.trim(),
                authenticatedAtEpochMs = timestampEpochMs,
            )
            _state.value = connected
            return SessionTransitionResult.Accepted(connected)
        }
    }

    fun disconnect(reason: String = "Disconnected"): SessionTransitionResult {
        synchronized(lock) {
            val current = _state.value
            if (current.phase == SessionPhase.IDLE || current.phase == SessionPhase.DISCONNECTED) {
                return SessionTransitionResult.Rejected(
                    currentState = current,
                    attemptedPhase = SessionPhase.DISCONNECTING,
                    reason = "No active or pending session to disconnect.",
                )
            }
            if (current.phase == SessionPhase.ERROR || current.phase == SessionPhase.REJECTED) {
                val disconnected = SessionState.Disconnected(reason)
                _state.value = disconnected
                return SessionTransitionResult.Accepted(disconnected)
            }

            if (current.phase != SessionPhase.DISCONNECTING) {
                val allowed = ALLOWED_TRANSITIONS[current.phase].orEmpty()
                if (SessionPhase.DISCONNECTING !in allowed && SessionPhase.DISCONNECTED !in allowed) {
                    return SessionTransitionResult.Rejected(
                        currentState = current,
                        attemptedPhase = SessionPhase.DISCONNECTING,
                        reason = "Cannot disconnect from ${current.phase}.",
                    )
                }
            }

            val disconnected = SessionState.Disconnected(reason)
            _state.value = disconnected
            return SessionTransitionResult.Accepted(disconnected)
        }
    }

    fun fail(reason: String, recoverable: Boolean = true): SessionTransitionResult {
        return transitionTo(SessionState.Error(reason = reason, recoverable = recoverable))
    }

    fun resetToIdle(): SessionTransitionResult {
        return transitionTo(SessionState.Idle)
    }

    companion object {
        private val ALLOWED_TRANSITIONS: Map<SessionPhase, Set<SessionPhase>> = mapOf(
            SessionPhase.IDLE to setOf(
                SessionPhase.DISCOVERING,
                SessionPhase.PAIRING,
                SessionPhase.AWAITING_APPROVAL,
                SessionPhase.CONNECTING,
                SessionPhase.ERROR,
            ),
            SessionPhase.DISCOVERING to setOf(
                SessionPhase.PAIRING,
                SessionPhase.AWAITING_APPROVAL,
                SessionPhase.CONNECTING,
                SessionPhase.DISCONNECTING,
                SessionPhase.DISCONNECTED,
                SessionPhase.IDLE,
                SessionPhase.ERROR,
            ),
            SessionPhase.PAIRING to setOf(
                SessionPhase.AWAITING_APPROVAL,
                SessionPhase.CONNECTING,
                SessionPhase.REJECTED,
                SessionPhase.DISCONNECTING,
                SessionPhase.DISCONNECTED,
                SessionPhase.IDLE,
                SessionPhase.ERROR,
            ),
            SessionPhase.AWAITING_APPROVAL to setOf(
                SessionPhase.PAIRING,
                SessionPhase.CONNECTING,
                SessionPhase.REJECTED,
                SessionPhase.DISCONNECTING,
                SessionPhase.DISCONNECTED,
                SessionPhase.IDLE,
                SessionPhase.ERROR,
            ),
            SessionPhase.CONNECTING to setOf(
                SessionPhase.AWAITING_APPROVAL,
                SessionPhase.REJECTED,
                SessionPhase.DISCONNECTING,
                SessionPhase.DISCONNECTED,
                SessionPhase.IDLE,
                SessionPhase.ERROR,
            ),
            SessionPhase.CONNECTED to setOf(
                SessionPhase.RECONNECTING,
                SessionPhase.DISCONNECTING,
                SessionPhase.DISCONNECTED,
                SessionPhase.REJECTED,
                SessionPhase.ERROR,
            ),
            SessionPhase.RECONNECTING to setOf(
                SessionPhase.AWAITING_APPROVAL,
                SessionPhase.RECONNECTING,
                SessionPhase.REJECTED,
                SessionPhase.DISCONNECTING,
                SessionPhase.DISCONNECTED,
                SessionPhase.IDLE,
                SessionPhase.ERROR,
            ),
            SessionPhase.DISCONNECTING to setOf(
                SessionPhase.DISCONNECTED,
                SessionPhase.IDLE,
                SessionPhase.ERROR,
            ),
            SessionPhase.DISCONNECTED to setOf(
                SessionPhase.IDLE,
                SessionPhase.DISCOVERING,
                SessionPhase.PAIRING,
                SessionPhase.AWAITING_APPROVAL,
                SessionPhase.CONNECTING,
                SessionPhase.ERROR,
            ),
            SessionPhase.REJECTED to setOf(
                SessionPhase.IDLE,
                SessionPhase.DISCOVERING,
                SessionPhase.PAIRING,
                SessionPhase.CONNECTING,
                SessionPhase.DISCONNECTED,
                SessionPhase.ERROR,
            ),
            SessionPhase.ERROR to setOf(
                SessionPhase.IDLE,
                SessionPhase.DISCONNECTED,
                SessionPhase.DISCOVERING,
                SessionPhase.PAIRING,
                SessionPhase.CONNECTING,
            ),
        )
    }
}
