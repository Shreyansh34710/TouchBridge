package com.touchbridge.app.core.control

import com.touchbridge.app.core.connectivity.ControlMessage

data class ReceiverDisplaySnapshot(
    val accessibilityReady: Boolean = false,
    val screenInteractive: Boolean = true,
    val cursorVisible: Boolean = false,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
    val cursorXNorm: Float = 0.5f,
    val cursorYNorm: Float = 0.5f,
)

data class InputExecutionResult(
    val executed: Boolean,
    val reason: String? = null,
)

/**
 * Abstraction for receiver-side remote cursor rendering and gesture/navigation injection.
 * Implemented by TouchBridgeAccessibilityService in receiverShared and mocked in JVM tests.
 */
interface RemoteInputExecutor {
    fun snapshot(): ReceiverDisplaySnapshot
    fun setRemoteSessionActive(active: Boolean, controllerName: String?)
    suspend fun applyRelativeMove(dxNorm: Float, dyNorm: Float, isDrag: Boolean): InputExecutionResult
    suspend fun executeDiscrete(request: ControlMessage.RemoteInputRequest): InputExecutionResult
    fun cancelActiveGestures(reason: String)
}

object NoOpRemoteInputExecutor : RemoteInputExecutor {
    override fun snapshot(): ReceiverDisplaySnapshot = ReceiverDisplaySnapshot()
    override fun setRemoteSessionActive(active: Boolean, controllerName: String?) {}
    override suspend fun applyRelativeMove(dxNorm: Float, dyNorm: Float, isDrag: Boolean): InputExecutionResult =
        InputExecutionResult(false, "Remote input executor unavailable.")
    override suspend fun executeDiscrete(request: ControlMessage.RemoteInputRequest): InputExecutionResult =
        InputExecutionResult(false, "Remote input executor unavailable.")
    override fun cancelActiveGestures(reason: String) {}
}
