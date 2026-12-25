package com.touchbridge.app.core.control

import com.touchbridge.app.core.connectivity.ControlMessage
import com.touchbridge.app.core.connectivity.ControlProtocolConstants
import com.touchbridge.app.core.connectivity.ProtocolErrorCode
import com.touchbridge.app.core.connectivity.RemoteInputAction

data class CoalescedPointerMove(
    val latestSeq: Long,
    val dxNorm: Float,
    val dyNorm: Float,
    val isDragMove: Boolean,
    val latestClientTimestampMs: Long,
)

sealed interface InputSubmitOutcome {
    data object EnqueuedMove : InputSubmitOutcome
    data class EnqueuedDiscrete(val queueDepth: Int) : InputSubmitOutcome
    data class CancelledAll(val clearedDiscreteCount: Int, val droppedPendingMove: Boolean) : InputSubmitOutcome
    data class Rejected(val code: ProtocolErrorCode, val reason: String) : InputSubmitOutcome
}

data class DrainedWorkBatch(
    val move: CoalescedPointerMove? = null,
    val discrete: ControlMessage.RemoteInputRequest? = null,
)

/**
 * Thread-safe bounded input coordinator enforcing M3 remote-input security invariants:
 * - Rejects all commands unless the active session is connected, explicitly authorized by the
 *   Receiver owner, Accessibility is ready, and Receiver screen is interactive.
 * - Rejects non-monotonic sequence numbers to prevent replay or duplicate execution.
 * - Enforces sliding-window rate limits (MAX_REMOTE_COMMANDS_PER_SEC) and discrete queue bounds.
 * - Coalesces high-frequency MOVE / DRAG_MOVE updates so discrete taps/nav never back up.
 * - Resets cleanly on disconnect, revocation, screen lock, or Accessibility loss.
 */
class RemoteInputCoordinator(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val maxCommandsPerSec: Int = ControlProtocolConstants.MAX_REMOTE_COMMANDS_PER_SEC,
    private val maxDiscreteQueueSize: Int = ControlProtocolConstants.MAX_DISCRETE_INPUT_QUEUE,
) {
    private val lock = Any()

    private var authorized: Boolean = false
    private var accessibilityReady: Boolean = false
    private var screenInteractive: Boolean = true

    private var lastAcceptedSeq: Long = 0L
    private var lastDiscreteSeq: Long = 0L

    private var pendingMove: CoalescedPointerMove? = null
    private val discreteQueue = ArrayDeque<ControlMessage.RemoteInputRequest>()
    private val recentTimestampsMs = ArrayDeque<Long>()

    fun isAuthorized(): Boolean = synchronized(lock) { authorized }

    fun setAuthorization(enabled: Boolean): Int = synchronized(lock) {
        authorized = enabled
        if (!enabled) {
            val dropped = discreteQueue.size + if (pendingMove != null) 1 else 0
            pendingMove = null
            discreteQueue.clear()
            dropped
        } else {
            0
        }
    }

    fun updateRuntimeReadiness(
        accessibilityReady: Boolean,
        screenInteractive: Boolean,
    ): Boolean = synchronized(lock) {
        this.accessibilityReady = accessibilityReady
        this.screenInteractive = screenInteractive
        if (!accessibilityReady || !screenInteractive) {
            val wasAuth = authorized
            authorized = false
            pendingMove = null
            discreteQueue.clear()
            wasAuth
        } else {
            false
        }
    }

    fun resetForNewSession() = synchronized(lock) {
        authorized = false
        lastAcceptedSeq = 0L
        lastDiscreteSeq = 0L
        pendingMove = null
        discreteQueue.clear()
        recentTimestampsMs.clear()
    }

    fun queueDepth(): Int = synchronized(lock) { discreteQueue.size }

    fun submit(request: ControlMessage.RemoteInputRequest): InputSubmitOutcome {
        val now = clockMs()
        synchronized(lock) {
            if (!authorized) {
                return InputSubmitOutcome.Rejected(
                    ProtocolErrorCode.REMOTE_CONTROL_NOT_AUTHORIZED,
                    "Remote control is not authorized by the receiver owner.",
                )
            }
            if (!accessibilityReady) {
                authorized = false
                pendingMove = null
                discreteQueue.clear()
                return InputSubmitOutcome.Rejected(
                    ProtocolErrorCode.ACCESSIBILITY_UNAVAILABLE,
                    "TouchBridge Accessibility Service is unavailable on receiver.",
                )
            }
            if (!screenInteractive) {
                authorized = false
                pendingMove = null
                discreteQueue.clear()
                return InputSubmitOutcome.Rejected(
                    ProtocolErrorCode.REMOTE_CONTROL_NOT_AUTHORIZED,
                    "Receiver screen is locked or asleep.",
                )
            }

            if (request.seq <= lastAcceptedSeq) {
                return InputSubmitOutcome.Rejected(
                    ProtocolErrorCode.STALE_OR_DUPLICATE_INPUT,
                    "Stale or duplicate sequence ${request.seq} (last $lastAcceptedSeq).",
                )
            }

            if (request.action == RemoteInputAction.CANCEL) {
                lastAcceptedSeq = request.seq
                lastDiscreteSeq = request.seq
                val cleared = discreteQueue.size
                val hadMove = pendingMove != null
                pendingMove = null
                discreteQueue.clear()
                return InputSubmitOutcome.CancelledAll(cleared, hadMove)
            }

            // Trim sliding 1-second rate-limit window
            val cutoff = now - 1_000L
            while (recentTimestampsMs.isNotEmpty() && recentTimestampsMs.first() <= cutoff) {
                recentTimestampsMs.removeFirst()
            }
            if (recentTimestampsMs.size >= maxCommandsPerSec) {
                return InputSubmitOutcome.Rejected(
                    ProtocolErrorCode.REMOTE_INPUT_RATE_LIMITED,
                    "Remote input rate limit exceeded ($maxCommandsPerSec cmd/s).",
                )
            }
            recentTimestampsMs.addLast(now)

            return if (request.action == RemoteInputAction.MOVE || request.action == RemoteInputAction.DRAG_MOVE) {
                val dx = request.dxNorm ?: 0f
                val dy = request.dyNorm ?: 0f
                val isDrag = request.action == RemoteInputAction.DRAG_MOVE
                lastAcceptedSeq = request.seq
                val cur = pendingMove
                pendingMove = if (cur != null && cur.isDragMove == isDrag) {
                    CoalescedPointerMove(
                        latestSeq = request.seq,
                        dxNorm = (cur.dxNorm + dx).coerceIn(-2f, 2f),
                        dyNorm = (cur.dyNorm + dy).coerceIn(-2f, 2f),
                        isDragMove = isDrag,
                        latestClientTimestampMs = request.clientTimestampMs,
                    )
                } else {
                    CoalescedPointerMove(
                        latestSeq = request.seq,
                        dxNorm = dx,
                        dyNorm = dy,
                        isDragMove = isDrag,
                        latestClientTimestampMs = request.clientTimestampMs,
                    )
                }
                InputSubmitOutcome.EnqueuedMove
            } else {
                if (request.seq <= lastDiscreteSeq) {
                    return InputSubmitOutcome.Rejected(
                        ProtocolErrorCode.STALE_OR_DUPLICATE_INPUT,
                        "Duplicate discrete gesture sequence ${request.seq}.",
                    )
                }
                if (discreteQueue.size >= maxDiscreteQueueSize) {
                    return InputSubmitOutcome.Rejected(
                        ProtocolErrorCode.REMOTE_INPUT_RATE_LIMITED,
                        "Receiver gesture queue is full ($maxDiscreteQueueSize pending).",
                    )
                }
                lastAcceptedSeq = request.seq
                lastDiscreteSeq = request.seq
                discreteQueue.addLast(request)
                InputSubmitOutcome.EnqueuedDiscrete(discreteQueue.size)
            }
        }
    }

    fun drainNext(): DrainedWorkBatch? = synchronized(lock) {
        if (!authorized || !accessibilityReady || !screenInteractive) {
            pendingMove = null
            discreteQueue.clear()
            return@synchronized null
        }
        val m = pendingMove
        pendingMove = null
        val d = if (discreteQueue.isNotEmpty()) discreteQueue.removeFirst() else null
        if (m == null && d == null) null else DrainedWorkBatch(move = m, discrete = d)
    }
}
