package com.touchbridge.app.ui.screens

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.touchbridge.app.core.model.AccessibilityDiagnosticState
import com.touchbridge.app.core.model.DiagnosticStatus
import com.touchbridge.app.core.model.MediaProjectionDiagnosticState
import com.touchbridge.app.core.model.NetworkDiagnosticState
import com.touchbridge.app.core.model.ThemeMode
import com.touchbridge.app.ui.components.DiagnosticKeyValue
import com.touchbridge.app.ui.components.DiagnosticSectionCard
import com.touchbridge.app.ui.components.TouchBridgePrimaryButton
import com.touchbridge.app.ui.components.TouchBridgeSecondaryButton
import com.touchbridge.app.ui.theme.LocalTouchBridgeColors

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun DiagnosticScreen(
    themeMode: ThemeMode,
    accessibilityState: AccessibilityDiagnosticState,
    mediaProjectionState: MediaProjectionDiagnosticState,
    networkState: NetworkDiagnosticState,
    pendingConsentGesture: PendingConsentGesture?,
    onSelectTheme: (ThemeMode) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRefreshStatus: () -> Unit,
    onTargetCoordinatesChanged: (Float, Float) -> Unit,
    onTargetBoxTouched: () -> Unit,
    onRequestConsentGesture: (PendingConsentGesture) -> Unit,
    onConfirmConsentGesture: () -> Unit,
    onDismissConsentDialog: () -> Unit,
    onToggleOverlay: () -> Unit,
    onNudgeOverlay: () -> Unit,
    onCenterOverlay: () -> Unit,
    onOverlayPassthroughTap: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestMediaProjection: () -> Unit,
    onStopMediaProjection: () -> Unit,
    onToggleEchoListener: () -> Unit,
    onProbeHostChange: (String) -> Unit,
    onProbePortChange: (String) -> Unit,
    onRunProbe: () -> Unit,
) {
    val semantic = LocalTouchBridgeColors.current
    val localView = LocalView.current

    if (pendingConsentGesture != null) {
        val description = when (pendingConsentGesture) {
            PendingConsentGesture.TAP_TARGET ->
                "TouchBridge will dispatch a single synthetic tap onto the green Gesture Verification Target below."
            PendingConsentGesture.DELAYED_SWIPE ->
                "TouchBridge will wait 2 seconds, then dispatch a single 350ms horizontal swipe across the target area."
        }
        AlertDialog(
            onDismissRequest = onDismissConsentDialog,
            title = { Text("Authorize Diagnostic Gesture") },
            text = { Text(description) },
            confirmButton = {
                TextButton(onClick = onConfirmConsentGesture) {
                    Text("Authorize")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissConsentDialog) {
                    Text("Cancel")
                }
            },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = semantic.elevatedSurface,
                border = BorderStroke(1.dp, semantic.border),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "TouchBridge — M0 Diagnostics",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Technical feasibility verification on ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT}).",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.secondaryText,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = themeMode == mode,
                                onClick = { onSelectTheme(mode) },
                                label = { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                }
            }

            // 1. Accessibility Service Status
            val a11yStatus = when {
                accessibilityState.isServiceConnected && accessibilityState.canPerformGestures -> DiagnosticStatus.PASSED
                accessibilityState.isEnabledInSettings -> DiagnosticStatus.IN_PROGRESS
                else -> DiagnosticStatus.STOPPED
            }
            val a11yLabel = when (a11yStatus) {
                DiagnosticStatus.PASSED -> "Active"
                DiagnosticStatus.IN_PROGRESS -> "Enabled / Binding"
                else -> "Disabled"
            }

            DiagnosticSectionCard(
                title = "1. Accessibility Service",
                status = a11yStatus,
                statusLabel = a11yLabel,
            ) {
                DiagnosticKeyValue(
                    label = "Enabled in Android Settings",
                    value = if (accessibilityState.isEnabledInSettings) "Yes" else "No",
                    valueColor = if (accessibilityState.isEnabledInSettings) semantic.connected else semantic.secondaryText,
                )
                DiagnosticKeyValue(
                    label = "Live Service Connected",
                    value = if (accessibilityState.isServiceConnected) "Connected" else "Not connected",
                    valueColor = if (accessibilityState.isServiceConnected) semantic.connected else semantic.error,
                )
                DiagnosticKeyValue(
                    label = "Gesture Dispatch Capability",
                    value = if (accessibilityState.canPerformGestures) "Granted" else "Unavailable",
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TouchBridgePrimaryButton(
                        text = "Open Accessibility Settings",
                        onClick = onOpenAccessibilitySettings,
                    )
                    TouchBridgeSecondaryButton(
                        text = "Refresh Status",
                        onClick = onRefreshStatus,
                    )
                }
            }

            // 2. Consent-Based Gesture Test
            DiagnosticSectionCard(
                title = "2. Consent-Based Gesture Dispatch",
                status = accessibilityState.gestureStatus,
                statusLabel = accessibilityState.gestureStatus.name,
            ) {
                Text(
                    text = accessibilityState.gestureMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                accessibilityState.lastError?.let { err ->
                    Text(
                        text = "Error: $err",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.error,
                    )
                }

                // Real Compose touch target measured in physical screen coordinates
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .onGloballyPositioned { coords ->
                            val viewLoc = IntArray(2)
                            localView.getLocationOnScreen(viewLoc)
                            val bounds = coords.boundsInRoot()
                            val centerX = viewLoc[0] + bounds.center.x
                            val centerY = viewLoc[1] + bounds.center.y
                            onTargetCoordinatesChanged(centerX, centerY)
                        }
                        .clickable { onTargetBoxTouched() },
                    shape = RoundedCornerShape(10.dp),
                    color = semantic.connected.copy(alpha = 0.14f),
                    border = BorderStroke(1.5.dp, semantic.connected),
                ) {
                    Box(
                        modifier = Modifier.padding(14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Gesture Verification Target — Verified Hits: ${accessibilityState.verifiedTargetHits}",
                            style = MaterialTheme.typography.labelLarge,
                            color = semantic.connected,
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TouchBridgePrimaryButton(
                        text = "Test Tap (Consent)",
                        onClick = { onRequestConsentGesture(PendingConsentGesture.TAP_TARGET) },
                        enabled = accessibilityState.isServiceConnected,
                    )
                    TouchBridgeSecondaryButton(
                        text = "Test 2s Swipe (Consent)",
                        onClick = { onRequestConsentGesture(PendingConsentGesture.DELAYED_SWIPE) },
                        enabled = accessibilityState.isServiceConnected,
                    )
                }
            }

            // 3. Non-Touchable Cursor Overlay Test
            DiagnosticSectionCard(
                title = "3. Non-Touchable Cursor Overlay",
                status = accessibilityState.overlayStatus,
                statusLabel = if (accessibilityState.overlayVisible) "Visible" else "Hidden",
            ) {
                Text(
                    text = accessibilityState.overlayMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                DiagnosticKeyValue(
                    label = "Overlay Window Type",
                    value = "TYPE_ACCESSIBILITY_OVERLAY (FLAG_NOT_TOUCHABLE)",
                )
                DiagnosticKeyValue(
                    label = "Passthrough Button Taps",
                    value = "${accessibilityState.overlayPassthroughHits}",
                    valueColor = if (accessibilityState.overlayPassthroughHits > 0) semantic.connected else MaterialTheme.colorScheme.onSurface,
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TouchBridgePrimaryButton(
                        text = if (accessibilityState.overlayVisible) "Hide Cursor Overlay" else "Show Cursor Overlay",
                        onClick = onToggleOverlay,
                        enabled = accessibilityState.isServiceConnected,
                    )
                    TouchBridgeSecondaryButton(
                        text = "Nudge (+48px)",
                        onClick = onNudgeOverlay,
                        enabled = accessibilityState.isServiceConnected && accessibilityState.overlayVisible,
                    )
                    TouchBridgeSecondaryButton(
                        text = "Center",
                        onClick = onCenterOverlay,
                        enabled = accessibilityState.isServiceConnected && accessibilityState.overlayVisible,
                    )
                }

                TouchBridgeSecondaryButton(
                    text = "Tap Through Overlay (${accessibilityState.overlayPassthroughHits})",
                    onClick = onOverlayPassthroughTap,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // 4. MediaProjection Permission & Capture Lifecycle
            DiagnosticSectionCard(
                title = "4. MediaProjection Capture Lifecycle",
                status = mediaProjectionState.status,
                statusLabel = if (mediaProjectionState.isCapturing) "Capturing" else mediaProjectionState.status.name,
            ) {
                Text(
                    text = mediaProjectionState.statusMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                DiagnosticKeyValue(
                    label = "Notification Permission (API 33+)",
                    value = if (mediaProjectionState.notificationPermissionGranted) "Granted" else "Not granted",
                    valueColor = if (mediaProjectionState.notificationPermissionGranted) semantic.connected else semantic.error,
                )
                DiagnosticKeyValue(
                    label = "Capture Resolution",
                    value = if (mediaProjectionState.captureWidth > 0) {
                        "${mediaProjectionState.captureWidth}x${mediaProjectionState.captureHeight} @ ${mediaProjectionState.captureDpi}dpi"
                    } else {
                        "Not started"
                    },
                )
                DiagnosticKeyValue(
                    label = "Frames Received",
                    value = "${mediaProjectionState.framesCaptured}",
                )
                mediaProjectionState.lastError?.let { err ->
                    Text(
                        text = "Error: $err",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.error,
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!mediaProjectionState.notificationPermissionGranted) {
                        TouchBridgeSecondaryButton(
                            text = "Allow Notifications",
                            onClick = onRequestNotificationPermission,
                        )
                    }
                    TouchBridgePrimaryButton(
                        text = "Start Screen Capture",
                        onClick = onRequestMediaProjection,
                        enabled = !mediaProjectionState.isCapturing,
                    )
                    TouchBridgeSecondaryButton(
                        text = "Stop Capture",
                        onClick = onStopMediaProjection,
                        enabled = mediaProjectionState.isCapturing,
                        isDanger = true,
                    )
                }
            }

            // 5. Local Network Reachability (No Gesture Exposure)
            DiagnosticSectionCard(
                title = "5. Local Network Reachability",
                status = networkState.probeStatus,
                statusLabel = if (networkState.isListenerRunning) "Listener On" else networkState.probeStatus.name,
            ) {
                Text(
                    text = "Read-only ping/pong health probe on TCP ${networkState.listenerPort}. Does not accept or dispatch gestures.",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.secondaryText,
                )
                DiagnosticKeyValue(
                    label = "Local IPv4 Interfaces",
                    value = if (networkState.localIpv4Addresses.isEmpty()) {
                        "None detected (check Wi-Fi)"
                    } else {
                        networkState.localIpv4Addresses.joinToString("\n")
                    },
                )
                DiagnosticKeyValue(
                    label = "Echo Listener",
                    value = "${networkState.listenerMessage} (Hits: ${networkState.listenerHits})",
                    valueColor = if (networkState.isListenerRunning) semantic.connected else MaterialTheme.colorScheme.onSurface,
                )

                TouchBridgePrimaryButton(
                    text = if (networkState.isListenerRunning) "Stop Echo Listener" else "Start Echo Listener (${networkState.listenerPort})",
                    onClick = onToggleEchoListener,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = networkState.probeTargetHost,
                        onValueChange = onProbeHostChange,
                        label = { Text("Peer IP / Host") },
                        singleLine = true,
                        modifier = Modifier.weight(2f),
                    )
                    OutlinedTextField(
                        value = networkState.probeTargetPort,
                        onValueChange = onProbePortChange,
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TouchBridgePrimaryButton(
                        text = "Probe Peer",
                        onClick = onRunProbe,
                    )
                    TouchBridgeSecondaryButton(
                        text = "Use Loopback (127.0.0.1)",
                        onClick = { onProbeHostChange("127.0.0.1") },
                    )
                }

                Text(
                    text = networkState.probeMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = when (networkState.probeStatus) {
                        DiagnosticStatus.PASSED -> semantic.connected
                        DiagnosticStatus.FAILED -> semantic.error
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
                networkState.lastError?.let { err ->
                    Text(
                        text = "Error: $err",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.error,
                    )
                }
            }

            // 6. M3 Safe Remote Input Verification Surface
            var remoteTapCount by remember { mutableIntStateOf(0) }
            var remoteDoubleTapCount by remember { mutableIntStateOf(0) }
            var remoteLongPressCount by remember { mutableIntStateOf(0) }
            var remoteSliderVal by remember { mutableFloatStateOf(0f) }
            val hScroll = rememberScrollState()
            val vScroll = rememberScrollState()
            val scrollLabel by remember {
                derivedStateOf { "V=${vScroll.value} H=${hScroll.value}" }
            }

            DiagnosticSectionCard(
                title = "6. M3 Remote Input Test Target",
                status = if (remoteTapCount > 0 || remoteDoubleTapCount > 0 || remoteLongPressCount > 0 || remoteSliderVal > 1f) {
                    DiagnosticStatus.PASSED
                } else {
                    DiagnosticStatus.IDLE
                },
                statusLabel = "Taps:$remoteTapCount D:$remoteDoubleTapCount LP:$remoteLongPressCount",
            ) {
                TouchBridgePrimaryButton(
                    text = "M3 Remote Tap Button ($remoteTapCount)",
                    onClick = { remoteTapCount += 1 },
                    modifier = Modifier.fillMaxWidth(),
                )
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 60.dp)
                        .combinedClickable(
                            onClick = { remoteTapCount += 1 },
                            onDoubleClick = { remoteDoubleTapCount += 1 },
                            onLongClick = { remoteLongPressCount += 1 },
                        ),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                    border = BorderStroke(1.dp, semantic.border),
                ) {
                    Box(
                        modifier = Modifier.padding(12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Double-Tap & Long-Press Target (D=$remoteDoubleTapCount, LP=$remoteLongPressCount)",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                DiagnosticKeyValue(
                    label = "Drag Slider Value",
                    value = "${remoteSliderVal.toInt()}%",
                )
                Slider(
                    value = remoteSliderVal,
                    onValueChange = { remoteSliderVal = it },
                    valueRange = 0f..100f,
                    modifier = Modifier.fillMaxWidth(),
                )
                DiagnosticKeyValue(
                    label = "Scroll Offsets",
                    value = scrollLabel,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(hScroll),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (idx in 1..18) {
                        Surface(
                            modifier = Modifier.width(84.dp),
                            shape = RoundedCornerShape(8.dp),
                            color = semantic.elevatedSurface,
                            border = BorderStroke(1.dp, semantic.border),
                        ) {
                            Box(
                                modifier = Modifier.padding(10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("H-$idx", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                        .verticalScroll(vScroll),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (idx in 1..12) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            color = semantic.elevatedSurface,
                            border = BorderStroke(1.dp, semantic.border),
                        ) {
                            Text(
                                text = "Vertical Scroll Row $idx",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
