package com.touchbridge.app.receiver.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Path
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.DisplayMetrics
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import com.touchbridge.app.core.connectivity.ControlMessage
import com.touchbridge.app.core.connectivity.ControlProtocolConstants
import com.touchbridge.app.core.connectivity.RemoteInputAction
import com.touchbridge.app.core.control.CursorGeometry
import com.touchbridge.app.core.control.InputExecutionResult
import com.touchbridge.app.core.control.ReceiverDisplaySnapshot
import com.touchbridge.app.core.control.RemoteInputExecutor
import com.touchbridge.app.receiver.gestures.DiagnosticGestureRunner
import com.touchbridge.app.receiver.gestures.GestureDispatchResult
import com.touchbridge.app.receiver.overlay.CursorOverlayController
import com.touchbridge.app.receiver.overlay.OverlayOperationResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class LiveAccessibilityRuntimeState(
    val isConnected: Boolean = false,
    val canPerformGestures: Boolean = false,
    val screenInteractive: Boolean = true,
    val overlayVisible: Boolean = false,
    val overlayX: Float = 0f,
    val overlayY: Float = 0f,
)

/**
 * AccessibilityService providing user-authorised gesture dispatch and a non-touchable
 * TYPE_ACCESSIBILITY_OVERLAY cursor. Does not read or log screen content.
 */
class TouchBridgeAccessibilityService : AccessibilityService() {

    private var overlayController: CursorOverlayController? = null
    private var activeDragStroke: GestureDescription.StrokeDescription? = null
    private var activeDragBusy: Boolean = false
    private var screenStateReceiver: BroadcastReceiver? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        overlayController = CursorOverlayController(this)

        val currentInfo = serviceInfo
        val canPerformGestures = currentInfo != null &&
            (currentInfo.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0

        registerScreenStateReceiver()

        _runtimeState.value = LiveAccessibilityRuntimeState(
            isConnected = true,
            canPerformGestures = canPerformGestures,
            screenInteractive = isScreenInteractiveAndUnlocked(),
            overlayVisible = false,
        )
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val controller = overlayController ?: return
        controller.reclampAfterConfigurationChange()
        syncOverlayState(controller)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally unused in M0. Window content retrieval is disabled in accessibility_service_config.xml.
    }

    override fun onInterrupt() {
        // No ongoing speech or feedback to interrupt.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardownRuntime()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardownRuntime()
        super.onDestroy()
    }

    private fun teardownRuntime() {
        unregisterScreenStateReceiver()
        activeDragStroke = null
        activeDragBusy = false
        overlayController?.hide()
        overlayController = null
        if (instance === this) {
            instance = null
            _runtimeState.value = LiveAccessibilityRuntimeState(
                isConnected = false,
                canPerformGestures = false,
                screenInteractive = isScreenInteractiveAndUnlocked(),
                overlayVisible = false,
            )
        }
    }

    private fun registerScreenStateReceiver() {
        if (screenStateReceiver != null) return
        val rx = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val interactive = isScreenInteractiveAndUnlocked()
                if (!interactive) {
                    releaseActiveDragIfAny()
                    overlayController?.hide()
                }
                _runtimeState.value = _runtimeState.value.copy(screenInteractive = interactive)
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, rx, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        screenStateReceiver = rx
    }

    private fun unregisterScreenStateReceiver() {
        val rx = screenStateReceiver ?: return
        runCatching { unregisterReceiver(rx) }
        screenStateReceiver = null
    }

    private fun isScreenInteractiveAndUnlocked(): Boolean {
        val pm = getSystemService(POWER_SERVICE) as? PowerManager
        val km = getSystemService(KEYGUARD_SERVICE) as? KeyguardManager
        val awake = pm?.isInteractive ?: true
        val locked = km?.isKeyguardLocked ?: false
        return awake && !locked
    }

    private fun getScreenBounds(): Pair<Float, Float> {
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width().toFloat() to bounds.height().toFloat()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels.toFloat() to metrics.heightPixels.toFloat()
        }
    }

    private fun executeTap(x: Float, y: Float, onResult: (GestureDispatchResult) -> Unit) {
        val (maxW, maxH) = getScreenBounds()
        DiagnosticGestureRunner.dispatchTap(
            service = this,
            x = x,
            y = y,
            maxWidth = maxW,
            maxHeight = maxH,
            onResult = onResult,
        )
    }

    private fun executeSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long,
        onResult: (GestureDispatchResult) -> Unit,
    ) {
        val (maxW, maxH) = getScreenBounds()
        DiagnosticGestureRunner.dispatchSwipe(
            service = this,
            startX = startX,
            startY = startY,
            endX = endX,
            endY = endY,
            durationMs = durationMs,
            maxWidth = maxW,
            maxHeight = maxH,
            onResult = onResult,
        )
    }

    private fun setOverlayVisibleInternal(visible: Boolean): OverlayOperationResult {
        val controller = overlayController
            ?: return OverlayOperationResult.Failure("Overlay controller not initialized.")
        val result = if (visible) {
            controller.showCentered()
        } else {
            controller.hide()
        }
        syncOverlayState(controller)
        return result
    }

    private fun nudgeOverlayInternal(dxPx: Float, dyPx: Float): OverlayOperationResult {
        val controller = overlayController
            ?: return OverlayOperationResult.Failure("Overlay controller not initialized.")
        val result = controller.nudge(dxPx, dyPx)
        syncOverlayState(controller)
        return result
    }

    private fun centerOverlayInternal(): OverlayOperationResult {
        val controller = overlayController
            ?: return OverlayOperationResult.Failure("Overlay controller not initialized.")
        val result = controller.showCentered()
        syncOverlayState(controller)
        return result
    }

    private fun syncOverlayState(controller: CursorOverlayController) {
        val current = _runtimeState.value
        _runtimeState.value = current.copy(
            screenInteractive = isScreenInteractiveAndUnlocked(),
            overlayVisible = controller.isVisible,
            overlayX = controller.currentX,
            overlayY = controller.currentY,
        )
    }

    private fun buildDisplaySnapshotInternal(): ReceiverDisplaySnapshot {
        val controller = overlayController
        val bounds = controller?.currentDisplayBounds()
        val (nx, ny) = controller?.normalizedHotspot() ?: (0.5f to 0.5f)
        val live = _runtimeState.value
        return ReceiverDisplaySnapshot(
            accessibilityReady = live.isConnected && live.canPerformGestures,
            screenInteractive = isScreenInteractiveAndUnlocked(),
            cursorVisible = controller?.isVisible == true,
            widthPx = bounds?.widthPx ?: 0,
            heightPx = bounds?.heightPx ?: 0,
            cursorXNorm = nx,
            cursorYNorm = ny,
        )
    }

    private fun setRemoteSessionActiveInternal(active: Boolean, controllerName: String?) {
        val controller = overlayController ?: return
        if (active && isScreenInteractiveAndUnlocked()) {
            if (!controller.isVisible) {
                controller.showRemoteCursorCentered()
            }
            controller.setActiveControlBanner(controllerName ?: "Controller")
        } else {
            releaseActiveDragIfAny()
            controller.hide()
        }
        syncOverlayState(controller)
    }

    private fun applyRelativeMoveInternal(dxNorm: Float, dyNorm: Float): InputExecutionResult {
        if (!isScreenInteractiveAndUnlocked()) {
            return InputExecutionResult(false, "Receiver screen is locked or off.")
        }
        val controller = overlayController ?: return InputExecutionResult(false, "Overlay unavailable.")
        if (!controller.isVisible) {
            controller.showRemoteCursorCentered()
        }
        val res = controller.moveHotspotByNormalizedDelta(dxNorm, dyNorm)
        syncOverlayState(controller)
        return when (res) {
            is OverlayOperationResult.Success -> InputExecutionResult(true)
            is OverlayOperationResult.Failure -> InputExecutionResult(false, res.reason)
        }
    }

    private suspend fun executeDiscreteInternal(req: ControlMessage.RemoteInputRequest): InputExecutionResult {
        if (!isScreenInteractiveAndUnlocked()) {
            return InputExecutionResult(false, "Receiver screen is locked or off.")
        }
        val controller = overlayController ?: return InputExecutionResult(false, "Overlay unavailable.")
        if (!controller.isVisible && req.action != RemoteInputAction.CANCEL) {
            withContext(Dispatchers.Main) {
                controller.showRemoteCursorCentered()
                syncOverlayState(controller)
            }
        }
        val bounds = controller.currentDisplayBounds()
        val curX = controller.hotspotX.coerceIn(bounds.usableLeftPx, bounds.usableRightPx)
        val curY = controller.hotspotY.coerceIn(bounds.usableTopPx, bounds.usableBottomPx)

        return when (req.action) {
            RemoteInputAction.TAP -> {
                val res = dispatchSingleStrokeAwait(
                    Path().apply { moveTo(curX, curY) },
                    durationMs = 60L,
                )
                toExecResult(res)
            }
            RemoteInputAction.DOUBLE_TAP -> {
                val r1 = dispatchSingleStrokeAwait(Path().apply { moveTo(curX, curY) }, durationMs = 50L)
                if (r1 !is GestureDispatchResult.Completed) return toExecResult(r1)
                delay(65L)
                val r2 = dispatchSingleStrokeAwait(Path().apply { moveTo(curX, curY) }, durationMs = 50L)
                toExecResult(r2)
            }
            RemoteInputAction.LONG_PRESS -> {
                val dur = (req.durationMs ?: ControlProtocolConstants.DEFAULT_LONG_PRESS_DURATION_MS)
                    .coerceIn(
                        ControlProtocolConstants.MIN_LONG_PRESS_DURATION_MS,
                        ControlProtocolConstants.MAX_LONG_PRESS_DURATION_MS,
                    )
                // Hold finger down using willContinue=true -> wall-clock delay -> release so target apps
                // always observe real elapsed press duration (> longPressTimeout) rather than collapsed single-point UP.
                val holdStroke = GestureDescription.StrokeDescription(
                    Path().apply { moveTo(curX, curY) },
                    0L,
                    80L,
                    true,
                )
                val downRes = withContext(Dispatchers.Main) {
                    releaseActiveDragIfAny()
                    activeDragStroke = holdStroke
                    activeDragBusy = true
                    val res = dispatchStrokeAwait(holdStroke, 1_500L, "Long press down")
                    activeDragBusy = false
                    if (res !is GestureDispatchResult.Completed) {
                        activeDragStroke = null
                    }
                    res
                }
                if (downRes !is GestureDispatchResult.Completed) {
                    toExecResult(downRes)
                } else {
                    try {
                        // Compensate for WindowManager / Magnification multi-tap ACTION_DOWN deferral (~250-300ms)
                        // so the foreground target window observes >= 550ms real hold before ACTION_UP.
                        delay((dur - 80L).coerceAtLeast(820L))
                    } finally {
                        withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                            if (activeDragStroke === holdStroke) {
                                val upStroke = holdStroke.continueStroke(
                                    Path().apply { moveTo(curX, curY) },
                                    0L,
                                    40L,
                                    false,
                                )
                                activeDragStroke = null
                                activeDragBusy = false
                                dispatchStrokeAwait(upStroke, 1_000L, "Long press release")
                            }
                        }
                    }
                    InputExecutionResult(true)
                }
            }
            RemoteInputAction.DRAG_START -> withContext(Dispatchers.Main) {
                releaseActiveDragIfAny()
                val startStroke = GestureDescription.StrokeDescription(
                    Path().apply { moveTo(curX, curY) },
                    0L,
                    120L,
                    true,
                )
                activeDragStroke = startStroke
                activeDragBusy = true
                val def = CompletableDeferred<GestureDispatchResult>()
                val ok = dispatchGesture(
                    GestureDescription.Builder().addStroke(startStroke).build(),
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            activeDragBusy = false
                            def.complete(GestureDispatchResult.Completed("Drag down"))
                        }
                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            activeDragBusy = false
                            activeDragStroke = null
                            def.complete(GestureDispatchResult.Cancelled("Drag start cancelled"))
                        }
                    },
                    mainHandler,
                )
                if (!ok) {
                    activeDragBusy = false
                    activeDragStroke = null
                    InputExecutionResult(false, "Failed to start continuous drag stroke.")
                } else {
                    val res = withTimeoutOrNull(1_500L) { def.await() }
                        ?: GestureDispatchResult.Cancelled("Drag start timeout")
                    toExecResult(res)
                }
            }
            RemoteInputAction.DRAG_MOVE -> withContext(Dispatchers.Main) {
                val prevX = curX
                val prevY = curY
                val moveRes = controller.moveHotspotByNormalizedDelta(req.dxNorm ?: 0f, req.dyNorm ?: 0f)
                syncOverlayState(controller)
                val nextX = controller.hotspotX
                val nextY = controller.hotspotY
                val prevStroke = activeDragStroke
                if (prevStroke != null && !activeDragBusy) {
                    val path = Path().apply {
                        moveTo(prevX, prevY)
                        lineTo(nextX, nextY)
                    }
                    val contStroke = prevStroke.continueStroke(path, 0L, 36L, true)
                    activeDragStroke = contStroke
                    activeDragBusy = true
                    val def = CompletableDeferred<GestureDispatchResult>()
                    val ok = dispatchGesture(
                        GestureDescription.Builder().addStroke(contStroke).build(),
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                activeDragBusy = false
                                def.complete(GestureDispatchResult.Completed("Drag move"))
                            }
                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                activeDragBusy = false
                                activeDragStroke = null
                                def.complete(GestureDispatchResult.Cancelled("Drag move cancelled"))
                            }
                        },
                        mainHandler,
                    )
                    if (!ok) {
                        activeDragBusy = false
                        activeDragStroke = null
                        InputExecutionResult(false, "Drag continuation rejected.")
                    } else {
                        toExecResult(withTimeoutOrNull(800L) { def.await() } ?: GestureDispatchResult.Completed("Drag step"))
                    }
                } else if (moveRes is OverlayOperationResult.Failure) {
                    InputExecutionResult(false, moveRes.reason)
                } else {
                    InputExecutionResult(true)
                }
            }
            RemoteInputAction.DRAG_END -> withContext(Dispatchers.Main) {
                val prevStroke = activeDragStroke
                if (prevStroke == null) {
                    InputExecutionResult(true)
                } else {
                    val endStroke = prevStroke.continueStroke(
                        Path().apply { moveTo(curX, curY) },
                        0L,
                        40L,
                        false,
                    )
                    activeDragStroke = null
                    activeDragBusy = false
                    val def = CompletableDeferred<GestureDispatchResult>()
                    val ok = dispatchGesture(
                        GestureDescription.Builder().addStroke(endStroke).build(),
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                def.complete(GestureDispatchResult.Completed("Drag end"))
                            }
                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                def.complete(GestureDispatchResult.Cancelled("Drag end cancelled"))
                            }
                        },
                        mainHandler,
                    )
                    if (!ok) InputExecutionResult(false, "Drag release failed.")
                    else toExecResult(withTimeoutOrNull(1_000L) { def.await() } ?: GestureDispatchResult.Completed("Drag end"))
                }
            }
            RemoteInputAction.SWIPE -> {
                val dir = req.swipeDir ?: return InputExecutionResult(false, "Missing swipe direction.")
                val dur = (req.durationMs ?: ControlProtocolConstants.DEFAULT_SWIPE_DURATION_MS)
                    .coerceIn(ControlProtocolConstants.MIN_SWIPE_DURATION_MS, ControlProtocolConstants.MAX_SWIPE_DURATION_MS)
                val seg = CursorGeometry.computeSwipeEndpoints(curX, curY, dir, bounds)
                val path = Path().apply {
                    moveTo(seg.startX, seg.startY)
                    lineTo(seg.endX, seg.endY)
                }
                toExecResult(dispatchSingleStrokeAwait(path, dur))
            }
            RemoteInputAction.SCROLL -> {
                val seg = CursorGeometry.computeScrollEndpoints(
                    anchorX = curX,
                    anchorY = curY,
                    scrollDxNorm = req.scrollDxNorm ?: 0f,
                    scrollDyNorm = req.scrollDyNorm ?: 0f,
                    bounds = bounds,
                )
                val path = Path().apply {
                    moveTo(seg.startX, seg.startY)
                    lineTo(seg.endX, seg.endY)
                }
                toExecResult(dispatchSingleStrokeAwait(path, 140L))
            }
            RemoteInputAction.NAV_BACK -> withContext(Dispatchers.Main) {
                if (performGlobalAction(GLOBAL_ACTION_BACK)) InputExecutionResult(true)
                else InputExecutionResult(false, "Global BACK action rejected.")
            }
            RemoteInputAction.NAV_HOME -> withContext(Dispatchers.Main) {
                if (performGlobalAction(GLOBAL_ACTION_HOME)) InputExecutionResult(true)
                else InputExecutionResult(false, "Global HOME action rejected.")
            }
            RemoteInputAction.NAV_RECENTS -> withContext(Dispatchers.Main) {
                if (performGlobalAction(GLOBAL_ACTION_RECENTS)) InputExecutionResult(true)
                else InputExecutionResult(false, "Global RECENTS action rejected.")
            }
            RemoteInputAction.CANCEL -> withContext(Dispatchers.Main) {
                releaseActiveDragIfAny()
                InputExecutionResult(true, "Cancelled pending and active gestures.")
            }
            RemoteInputAction.MOVE -> withContext(Dispatchers.Main) {
                applyRelativeMoveInternal(req.dxNorm ?: 0f, req.dyNorm ?: 0f)
            }
            RemoteInputAction.MOVE_ABSOLUTE -> withContext(Dispatchers.Main) {
                val res = controller.showHotspotAtNormalized(req.xNorm ?: 0.5f, req.yNorm ?: 0.5f)
                syncOverlayState(controller)
                when (res) {
                    is OverlayOperationResult.Success -> InputExecutionResult(true)
                    is OverlayOperationResult.Failure -> InputExecutionResult(false, res.reason)
                }
            }
            RemoteInputAction.TAP_AT -> {
                val targetPair = withContext(Dispatchers.Main) {
                    val res = controller.showHotspotAtNormalized(req.xNorm ?: 0.5f, req.yNorm ?: 0.5f)
                    syncOverlayState(controller)
                    res to (controller.hotspotX to controller.hotspotY)
                }
                if (targetPair.first is OverlayOperationResult.Failure) {
                    InputExecutionResult(false, (targetPair.first as OverlayOperationResult.Failure).reason)
                } else {
                    val (tx, ty) = targetPair.second
                    toExecResult(dispatchSingleStrokeAwait(Path().apply { moveTo(tx, ty) }, durationMs = 60L))
                }
            }
            RemoteInputAction.LONG_PRESS_AT -> {
                val targetPair = withContext(Dispatchers.Main) {
                    val res = controller.showHotspotAtNormalized(req.xNorm ?: 0.5f, req.yNorm ?: 0.5f)
                    syncOverlayState(controller)
                    res to (controller.hotspotX to controller.hotspotY)
                }
                if (targetPair.first is OverlayOperationResult.Failure) {
                    InputExecutionResult(false, (targetPair.first as OverlayOperationResult.Failure).reason)
                } else {
                    val (tx, ty) = targetPair.second
                    val dur = (req.durationMs ?: ControlProtocolConstants.DEFAULT_LONG_PRESS_DURATION_MS)
                        .coerceIn(
                            ControlProtocolConstants.MIN_LONG_PRESS_DURATION_MS,
                            ControlProtocolConstants.MAX_LONG_PRESS_DURATION_MS,
                        )
                    val holdStroke = GestureDescription.StrokeDescription(
                        Path().apply { moveTo(tx, ty) },
                        0L,
                        80L,
                        true,
                    )
                    val downRes = withContext(Dispatchers.Main) {
                        releaseActiveDragIfAny()
                        activeDragStroke = holdStroke
                        activeDragBusy = true
                        val res = dispatchStrokeAwait(holdStroke, 1_500L, "Long press down")
                        activeDragBusy = false
                        if (res !is GestureDispatchResult.Completed) {
                            activeDragStroke = null
                        }
                        res
                    }
                    if (downRes !is GestureDispatchResult.Completed) {
                        toExecResult(downRes)
                    } else {
                        try {
                            delay((dur - 80L).coerceAtLeast(820L))
                        } finally {
                            withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                                if (activeDragStroke === holdStroke) {
                                    val upStroke = holdStroke.continueStroke(
                                        Path().apply { moveTo(tx, ty) },
                                        0L,
                                        40L,
                                        false,
                                    )
                                    activeDragStroke = null
                                    activeDragBusy = false
                                    dispatchStrokeAwait(upStroke, 1_000L, "Long press release")
                                }
                            }
                        }
                        InputExecutionResult(true)
                    }
                }
            }
            RemoteInputAction.DRAG_START_AT -> withContext(Dispatchers.Main) {
                val moveRes = controller.showHotspotAtNormalized(req.xNorm ?: 0.5f, req.yNorm ?: 0.5f)
                syncOverlayState(controller)
                if (moveRes is OverlayOperationResult.Failure) {
                    return@withContext InputExecutionResult(false, moveRes.reason)
                }
                val sx = controller.hotspotX
                val sy = controller.hotspotY
                releaseActiveDragIfAny()
                val startStroke = GestureDescription.StrokeDescription(
                    Path().apply { moveTo(sx, sy) },
                    0L,
                    120L,
                    true,
                )
                activeDragStroke = startStroke
                activeDragBusy = true
                val def = CompletableDeferred<GestureDispatchResult>()
                val ok = dispatchGesture(
                    GestureDescription.Builder().addStroke(startStroke).build(),
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            activeDragBusy = false
                            def.complete(GestureDispatchResult.Completed("Drag start at"))
                        }
                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            activeDragBusy = false
                            activeDragStroke = null
                            def.complete(GestureDispatchResult.Cancelled("Drag start at cancelled"))
                        }
                    },
                    mainHandler,
                )
                if (!ok) {
                    activeDragBusy = false
                    activeDragStroke = null
                    InputExecutionResult(false, "Failed to start drag at mirrored point.")
                } else {
                    toExecResult(withTimeoutOrNull(1_500L) { def.await() } ?: GestureDispatchResult.Cancelled("Drag start timeout"))
                }
            }
            RemoteInputAction.TEXT_INPUT -> withContext(Dispatchers.Main) {
                dispatchSupportedTextInput(req.textPayload.orEmpty())
            }
            RemoteInputAction.VOLUME_UP,
            RemoteInputAction.VOLUME_DOWN,
            RemoteInputAction.VOLUME_MUTE,
            RemoteInputAction.MEDIA_PLAY_PAUSE,
            RemoteInputAction.MEDIA_NEXT,
            RemoteInputAction.MEDIA_PREVIOUS,
            -> withContext(Dispatchers.Main) {
                dispatchAudioOrMediaControl(req.action)
            }
        }
    }

    private fun dispatchSupportedTextInput(text: String): InputExecutionResult {
        if (text.isEmpty()) return InputExecutionResult(false, "Empty text payload.")
        val focused = runCatching { findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        try {
            if (focused != null && focused.isPassword) {
                return InputExecutionResult(false, "Password fields are protected and must be typed locally on receiver.")
            }
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("TouchBridge Input", text))

            if (focused != null && focused.isEditable) {
                val pasted = focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                if (pasted) return InputExecutionResult(true, "Pasted supported text into focused field.")
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                val setOk = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (setOk) return InputExecutionResult(true, "Inserted text into focused field.")
            }
            return InputExecutionResult(true, "Copied text to Receiver clipboard (paste manually if field rejects paste).")
        } finally {
            @Suppress("DEPRECATION")
            runCatching { focused?.recycle() }
        }
    }

    private fun dispatchAudioOrMediaControl(action: RemoteInputAction): InputExecutionResult {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return InputExecutionResult(false, "AudioManager unavailable.")
        return when (action) {
            RemoteInputAction.VOLUME_UP -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                InputExecutionResult(true)
            }
            RemoteInputAction.VOLUME_DOWN -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                InputExecutionResult(true)
            }
            RemoteInputAction.VOLUME_MUTE -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                InputExecutionResult(true)
            }
            RemoteInputAction.MEDIA_PLAY_PAUSE -> dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            RemoteInputAction.MEDIA_NEXT -> dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_NEXT)
            RemoteInputAction.MEDIA_PREVIOUS -> dispatchMediaKey(am, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            else -> InputExecutionResult(false, "Unsupported media control.")
        }
    }

    private fun dispatchMediaKey(am: AudioManager, keyCode: Int): InputExecutionResult {
        val now = android.os.SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now + 20L, KeyEvent.ACTION_UP, keyCode, 0))
        return InputExecutionResult(true)
    }

    private suspend fun dispatchSingleStrokeAwait(path: Path, durationMs: Long): GestureDispatchResult {
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        return dispatchStrokeAwait(stroke, durationMs + 2_000L, "Completed")
    }

    private suspend fun dispatchStrokeAwait(
        stroke: GestureDescription.StrokeDescription,
        timeoutMs: Long,
        label: String,
    ): GestureDispatchResult = withContext(Dispatchers.Main) {
        val def = CompletableDeferred<GestureDispatchResult>()
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    def.complete(GestureDispatchResult.Completed(label))
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    def.complete(GestureDispatchResult.Cancelled("$label cancelled"))
                }
            },
            mainHandler,
        )
        if (!ok) {
            GestureDispatchResult.Rejected("AccessibilityService.dispatchGesture returned false.")
        } else {
            withTimeoutOrNull(timeoutMs) { def.await() }
                ?: GestureDispatchResult.Cancelled("$label timed out")
        }
    }

    private fun releaseActiveDragIfAny() {
        val prev = activeDragStroke ?: return
        activeDragStroke = null
        activeDragBusy = false
        val controller = overlayController ?: return
        runCatching {
            val release = prev.continueStroke(
                Path().apply { moveTo(controller.hotspotX, controller.hotspotY) },
                0L,
                20L,
                false,
            )
            dispatchGesture(GestureDescription.Builder().addStroke(release).build(), null, mainHandler)
        }
    }

    private fun toExecResult(res: GestureDispatchResult): InputExecutionResult = when (res) {
        is GestureDispatchResult.Completed -> InputExecutionResult(true)
        is GestureDispatchResult.Cancelled -> InputExecutionResult(false, res.description)
        is GestureDispatchResult.Rejected -> InputExecutionResult(false, res.reason)
    }

    companion object {
        @Volatile
        private var instance: TouchBridgeAccessibilityService? = null

        private val _runtimeState = MutableStateFlow(LiveAccessibilityRuntimeState())
        val runtimeState: StateFlow<LiveAccessibilityRuntimeState> = _runtimeState.asStateFlow()

        fun dispatchDiagnosticTap(
            x: Float,
            y: Float,
            onResult: (GestureDispatchResult) -> Unit,
        ) {
            val activeService = instance
            if (activeService == null) {
                onResult(
                    GestureDispatchResult.Rejected(
                        "TouchBridge Accessibility Service is not active. Enable it in Android Settings first."
                    )
                )
                return
            }
            activeService.executeTap(x, y, onResult)
        }

        fun dispatchDiagnosticSwipe(
            startX: Float,
            startY: Float,
            endX: Float,
            endY: Float,
            durationMs: Long,
            onResult: (GestureDispatchResult) -> Unit,
        ) {
            val activeService = instance
            if (activeService == null) {
                onResult(
                    GestureDispatchResult.Rejected(
                        "TouchBridge Accessibility Service is not active. Enable it in Android Settings first."
                    )
                )
                return
            }
            activeService.executeSwipe(startX, startY, endX, endY, durationMs, onResult)
        }

        fun setOverlayVisible(visible: Boolean): OverlayOperationResult {
            val activeService = instance
                ?: return OverlayOperationResult.Failure(
                    "TouchBridge Accessibility Service is not active. Enable it in Android Settings first."
                )
            return activeService.setOverlayVisibleInternal(visible)
        }

        fun nudgeOverlay(dxPx: Float, dyPx: Float): OverlayOperationResult {
            val activeService = instance
                ?: return OverlayOperationResult.Failure("TouchBridge Accessibility Service is not active.")
            return activeService.nudgeOverlayInternal(dxPx, dyPx)
        }

        fun centerOverlay(): OverlayOperationResult {
            val activeService = instance
                ?: return OverlayOperationResult.Failure("TouchBridge Accessibility Service is not active.")
            return activeService.centerOverlayInternal()
        }

        val remoteInputExecutor: RemoteInputExecutor = object : RemoteInputExecutor {
            override fun snapshot(): ReceiverDisplaySnapshot {
                val activeService = instance ?: return ReceiverDisplaySnapshot(
                    accessibilityReady = false,
                    screenInteractive = true,
                )
                return activeService.buildDisplaySnapshotInternal()
            }

            override fun setRemoteSessionActive(active: Boolean, controllerName: String?) {
                val activeService = instance ?: return
                activeService.mainHandler.post {
                    activeService.setRemoteSessionActiveInternal(active, controllerName)
                }
            }

            override suspend fun applyRelativeMove(dxNorm: Float, dyNorm: Float, isDrag: Boolean): InputExecutionResult {
                val activeService = instance
                    ?: return InputExecutionResult(false, "Accessibility Service is not active.")
                if (isDrag) {
                    return activeService.executeDiscreteInternal(
                        ControlMessage.RemoteInputRequest(
                            seq = 1L,
                            action = RemoteInputAction.DRAG_MOVE,
                            dxNorm = dxNorm,
                            dyNorm = dyNorm,
                            clientTimestampMs = System.currentTimeMillis(),
                        )
                    )
                }
                return withContext(Dispatchers.Main) {
                    activeService.applyRelativeMoveInternal(dxNorm, dyNorm)
                }
            }

            override suspend fun executeDiscrete(request: ControlMessage.RemoteInputRequest): InputExecutionResult {
                val activeService = instance
                    ?: return InputExecutionResult(false, "Accessibility Service is not active.")
                return activeService.executeDiscreteInternal(request)
            }

            override fun cancelActiveGestures(reason: String) {
                val activeService = instance ?: return
                activeService.mainHandler.post {
                    activeService.releaseActiveDragIfAny()
                }
            }
        }
    }
}
