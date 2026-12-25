package com.touchbridge.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.touchbridge.app.controller.ControllerUiState
import com.touchbridge.app.core.connectivity.RemoteSwipeDirection
import com.touchbridge.app.core.model.StatusTone
import com.touchbridge.app.core.model.UserSettings
import com.touchbridge.app.core.security.CryptoPrimitives
import com.touchbridge.app.core.session.SessionPhase
import com.touchbridge.app.core.session.SessionState
import com.touchbridge.app.ui.components.ConnectionStatusBanner
import com.touchbridge.app.ui.components.KeyValueRow
import com.touchbridge.app.ui.components.StatusBadge
import com.touchbridge.app.ui.components.TouchBridgePrimaryButton
import com.touchbridge.app.ui.components.TouchBridgeSecondaryButton
import com.touchbridge.app.ui.components.TouchBridgeSectionCard
import com.touchbridge.app.ui.theme.LocalTouchBridgeColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

@Composable
fun ControllerTouchpadScreen(
    state: ControllerUiState,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onDisconnect: () -> Unit = {},
    onDismissNotice: () -> Unit = {},
    onSensitivityChange: (Float) -> Unit = {},
    onPointerMove: (dxNorm: Float, dyNorm: Float, isDrag: Boolean) -> Unit = { _, _, _ -> },
    onTap: () -> Unit = {},
    onDoubleTap: () -> Unit = {},
    onLongPress: () -> Unit = {},
    onDragStart: () -> Unit = {},
    onDragEnd: () -> Unit = {},
    onScroll: (scrollDxNorm: Float, scrollDyNorm: Float) -> Unit = { _, _ -> },
    onSwipe: (RemoteSwipeDirection) -> Unit = {},
    onNavBack: () -> Unit = {},
    onNavHome: () -> Unit = {},
    onNavRecents: () -> Unit = {},
    onCancelGestures: () -> Unit = {},
) {
    val semantic = LocalTouchBridgeColors.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val isConnected = state.sessionState.isConnected
    val rc = state.remoteControlState
    val remoteReady = isConnected && rc.receiverSupportsRemoteControl && rc.authorized && rc.accessibilityReady && rc.screenInteractive
    val canDisconnect = state.sessionState.phase in setOf(
        SessionPhase.CONNECTED,
        SessionPhase.CONNECTING,
        SessionPhase.RECONNECTING,
    )

    var dragLockActive by remember { mutableStateOf(false) }
    var showAdvancedControls by remember { mutableStateOf(false) }

    // Cancel drag cleanly if remote control authorization drops mid-drag or screen exits.
    if (!remoteReady && dragLockActive) {
        dragLockActive = false
    }
    DisposableEffect(Unit) {
        onDispose {
            if (dragLockActive) {
                onDragEnd()
            }
        }
    }

    fun triggerHaptic(longPress: Boolean = false) {
        if (state.settings.hapticFeedbackEnabled) {
            haptic.performHapticFeedback(
                if (longPress) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove
            )
        }
    }

    val statusText = when {
        !isConnected -> "Touchpad Disabled (Not Connected)"
        !rc.receiverSupportsRemoteControl -> "Peer is M2-only (Remote Input Unsupported)"
        !rc.accessibilityReady -> "Receiver Accessibility Service Inactive"
        !rc.screenInteractive -> "Receiver Screen Locked"
        !rc.authorized -> "Awaiting Receiver Owner Permission"
        dragLockActive -> "Drag Mode Active — Slide to Drag"
        else -> "Wireless Touchpad Active"
    }

    val authBadgeLabel = when {
        !isConnected -> state.sessionState.phase.label
        remoteReady -> "Authorized"
        !rc.accessibilityReady -> "A11y Off"
        !rc.screenInteractive -> "Screen Locked"
        else -> "Locked"
    }
    val authBadgeTone = when {
        remoteReady -> StatusTone.SUCCESS
        isConnected -> StatusTone.WARNING
        state.sessionState is SessionState.Error || state.sessionState is SessionState.Rejected -> StatusTone.ERROR
        else -> StatusTone.NEUTRAL
    }

    val touchpadSurface = @Composable { surfaceHeight: Int ->
        var padSize by remember { mutableStateOf(IntSize(1, 1)) }

        val activeBorder = if (remoteReady) MaterialTheme.colorScheme.primary else semantic.border

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(surfaceHeight.dp)
                .onSizeChanged { padSize = it }
                .pointerInput(remoteReady, dragLockActive, padSize) {
                    if (!remoteReady) return@pointerInput
                    var pendingTapJob: Job? = null
                    var lastTapMs = 0L
                    var lastMoveEmitMs = 0L
                    var accumDx = 0f
                    var accumDy = 0f
                    var scrollAccumX = 0f
                    var scrollAccumY = 0f
                    var lastScrollEmitMs = 0L

                    awaitPointerEventScope {
                        while (true) {
                            val downEvent = awaitPointerEvent()
                            val downChanges = downEvent.changes.filter { it.pressed }
                            if (downChanges.isEmpty()) continue

                            val firstDown = downChanges.first()
                            val startPos = firstDown.position
                            val downTimeMs = System.currentTimeMillis()
                            var movedBeyondSlop = false
                            var twoFingerUsed = downChanges.size >= 2
                            var holdDragStarted = false
                            var lastSinglePos = startPos
                            var lastTwoCentroid = if (downChanges.size >= 2) {
                                Offset(
                                    (downChanges[0].position.x + downChanges[1].position.x) / 2f,
                                    (downChanges[0].position.y + downChanges[1].position.y) / 2f,
                                )
                            } else {
                                Offset.Zero
                            }

                            while (true) {
                                val ev = awaitPointerEvent()
                                val pressed = ev.changes.filter { it.pressed }
                                if (pressed.isEmpty()) {
                                    // Flush remaining pointer delta
                                    if (abs(accumDx) > 0.5f || abs(accumDy) > 0.5f) {
                                        val minSide = min(padSize.width, padSize.height).coerceAtLeast(1).toFloat()
                                        onPointerMove(accumDx / minSide, accumDy / minSide, dragLockActive || holdDragStarted)
                                        accumDx = 0f
                                        accumDy = 0f
                                    }
                                    if (abs(scrollAccumX) > 6f || abs(scrollAccumY) > 6f) {
                                        val minSide = min(padSize.width, padSize.height).coerceAtLeast(1).toFloat()
                                        onScroll(
                                            (scrollAccumX / minSide).coerceIn(-0.8f, 0.8f),
                                            (scrollAccumY / minSide).coerceIn(-0.8f, 0.8f),
                                        )
                                        scrollAccumX = 0f
                                        scrollAccumY = 0f
                                    }
                                    if (holdDragStarted) {
                                        onDragEnd()
                                        holdDragStarted = false
                                    } else if (!movedBeyondSlop && !twoFingerUsed) {
                                        val heldMs = System.currentTimeMillis() - downTimeMs
                                        if (heldMs >= 450L) {
                                            pendingTapJob?.cancel()
                                            triggerHaptic(longPress = true)
                                            onLongPress()
                                        } else {
                                            val now = System.currentTimeMillis()
                                            if (now - lastTapMs <= 260L && pendingTapJob?.isActive == true) {
                                                pendingTapJob?.cancel()
                                                lastTapMs = 0L
                                                triggerHaptic()
                                                onDoubleTap()
                                            } else {
                                                lastTapMs = now
                                                pendingTapJob?.cancel()
                                                pendingTapJob = scope.launch {
                                                    delay(260L)
                                                    triggerHaptic()
                                                    onTap()
                                                }
                                            }
                                        }
                                    }
                                    break
                                }

                                if (pressed.size >= 2) {
                                    twoFingerUsed = true
                                    val c = Offset(
                                        (pressed[0].position.x + pressed[1].position.x) / 2f,
                                        (pressed[0].position.y + pressed[1].position.y) / 2f,
                                    )
                                    if (lastTwoCentroid != Offset.Zero) {
                                        val dx = c.x - lastTwoCentroid.x
                                        val dy = c.y - lastTwoCentroid.y
                                        scrollAccumX += dx
                                        scrollAccumY += dy
                                        val now = System.currentTimeMillis()
                                        if (now - lastScrollEmitMs >= 90L && (abs(scrollAccumX) > 12f || abs(scrollAccumY) > 12f)) {
                                            val minSide = min(padSize.width, padSize.height).coerceAtLeast(1).toFloat()
                                            onScroll(
                                                (scrollAccumX / minSide).coerceIn(-0.8f, 0.8f),
                                                (scrollAccumY / minSide).coerceIn(-0.8f, 0.8f),
                                            )
                                            scrollAccumX = 0f
                                            scrollAccumY = 0f
                                            lastScrollEmitMs = now
                                        }
                                    }
                                    lastTwoCentroid = c
                                    pressed.forEach { it.consume() }
                                } else if (!twoFingerUsed) {
                                    val p = pressed.first()
                                    val curPos = p.position
                                    val delta = curPos - lastSinglePos
                                    lastSinglePos = curPos

                                    if (!movedBeyondSlop && hypot(curPos.x - startPos.x, curPos.y - startPos.y) > 14f) {
                                        movedBeyondSlop = true
                                        val elapsed = System.currentTimeMillis() - downTimeMs
                                        if (elapsed >= 380L && !dragLockActive && !holdDragStarted) {
                                            holdDragStarted = true
                                            triggerHaptic(longPress = true)
                                            onDragStart()
                                        }
                                    }
                                    if (movedBeyondSlop) {
                                        accumDx += delta.x
                                        accumDy += delta.y
                                        val now = System.currentTimeMillis()
                                        if (now - lastMoveEmitMs >= 20L && (abs(accumDx) > 1f || abs(accumDy) > 1f)) {
                                            val minSide = min(padSize.width, padSize.height).coerceAtLeast(1).toFloat()
                                            onPointerMove(
                                                accumDx / minSide,
                                                accumDy / minSide,
                                                dragLockActive || holdDragStarted,
                                            )
                                            accumDx = 0f
                                            accumDy = 0f
                                            lastMoveEmitMs = now
                                        }
                                    }
                                    p.consume()
                                }
                            }
                        }
                    }
                },
            shape = RoundedCornerShape(16.dp),
            color = if (remoteReady) semantic.elevatedSurface else semantic.elevatedSurface.copy(alpha = 0.7f),
            border = BorderStroke(if (remoteReady) 1.5.dp else 1.dp, activeBorder),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatusBadge(label = authBadgeLabel, tone = authBadgeTone)
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (remoteReady) {
                            "1-finger move/tap/double-tap • Long-press-then-drag or Drag Lock • 2-finger scroll"
                        } else if (isConnected) {
                            rc.statusReason ?: "Tap 'Allow Remote Control' on Receiver Home to unlock input."
                        } else {
                            "Connect and authorize from Receiver Home to control pointer and gestures."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.secondaryText,
                    )
                }
            }
        }
    }

    val controlsPanel = @Composable {
        TouchBridgeSectionCard(
            title = "Pointer & Drag Actions",
            headerAction = {
                StatusBadge(
                    label = if (dragLockActive) "Dragging" else "Ready",
                    tone = if (dragLockActive) StatusTone.WARNING else if (remoteReady) StatusTone.SUCCESS else StatusTone.NEUTRAL,
                )
            },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TouchBridgePrimaryButton(
                    text = "Left Click",
                    onClick = {
                        triggerHaptic()
                        onTap()
                    },
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
                TouchBridgeSecondaryButton(
                    text = "Double Tap",
                    onClick = {
                        triggerHaptic()
                        onDoubleTap()
                    },
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TouchBridgeSecondaryButton(
                    text = "Long Press",
                    onClick = {
                        triggerHaptic(longPress = true)
                        onLongPress()
                    },
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
                TouchBridgeSecondaryButton(
                    text = if (dragLockActive) "Release Drag" else "Hold Drag",
                    onClick = {
                        triggerHaptic(longPress = true)
                        if (dragLockActive) {
                            dragLockActive = false
                            onDragEnd()
                        } else {
                            dragLockActive = true
                            onDragStart()
                        }
                    },
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
            }
            TouchBridgeSecondaryButton(
                text = "Cancel Active Gesture",
                onClick = {
                    dragLockActive = false
                    onCancelGestures()
                },
                enabled = isConnected,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        TouchBridgeSectionCard(
            title = "More controls",
            subtitle = "Scroll, swipe, sensitivity & diagnostics",
            headerAction = {
                TouchBridgeSecondaryButton(
                    text = if (showAdvancedControls) "Hide" else "Show",
                    onClick = { showAdvancedControls = !showAdvancedControls },
                )
            },
        ) {
            if (showAdvancedControls) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TouchBridgeSecondaryButton(
                        text = "Scroll Up",
                        onClick = { onScroll(0f, 0.42f) },
                        enabled = remoteReady,
                        modifier = Modifier.weight(1f),
                    )
                    TouchBridgeSecondaryButton(
                        text = "Scroll Down",
                        onClick = { onScroll(0f, -0.42f) },
                        enabled = remoteReady,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TouchBridgeSecondaryButton(
                        text = "Scroll Left",
                        onClick = { onScroll(0.42f, 0f) },
                        enabled = remoteReady,
                        modifier = Modifier.weight(1f),
                    )
                    TouchBridgeSecondaryButton(
                        text = "Scroll Right",
                        onClick = { onScroll(-0.42f, 0f) },
                        enabled = remoteReady,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TouchBridgeSecondaryButton(
                        text = "Swipe Left",
                        onClick = { onSwipe(RemoteSwipeDirection.LEFT) },
                        enabled = remoteReady,
                        modifier = Modifier.weight(1f),
                    )
                    TouchBridgeSecondaryButton(
                        text = "Swipe Right",
                        onClick = { onSwipe(RemoteSwipeDirection.RIGHT) },
                        enabled = remoteReady,
                        modifier = Modifier.weight(1f),
                    )
                }
                KeyValueRow(
                    label = "Sensitivity",
                    value = String.format(Locale.US, "%.1fx", state.settings.touchpadSensitivity),
                )
                Slider(
                    value = state.settings.touchpadSensitivity,
                    onValueChange = onSensitivityChange,
                    valueRange = UserSettings.MIN_TOUCHPAD_SENSITIVITY..UserSettings.MAX_TOUCHPAD_SENSITIVITY,
                    modifier = Modifier.fillMaxWidth(),
                )
                state.activeSessionInfo?.let { info ->
                    KeyValueRow(
                        label = "Receiver",
                        value = "${info.peerDisplayName} (${CryptoPrimitives.formatShortFingerprint(info.peerFingerprintSha256)})",
                    )
                }
                if (rc.displayWidthPx > 0 && rc.displayHeightPx > 0) {
                    KeyValueRow(
                        label = "Display",
                        value = "${rc.displayWidthPx}x${rc.displayHeightPx}",
                    )
                }
                rc.lastCommandRttMs?.let { rtt ->
                    KeyValueRow(
                        label = "Command RTT",
                        value = "$rtt ms (${rc.sentCommandCount} sent)",
                        valueColor = semantic.connected,
                    )
                }
                TouchBridgeSecondaryButton(
                    text = "Settings",
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        TouchBridgeSectionCard(title = "Navigation") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TouchBridgeSecondaryButton(
                    text = "Back",
                    onClick = {
                        triggerHaptic()
                        onNavBack()
                    },
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
                TouchBridgeSecondaryButton(
                    text = "Home",
                    onClick = {
                        triggerHaptic()
                        onNavHome()
                    },
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
                TouchBridgeSecondaryButton(
                    text = "Recents",
                    onClick = {
                        triggerHaptic()
                        onNavRecents()
                    },
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val wide = maxWidth >= 600.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ConnectionStatusBanner(
                sessionState = state.sessionState,
                subtitle = state.activeSessionInfo?.let { info ->
                    "Target: ${info.peerDisplayName} (${CryptoPrimitives.formatShortFingerprint(info.peerFingerprintSha256)}) • ${authBadgeLabel}"
                } ?: "Remote pointer and gestures require an active authenticated session.",
            )

            if (!state.noticeMessage.isNullOrBlank()) {
                TouchBridgeSectionCard(
                    title = "Status Notice",
                    subtitle = state.noticeMessage,
                    selected = state.sessionState is SessionState.Error || state.sessionState is SessionState.Rejected,
                    headerAction = {
                        TouchBridgeSecondaryButton(
                            text = "Dismiss",
                            onClick = onDismissNotice,
                        )
                    },
                ) {}
            }

            if (canDisconnect) {
                TouchBridgeSecondaryButton(
                    text = "Disconnect Session",
                    onClick = onDisconnect,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (wide) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1.1f),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        touchpadSurface(440)
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        controlsPanel()
                    }
                }
            } else {
                touchpadSurface(360)
                controlsPanel()
            }
        }
    }
}
