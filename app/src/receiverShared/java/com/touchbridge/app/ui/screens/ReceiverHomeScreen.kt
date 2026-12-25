package com.touchbridge.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.touchbridge.app.core.connectivity.AdvertisementStatus
import com.touchbridge.app.core.connectivity.FileTransferControlState
import com.touchbridge.app.core.model.StatusTone
import com.touchbridge.app.core.security.CryptoPrimitives
import com.touchbridge.app.core.session.SessionState
import com.touchbridge.app.receiver.ReceiverUiState
import com.touchbridge.app.ui.components.ConnectionStatusBanner
import com.touchbridge.app.ui.components.EmptyStatePanel
import com.touchbridge.app.ui.components.KeyValueRow
import com.touchbridge.app.ui.components.StatusBadge
import com.touchbridge.app.ui.components.TouchBridgePrimaryButton
import com.touchbridge.app.ui.components.TouchBridgeSecondaryButton
import com.touchbridge.app.ui.components.TouchBridgeSectionCard
import com.touchbridge.app.ui.theme.LocalTouchBridgeColors

@Composable
fun ReceiverHomeScreen(
    state: ReceiverUiState,
    isWideLayout: Boolean,
    onRefreshStatus: () -> Unit,
    onOpenPermissions: () -> Unit,
    onStartAvailability: () -> Unit,
    onStopAvailability: () -> Unit,
    onStartPairing: () -> Unit,
    onCancelPairing: () -> Unit,
    onApprovePairing: () -> Unit,
    onRejectPairing: () -> Unit,
    onDisconnectController: () -> Unit,
    onRevokeController: (String) -> Unit,
    onForgetController: (String) -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
    onAuthorizeRemoteControl: () -> Unit = {},
    onStopRemoteControl: () -> Unit = {},
    onStartScreenStream: () -> Unit = {},
    onStopScreenStream: () -> Unit = {},
    onDeclineScreenStream: () -> Unit = {},
    onSendFileToController: () -> Unit = {},
    onAcceptIncomingFile: (String) -> Unit = {},
    onDeclineIncomingFile: (String) -> Unit = {},
    onCancelFileTransfer: () -> Unit = {},
) {
    val semantic = LocalTouchBridgeColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (!state.sessionState.isConnected) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Share this device.",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "Let another trusted device view or control this screen.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = semantic.secondaryText,
                )
            }
        }

        ConnectionStatusBanner(
            sessionState = state.sessionState,
            subtitle = if (state.sessionState.isConnected) {
                if (state.screenStreamActive) {
                    "Sharing live screen • Encrypted local Wi-Fi"
                } else {
                    "Connected • You stay in control of sharing & remote input"
                }
            } else {
                "${state.settings.deviceDisplayName} • Ready on local Wi-Fi"
            },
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

        val pending = state.pendingApproval
        if (pending != null) {
            TouchBridgeSectionCard(
                title = "Incoming Pairing Request",
                subtitle = "Confirm this controller matches before granting encrypted trust.",
                selected = true,
                headerAction = { StatusBadge(label = "Approval Needed", tone = StatusTone.WARNING) },
            ) {
                KeyValueRow(label = "Controller Name", value = pending.controllerDisplayName)
                KeyValueRow(label = "Controller ID", value = pending.controllerShortFingerprint)
                KeyValueRow(label = "Verification Code", value = pending.verificationCode)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TouchBridgePrimaryButton(
                        text = "Approve Pairing",
                        onClick = onApprovePairing,
                        modifier = Modifier.weight(1f),
                    )
                    TouchBridgeSecondaryButton(
                        text = "Reject",
                        onClick = onRejectPairing,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (isWideLayout) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                ReceiverReadinessCard(
                    state = state,
                    onRefreshStatus = onRefreshStatus,
                    onOpenPermissions = onOpenPermissions,
                    modifier = Modifier.weight(1f),
                )
                ReceiverSessionControlCard(
                    state = state,
                    onStartAvailability = onStartAvailability,
                    onStopAvailability = onStopAvailability,
                    onStartPairing = onStartPairing,
                    onCancelPairing = onCancelPairing,
                    onAuthorizeRemoteControl = onAuthorizeRemoteControl,
                    onStopRemoteControl = onStopRemoteControl,
                    onStartScreenStream = onStartScreenStream,
                    onStopScreenStream = onStopScreenStream,
                    onDeclineScreenStream = onDeclineScreenStream,
                    onSendFileToController = onSendFileToController,
                    onAcceptIncomingFile = onAcceptIncomingFile,
                    onDeclineIncomingFile = onDeclineIncomingFile,
                    onCancelFileTransfer = onCancelFileTransfer,
                    onDisconnectController = onDisconnectController,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            ReceiverReadinessCard(
                state = state,
                onRefreshStatus = onRefreshStatus,
                onOpenPermissions = onOpenPermissions,
            )
            ReceiverSessionControlCard(
                state = state,
                onStartAvailability = onStartAvailability,
                onStopAvailability = onStopAvailability,
                onStartPairing = onStartPairing,
                onCancelPairing = onCancelPairing,
                onAuthorizeRemoteControl = onAuthorizeRemoteControl,
                onStopRemoteControl = onStopRemoteControl,
                onStartScreenStream = onStartScreenStream,
                onStopScreenStream = onStopScreenStream,
                onDeclineScreenStream = onDeclineScreenStream,
                onSendFileToController = onSendFileToController,
                onAcceptIncomingFile = onAcceptIncomingFile,
                onDeclineIncomingFile = onDeclineIncomingFile,
                onCancelFileTransfer = onCancelFileTransfer,
                onDisconnectController = onDisconnectController,
            )
        }

        TouchBridgeSectionCard(
            title = "Local Network Availability",
            subtitle = "TLS control endpoint and NSD advertisement status",
            headerAction = {
                StatusBadge(
                    label = if (state.readiness.localNetworkAvailable) "LAN Ready" else "Offline",
                    tone = if (state.readiness.localNetworkAvailable) StatusTone.SUCCESS else StatusTone.ERROR,
                )
            },
        ) {
            KeyValueRow(label = "Transport", value = state.networkSnapshot.transportLabel)
            KeyValueRow(
                label = "Local IPv4",
                value = if (state.readiness.localIpv4Addresses.isEmpty()) {
                    "None detected"
                } else {
                    state.readiness.localIpv4Addresses.joinToString("\n")
                },
            )
            if (state.localShortFingerprint.isNotBlank()) {
                KeyValueRow(label = "Receiver ID", value = state.localShortFingerprint)
            }
            KeyValueRow(
                label = "NSD Advertisement",
                value = when (val adv = state.advertisementStatus) {
                    is AdvertisementStatus.Registered -> "${adv.serviceName} (port ${adv.port})"
                    is AdvertisementStatus.Error -> adv.reason
                    AdvertisementStatus.Stopped -> "Inactive"
                },
            )
        }

        TouchBridgeSectionCard(
            title = "Trusted Controllers",
            subtitle = "Paired devices allowed to reconnect using pinned mutual-TLS certificates",
        ) {
            if (state.trustedControllers.isEmpty()) {
                EmptyStatePanel(
                    title = "No paired controllers",
                    message = "Start receiver availability and generate a pairing QR code above to pair a controller.",
                )
            } else {
                state.trustedControllers.forEach { peer ->
                    val isThisConnected = state.sessionState.isConnected &&
                        state.connectedControllerFingerprint == peer.fingerprintSha256
                    TouchBridgeSectionCard(
                        title = peer.displayName,
                        subtitle = "ID ${peer.shortFingerprint} • ${peer.lastKnownHost}",
                        selected = isThisConnected,
                        headerAction = {
                            StatusBadge(
                                label = when {
                                    peer.revoked -> "Revoked"
                                    isThisConnected -> "Connected"
                                    else -> "Trusted"
                                },
                                tone = when {
                                    peer.revoked -> StatusTone.ERROR
                                    isThisConnected -> StatusTone.SUCCESS
                                    else -> StatusTone.INFO
                                },
                            )
                        },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (!peer.revoked) {
                                TouchBridgeSecondaryButton(
                                    text = "Revoke Trust",
                                    onClick = { onRevokeController(peer.fingerprintSha256) },
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                TouchBridgeSecondaryButton(
                                    text = "Remove Record",
                                    onClick = { onForgetController(peer.fingerprintSha256) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReceiverReadinessCard(
    state: ReceiverUiState,
    onRefreshStatus: () -> Unit,
    onOpenPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalTouchBridgeColors.current
    val readiness = state.readiness

    TouchBridgeSectionCard(
        title = "Device Readiness",
        subtitle = "Live status read directly from Android OS.",
        modifier = modifier,
        headerAction = {
            StatusBadge(
                label = if (readiness.isReadyForSessionSetup) "Ready" else "Setup Needed",
                tone = if (readiness.isReadyForSessionSetup) StatusTone.SUCCESS else StatusTone.NEUTRAL,
            )
        },
    ) {
        KeyValueRow(
            label = "Accessibility Service",
            value = when {
                readiness.isAccessibilityReady -> "Active & Gesture Ready"
                readiness.accessibilityEnabledInSettings -> "Enabled (Binding)"
                else -> "Disabled"
            },
            valueColor = if (readiness.isAccessibilityReady) semantic.connected else semantic.error,
        )
        KeyValueRow(
            label = "Notifications (API 33+)",
            value = if (readiness.notificationPermissionGranted) "Granted" else "Not granted",
            valueColor = if (readiness.notificationPermissionGranted) semantic.connected else semantic.error,
        )
        KeyValueRow(
            label = "Screen Capture",
            value = if (readiness.mediaProjectionActive) "Active" else "Inactive (Per-session consent)",
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TouchBridgePrimaryButton(
                text = "Manage Permissions",
                onClick = onOpenPermissions,
                modifier = Modifier.weight(1f),
            )
            TouchBridgeSecondaryButton(
                text = "Refresh",
                onClick = onRefreshStatus,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ReceiverSessionControlCard(
    state: ReceiverUiState,
    onStartAvailability: () -> Unit,
    onStopAvailability: () -> Unit,
    onStartPairing: () -> Unit,
    onCancelPairing: () -> Unit,
    onAuthorizeRemoteControl: () -> Unit,
    onStopRemoteControl: () -> Unit,
    onStartScreenStream: () -> Unit,
    onStopScreenStream: () -> Unit,
    onDeclineScreenStream: () -> Unit,
    onSendFileToController: () -> Unit,
    onAcceptIncomingFile: (String) -> Unit,
    onDeclineIncomingFile: (String) -> Unit,
    onCancelFileTransfer: () -> Unit,
    onDisconnectController: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalTouchBridgeColors.current
    val context = LocalContext.current
    val activePairing = state.activePairingSession
    val qrBitmap = state.pairingQrBitmap

    TouchBridgeSectionCard(
        title = "Receiver Session",
        subtitle = when {
            state.sessionState.isConnected -> state.sessionState.displayLabel
            state.receiverAvailable -> "Listening on TLS port ${state.listeningPort ?: "-"}"
            else -> "Listener stopped"
        },
        modifier = modifier,
        headerAction = {
            StatusBadge(
                label = if (state.receiverAvailable) state.sessionState.phase.label else "Offline",
                tone = when {
                    state.sessionState.isConnected -> StatusTone.SUCCESS
                    state.receiverAvailable -> StatusTone.INFO
                    else -> StatusTone.NEUTRAL
                },
            )
        },
    ) {
        if (!state.receiverAvailable) {
            TouchBridgePrimaryButton(
                text = "Start Receiver Availability",
                onClick = onStartAvailability,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            TouchBridgeSecondaryButton(
                text = "Stop Receiver",
                onClick = onStopAvailability,
                modifier = Modifier.fillMaxWidth(),
            )

            if (state.sessionState.isConnected) {
                state.connectedControllerFingerprint?.let { fp ->
                    KeyValueRow(
                        label = "Connected ID",
                        value = CryptoPrimitives.formatShortFingerprint(fp),
                        valueColor = semantic.connected,
                    )
                }
                KeyValueRow(
                    label = "Remote Control",
                    value = when {
                        state.remoteControlAuthorized -> "Active & Authorized"
                        !state.readiness.isAccessibilityReady -> "Accessibility Disabled"
                        else -> "Locked (Authorization Needed)"
                    },
                    valueColor = when {
                        state.remoteControlAuthorized -> semantic.connected
                        !state.readiness.isAccessibilityReady -> semantic.error
                        else -> semantic.secondaryText
                    },
                )
                state.lastRemoteActionLabel?.let { lastAct ->
                    KeyValueRow(label = "Last Remote Input", value = lastAct)
                }
                if (state.remoteControlAuthorized) {
                    TouchBridgeSecondaryButton(
                        text = "Stop Remote Control",
                        onClick = onStopRemoteControl,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    TouchBridgePrimaryButton(
                        text = "Allow Remote Control",
                        onClick = onAuthorizeRemoteControl,
                        enabled = state.readiness.isAccessibilityReady,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (!state.readiness.isAccessibilityReady) {
                        Text(
                            text = "Enable TouchBridge Accessibility Service in Permissions to allow remote gestures.",
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.secondaryText,
                        )
                    }
                }
                KeyValueRow(
                    label = "Live Screen Stream",
                    value = when {
                        state.screenStreamActive && state.streamWidthPx > 0 ->
                            "Streaming (${state.streamWidthPx}x${state.streamHeightPx})"
                        state.screenStreamActive -> "Streaming Active"
                        state.streamRequestPending ->
                            "Requested (${state.requestedStreamQuality.label})"
                        else -> "Inactive (Consent Required)"
                    },
                    valueColor = when {
                        state.screenStreamActive -> semantic.connected
                        state.streamRequestPending -> MaterialTheme.colorScheme.primary
                        else -> semantic.secondaryText
                    },
                )
                if (state.screenStreamActive) {
                    TouchBridgeSecondaryButton(
                        text = "Stop Screen Sharing",
                        onClick = onStopScreenStream,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else if (state.streamRequestPending) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TouchBridgePrimaryButton(
                            text = "Allow & Share Screen",
                            onClick = onStartScreenStream,
                            modifier = Modifier.weight(1f),
                        )
                        TouchBridgeSecondaryButton(
                            text = "Decline",
                            onClick = onDeclineScreenStream,
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    TouchBridgeSecondaryButton(
                        text = "Share Screen (Live View)",
                        onClick = onStartScreenStream,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                val rxXfer = state.activeFileTransfer
                KeyValueRow(
                    label = "File Transfer (M5)",
                    value = if (rxXfer != null) {
                        "${rxXfer.fileName} (${rxXfer.state.name} ${rxXfer.progressPercent}%)"
                    } else {
                        "Ready (Explicit Consent & SHA-256)"
                    },
                )
                if (rxXfer != null) {
                    rxXfer.statusReason?.let { KeyValueRow(label = "Transfer Detail", value = it) }
                    if (rxXfer.awaitingConsent) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TouchBridgePrimaryButton(
                                text = "Accept File",
                                onClick = { onAcceptIncomingFile(rxXfer.transferId) },
                                modifier = Modifier.weight(1f),
                            )
                            TouchBridgeSecondaryButton(
                                text = "Decline",
                                onClick = { onDeclineIncomingFile(rxXfer.transferId) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else if (rxXfer.state in setOf(FileTransferControlState.PENDING, FileTransferControlState.TRANSFERRING)) {
                        TouchBridgeSecondaryButton(
                            text = "Cancel Transfer",
                            onClick = onCancelFileTransfer,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                TouchBridgeSecondaryButton(
                    text = "Send File to Controller",
                    onClick = onSendFileToController,
                    enabled = rxXfer == null || rxXfer.state !in setOf(FileTransferControlState.PENDING, FileTransferControlState.TRANSFERRING),
                    modifier = Modifier.fillMaxWidth(),
                )
                TouchBridgeSecondaryButton(
                    text = "Disconnect Controller",
                    onClick = onDisconnectController,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (activePairing == null) {
                TouchBridgePrimaryButton(
                    text = "Start Pairing Session",
                    onClick = onStartPairing,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                KeyValueRow(
                    label = "Endpoint",
                    value = "${activePairing.host}:${activePairing.port}",
                )
                KeyValueRow(
                    label = "Expires In",
                    value = "${state.pairingRemainingSeconds}s",
                )
                if (qrBitmap != null) {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .background(Color.White, RoundedCornerShape(12.dp))
                                .padding(10.dp),
                        ) {
                            Image(
                                bitmap = qrBitmap,
                                contentDescription = "Receiver Pairing QR Code",
                                modifier = Modifier.size(180.dp),
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TouchBridgeSecondaryButton(
                        text = "Copy Pairing URI",
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(
                                ClipData.newPlainText("TouchBridge Pairing URI", activePairing.qrPayload)
                            )
                        },
                        modifier = Modifier.weight(1f),
                    )
                    TouchBridgeSecondaryButton(
                        text = "Cancel Pairing",
                        onClick = onCancelPairing,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        Text(
            text = "Pairing requires explicit on-screen approval and mutual TLS certificate pinning.",
            style = MaterialTheme.typography.bodySmall,
            color = semantic.secondaryText,
        )
    }
}
