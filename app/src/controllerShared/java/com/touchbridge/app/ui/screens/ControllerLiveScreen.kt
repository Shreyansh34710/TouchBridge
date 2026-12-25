package com.touchbridge.app.ui.screens

import android.content.Context
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.touchbridge.app.controller.ControllerUiState
import com.touchbridge.app.core.control.FullScreenHoldEvent
import com.touchbridge.app.core.control.FullScreenHoldRecognizer
import com.touchbridge.app.core.model.StatusTone
import com.touchbridge.app.core.model.StreamQualityPreset
import com.touchbridge.app.core.streaming.MediaFramePacket
import com.touchbridge.app.core.streaming.computeAspectFitRect
import com.touchbridge.app.core.streaming.mapContainerTouchToNormalized
import com.touchbridge.app.ui.components.ConnectionStatusBanner
import com.touchbridge.app.ui.components.KeyValueRow
import com.touchbridge.app.ui.components.LiveVideoSurface
import com.touchbridge.app.ui.components.StatusBadge
import com.touchbridge.app.ui.components.TouchBridgePrimaryButton
import com.touchbridge.app.ui.components.TouchBridgeSecondaryButton
import com.touchbridge.app.ui.components.TouchBridgeSectionCard
import com.touchbridge.app.ui.theme.LocalTouchBridgeColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

private const val PREFS_FULLSCREEN_TIP = "touchbridge_ui_prefs"
private const val KEY_FULLSCREEN_TIP_DISMISSED = "fullscreen_hold_tip_dismissed"

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControllerLiveScreen(
    state: ControllerUiState,
    onOpenDevices: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    framesFlow: SharedFlow<MediaFramePacket> = MutableSharedFlow(),
    initialCodecConfig: () -> MediaFramePacket? = { null },
    onRequestStream: (StreamQualityPreset) -> Unit = {},
    onStopStream: () -> Unit = {},
    onRequestKeyframe: () -> Unit = {},
    onSelectQuality: (StreamQualityPreset) -> Unit = {},
    onTapAtNorm: (Float, Float) -> Unit = { _, _ -> },
    onLongPressAtNorm: (Float, Float) -> Unit = { _, _ -> },
    onDragStartAtNorm: (Float, Float) -> Unit = { _, _ -> },
    onDragMoveDelta: (Float, Float) -> Unit = { _, _ -> },
    onDragEnd: () -> Unit = {},
    onSendText: (String) -> Unit = {},
    onNavBack: () -> Unit = {},
    onNavHome: () -> Unit = {},
    onNavRecents: () -> Unit = {},
    onFullScreenChanged: (Boolean) -> Unit = {},
    onOpenTouchpad: () -> Unit = {},
    onOpenFiles: () -> Unit = {},
    onVolumeDown: () -> Unit = {},
    onVolumeMute: () -> Unit = {},
    onVolumeUp: () -> Unit = {},
    onDisconnect: () -> Unit = {},
) {
    val context = LocalContext.current
    val view = LocalView.current
    val semantic = LocalTouchBridgeColors.current
    val isConnected = state.sessionState.isConnected
    val stream = state.screenStreamState
    val rc = state.remoteControlState
    val remoteReady = isConnected && rc.receiverSupportsRemoteControl && rc.authorized && rc.accessibilityReady && rc.screenInteractive
    val videoAspect = if (stream.widthPx > 0 && stream.heightPx > 0) {
        (stream.widthPx.toFloat() / stream.heightPx.toFloat()).coerceIn(0.42f, 2.4f)
    } else {
        16f / 10f
    }

    val prefs = remember(context) {
        context.getSharedPreferences(PREFS_FULLSCREEN_TIP, Context.MODE_PRIVATE)
    }
    var tipDismissed by remember {
        mutableStateOf(prefs.getBoolean(KEY_FULLSCREEN_TIP_DISMISSED, false))
    }
    var isFullScreen by rememberSaveable { mutableStateOf(false) }
    var floatingMenuExpanded by remember { mutableStateOf(false) }
    var floatingKeyboardOpen by remember { mutableStateOf(false) }
    var holdProgress by remember { mutableFloatStateOf(0f) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var textDraft by remember { mutableStateOf("") }

    val recognizer = remember { FullScreenHoldRecognizer() }
    val latestOnFullScreenChanged by rememberUpdatedState(onFullScreenChanged)
    val latestRemoteReady by rememberUpdatedState(remoteReady)
    val latestStreamWidth by rememberUpdatedState(stream.widthPx)
    val latestStreamHeight by rememberUpdatedState(stream.heightPx)
    val latestOnRequestKeyframe by rememberUpdatedState(onRequestKeyframe)

    // Exit full screen automatically if the session drops or stream stops
    LaunchedEffect(isConnected, stream.active) {
        if (isFullScreen && (!isConnected || !stream.active)) {
            isFullScreen = false
            floatingMenuExpanded = false
            floatingKeyboardOpen = false
        }
    }

    LaunchedEffect(isFullScreen) {
        latestOnFullScreenChanged(isFullScreen)
        if (isConnected && stream.active) {
            latestOnRequestKeyframe()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            recognizer.onCancel()
            latestOnFullScreenChanged(false)
        }
    }

    // Drive subtle hold-progress bar & trigger 10-second full-screen toggle
    var isFingerHolding by remember { mutableStateOf(false) }
    LaunchedEffect(isFingerHolding) {
        while (isFingerHolding) {
            val evt = recognizer.onTick(SystemClock.uptimeMillis())
            holdProgress = recognizer.progress
            if (evt is FullScreenHoldEvent.ToggleFullScreen) {
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                isFullScreen = !isFullScreen
                floatingMenuExpanded = false
                floatingKeyboardOpen = false
                holdProgress = 0f
                isFingerHolding = false
                break
            }
            delay(50L)
        }
        holdProgress = 0f
    }

    val latestVideoAspect by rememberUpdatedState(videoAspect)
    val latestFramesFlow by rememberUpdatedState(framesFlow)
    val latestInitialCodecConfig by rememberUpdatedState(initialCodecConfig)
    val latestIsFullScreen by rememberUpdatedState(isFullScreen)
    val latestHoldProgress by rememberUpdatedState(holdProgress)
    val latestStreamState by rememberUpdatedState(stream)

    val mirrorViewportContent = remember {
        movableContentOf<Modifier> { containerMod ->
        BoxWithConstraints(
            contentAlignment = Alignment.Center,
            modifier = containerMod
                .onSizeChanged { viewportSize = it }
                .pointerInput(latestStreamWidth, latestStreamHeight, viewportSize) {
                    if (viewportSize.width <= 0 || viewportSize.height <= 0) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val downPos = down.position
                        recognizer.onDown(downPos.x, downPos.y, SystemClock.uptimeMillis())
                        isFingerHolding = true
                        var cancelled = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                cancelled = true
                                break
                            }
                            if (change.changedToUpIgnoreConsumed()) {
                                val upEvt = recognizer.onUp(SystemClock.uptimeMillis())
                                isFingerHolding = false
                                holdProgress = 0f
                                if (latestRemoteReady) {
                                    when (upEvt) {
                                        is FullScreenHoldEvent.RemoteTap -> {
                                            mapContainerTouchToNormalized(
                                                upEvt.xPx, upEvt.yPx,
                                                viewportSize.width.toFloat(), viewportSize.height.toFloat(),
                                                latestStreamWidth, latestStreamHeight,
                                                clampToEdge = false,
                                            )?.let { onTapAtNorm(it.xNorm, it.yNorm) }
                                        }
                                        is FullScreenHoldEvent.RemoteLongPress -> {
                                            mapContainerTouchToNormalized(
                                                upEvt.xPx, upEvt.yPx,
                                                viewportSize.width.toFloat(), viewportSize.height.toFloat(),
                                                latestStreamWidth, latestStreamHeight,
                                                clampToEdge = false,
                                            )?.let { onLongPressAtNorm(it.xNorm, it.yNorm) }
                                        }
                                        else -> Unit
                                    }
                                }
                                break
                            }
                            val moveEvt = recognizer.onMove(
                                change.position.x,
                                change.position.y,
                                SystemClock.uptimeMillis(),
                            )
                            if (!recognizer.isHolding) {
                                isFingerHolding = false
                                holdProgress = 0f
                            }
                            if (moveEvt is FullScreenHoldEvent.ToggleFullScreen) {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                isFullScreen = !isFullScreen
                                floatingMenuExpanded = false
                                floatingKeyboardOpen = false
                                isFingerHolding = false
                                holdProgress = 0f
                            }
                        }
                        if (cancelled) {
                            recognizer.onCancel()
                            isFingerHolding = false
                            holdProgress = 0f
                        }
                    }
                }
                .pointerInput(latestRemoteReady, latestStreamWidth, latestStreamHeight, viewportSize) {
                    if (!latestRemoteReady || viewportSize.width <= 0 || viewportSize.height <= 0) return@pointerInput
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            recognizer.onCancel()
                            isFingerHolding = false
                            holdProgress = 0f
                            val pt = mapContainerTouchToNormalized(
                                touchXPx = startOffset.x,
                                touchYPx = startOffset.y,
                                containerWidthPx = viewportSize.width.toFloat(),
                                containerHeightPx = viewportSize.height.toFloat(),
                                videoWidthPx = latestStreamWidth,
                                videoHeightPx = latestStreamHeight,
                                clampToEdge = true,
                            )
                            if (pt != null) {
                                onDragStartAtNorm(pt.xNorm, pt.yNorm)
                            }
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val rect = computeAspectFitRect(
                                viewportSize.width.toFloat(),
                                viewportSize.height.toFloat(),
                                latestStreamWidth,
                                latestStreamHeight,
                            )
                            if (rect.widthPx > 1f && rect.heightPx > 1f) {
                                val dxNorm = (dragAmount.x / rect.widthPx).coerceIn(-1f, 1f)
                                val dyNorm = (dragAmount.y / rect.heightPx).coerceIn(-1f, 1f)
                                onDragMoveDelta(dxNorm, dyNorm)
                            }
                        },
                        onDragEnd = { onDragEnd() },
                        onDragCancel = { onDragEnd() },
                    )
                },
        ) {
            val aspect = latestVideoAspect.coerceAtLeast(0.1f)
            val containerW = maxWidth
            val containerH = maxHeight
            val (fitW, fitH) = if (containerW > 0.dp && containerH > 0.dp) {
                val containerRatio = containerW / containerH
                if (containerRatio > aspect) {
                    (containerH * aspect) to containerH
                } else {
                    containerW to (containerW / aspect)
                }
            } else {
                containerW to containerH
            }
            LiveVideoSurface(
                videoWidthPx = latestStreamState.widthPx,
                videoHeightPx = latestStreamState.heightPx,
                framesFlow = latestFramesFlow,
                initialCodecConfig = latestInitialCodecConfig,
                onSurfaceAttached = { latestOnRequestKeyframe() },
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(width = fitW, height = fitH)
                    .clip(RoundedCornerShape(if (latestIsFullScreen) 4.dp else 12.dp)),
            )

            // Subtle 10-second hold progress feedback (hidden unless holding)
            if (latestHoldProgress > 0.04f) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(0.55f)
                        .padding(bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color.Black.copy(alpha = 0.72f),
                    ) {
                        Text(
                            text = if (latestIsFullScreen) "Hold to exit full screen…" else "Hold for full screen…",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                    LinearProgressIndicator(
                        progress = { latestHoldProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = Color.White.copy(alpha = 0.25f),
                    )
                }
            }
        }
        }
    }

    if (isFullScreen && isConnected && stream.active) {
        // Immersive full-screen mode: entire remote screen aspect-fit, zero clutter
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            mirrorViewportContent(Modifier.fillMaxSize().safeDrawingPadding())

            // Collapsible floating controls (consumes pointer events locally so nothing leaks to remote)
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .safeDrawingPadding()
                    .padding(10.dp)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false).consume()
                        }
                    },
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, semantic.border),
                    onClick = { floatingMenuExpanded = !floatingMenuExpanded },
                ) {
                    Text(
                        text = if (floatingMenuExpanded) "Hide" else "Controls • ${stream.liveFps} fps",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }

                AnimatedVisibility(visible = floatingMenuExpanded) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, semantic.border),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                TouchBridgePrimaryButton(
                                    text = "Exit Full Screen",
                                    onClick = {
                                        isFullScreen = false
                                        floatingMenuExpanded = false
                                        floatingKeyboardOpen = false
                                    },
                                )
                                TouchBridgeSecondaryButton(text = "Back", onClick = onNavBack, enabled = remoteReady)
                                TouchBridgeSecondaryButton(text = "Home", onClick = onNavHome, enabled = remoteReady)
                                TouchBridgeSecondaryButton(text = "Recents", onClick = onNavRecents, enabled = remoteReady)
                                TouchBridgeSecondaryButton(
                                    text = "Keyboard",
                                    onClick = { floatingKeyboardOpen = !floatingKeyboardOpen },
                                    enabled = remoteReady,
                                )
                                TouchBridgeSecondaryButton(
                                    text = "Touchpad",
                                    onClick = {
                                        isFullScreen = false
                                        onOpenTouchpad()
                                    },
                                )
                                TouchBridgeSecondaryButton(text = "Vol -", onClick = onVolumeDown, enabled = remoteReady)
                                TouchBridgeSecondaryButton(text = "Mute", onClick = onVolumeMute, enabled = remoteReady)
                                TouchBridgeSecondaryButton(text = "Vol +", onClick = onVolumeUp, enabled = remoteReady)
                                TouchBridgeSecondaryButton(
                                    text = "Files",
                                    onClick = {
                                        isFullScreen = false
                                        onOpenFiles()
                                    },
                                )
                                TouchBridgeSecondaryButton(
                                    text = "Disconnect",
                                    onClick = {
                                        isFullScreen = false
                                        onDisconnect()
                                    },
                                )
                            }
                            if (floatingKeyboardOpen) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedTextField(
                                        value = textDraft,
                                        onValueChange = { if (it.length <= 256) textDraft = it },
                                        label = { Text("Type text") },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TouchBridgePrimaryButton(
                                        text = "Send",
                                        enabled = remoteReady && textDraft.isNotBlank(),
                                        onClick = {
                                            onSendText(textDraft)
                                            textDraft = ""
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    // Standard Live Mirroring Workspace
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ConnectionStatusBanner(
            sessionState = state.sessionState,
            subtitle = when {
                stream.active && stream.connectedToMediaSocket && remoteReady ->
                    "Live mirror + Direct Touch (${stream.widthPx}x${stream.heightPx} • ${stream.liveFps} fps)"
                stream.active && stream.connectedToMediaSocket ->
                    "Live mirror active (${stream.widthPx}x${stream.heightPx} • ${stream.liveFps} fps). Authorize on Receiver to touch directly."
                stream.consentPending ->
                    "Awaiting screen-sharing consent on remote device..."
                isConnected && stream.receiverSupportsScreenStream ->
                    stream.reason ?: "Tap Request Live View or Share Screen on the other device."
                isConnected ->
                    "Connected device has not advertised screen sharing."
                else ->
                    "Connect to a saved device to view and control its screen."
            },
        )

        if (!tipDismissed && isConnected && stream.active) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = semantic.selectedSurface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Hold the live screen for 10 seconds to enter or exit full-screen mode.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    TouchBridgeSecondaryButton(
                        text = "Got it",
                        onClick = {
                            tipDismissed = true
                            prefs.edit().putBoolean(KEY_FULLSCREEN_TIP_DISMISSED, true).apply()
                        },
                    )
                }
            }
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 240.dp, max = 520.dp),
            shape = RoundedCornerShape(16.dp),
            color = semantic.elevatedSurface,
            border = BorderStroke(1.dp, semantic.border),
        ) {
            if (isConnected && stream.active) {
                Box(modifier = Modifier.fillMaxSize()) {
                    mirrorViewportContent(Modifier.fillMaxSize())
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        ) {
                            Text(
                                text = "${stream.liveFps} fps • ${if (remoteReady) "Touch Active" else "View-Only"}",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
                            onClick = { isFullScreen = true },
                        ) {
                            Text(
                                text = "Maximize",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = when {
                                stream.consentPending -> "Awaiting Receiver Consent..."
                                !isConnected -> "No Live Stream Active"
                                else -> "Ready to Stream"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stream.reason
                                ?: "Connect to a trusted device and approve screen sharing to view live video.",
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.secondaryText,
                        )
                        if (!isConnected) {
                            TouchBridgeSecondaryButton(
                                text = "Go to Devices",
                                onClick = onOpenDevices,
                            )
                        } else {
                            TouchBridgePrimaryButton(
                                text = if (stream.consentPending) "Requested (Tap Share on Receiver)" else "Request Live Screen View",
                                onClick = { onRequestStream(state.settings.preferredStreamQuality) },
                                enabled = stream.receiverSupportsScreenStream && !stream.consentPending,
                            )
                        }
                    }
                }
            }
        }

        TouchBridgeSectionCard(
            title = "Stream Controls & Adaptive Quality",
            headerAction = {
                StatusBadge(
                    label = if (stream.active) "Streaming" else if (stream.consentPending) "Pending" else "Idle",
                    tone = when {
                        stream.active -> StatusTone.SUCCESS
                        stream.consentPending -> StatusTone.WARNING
                        else -> StatusTone.NEUTRAL
                    },
                )
            },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (stream.active) {
                    TouchBridgePrimaryButton(
                        text = "Maximize",
                        onClick = { isFullScreen = true },
                        modifier = Modifier.weight(1f),
                    )
                    TouchBridgeSecondaryButton(
                        text = "Stop Stream",
                        onClick = onStopStream,
                        modifier = Modifier.weight(1f),
                    )
                    TouchBridgeSecondaryButton(
                        text = "Sync",
                        onClick = onRequestKeyframe,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    TouchBridgePrimaryButton(
                        text = "Request Live View",
                        onClick = { onRequestStream(state.settings.preferredStreamQuality) },
                        enabled = isConnected && stream.receiverSupportsScreenStream,
                        modifier = Modifier.weight(1f),
                    )
                    TouchBridgeSecondaryButton(
                        text = "Settings",
                        onClick = onOpenSettings,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StreamQualityPreset.entries.forEach { preset ->
                    val selected = state.settings.preferredStreamQuality == preset
                    if (selected) {
                        TouchBridgePrimaryButton(
                            text = preset.label,
                            onClick = { onSelectQuality(preset) },
                            enabled = isConnected,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        TouchBridgeSecondaryButton(
                            text = preset.label,
                            onClick = { onSelectQuality(preset) },
                            enabled = isConnected,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            KeyValueRow(
                label = "Resolution & Rate",
                value = if (stream.active && stream.widthPx > 0) {
                    "${stream.widthPx}x${stream.heightPx} • ${stream.liveFps} fps • ${stream.framesReceived} frames"
                } else {
                    "Preferred: ${state.settings.preferredStreamQuality.label}"
                },
            )
        }

        TouchBridgeSectionCard(
            title = "Supported Text Input",
            subtitle = "Focus a non-password input field on the receiver or copy to its clipboard.",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = textDraft,
                    onValueChange = { if (it.length <= 256) textDraft = it },
                    label = { Text("Text for receiver") },
                    singleLine = true,
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
                TouchBridgePrimaryButton(
                    text = "Send",
                    enabled = remoteReady && textDraft.isNotBlank(),
                    onClick = {
                        onSendText(textDraft)
                        textDraft = ""
                    },
                )
            }
        }

        TouchBridgeSectionCard(
            title = "Navigation Overlay Controls",
            subtitle = if (remoteReady) {
                "Hold 0.5–9s and release for a remote long press, or hold 10s for full screen."
            } else {
                "Authorize Remote Control on the Receiver to unlock navigation buttons."
            },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TouchBridgeSecondaryButton(
                    text = "Back",
                    onClick = onNavBack,
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
                TouchBridgeSecondaryButton(
                    text = "Home",
                    onClick = onNavHome,
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
                TouchBridgeSecondaryButton(
                    text = "Recents",
                    onClick = onNavRecents,
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
