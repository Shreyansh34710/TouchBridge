package com.touchbridge.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.touchbridge.app.controller.ControllerUiState
import com.touchbridge.app.core.connectivity.DiscoveredReceiver
import com.touchbridge.app.core.connectivity.DiscoveryScanStatus
import com.touchbridge.app.core.connectivity.DiscoverySource
import com.touchbridge.app.core.model.StatusTone
import com.touchbridge.app.core.security.TrustedPeerRecord
import com.touchbridge.app.core.session.SessionPhase
import com.touchbridge.app.core.session.SessionState
import com.touchbridge.app.ui.components.ConnectionStatusBanner
import com.touchbridge.app.ui.components.EmptyStatePanel
import com.touchbridge.app.ui.components.KeyValueRow
import com.touchbridge.app.ui.components.LoadingStatePanel
import com.touchbridge.app.ui.components.StatusBadge
import com.touchbridge.app.ui.components.TouchBridgePrimaryButton
import com.touchbridge.app.ui.components.TouchBridgeSecondaryButton
import com.touchbridge.app.ui.components.TouchBridgeSectionCard
import com.touchbridge.app.ui.theme.LocalTouchBridgeColors

@Composable
fun ControllerDevicesScreen(
    state: ControllerUiState,
    onRefreshNetwork: () -> Unit,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onLaunchQrScanner: () -> Unit,
    onPairPayload: (rawPayload: String, hostOverride: String?, portOverride: String?) -> Unit,
    onConnectManual: (host: String, port: String) -> Unit,
    onConnectDiscovered: (DiscoveredReceiver) -> Unit,
    onConnectTrusted: (TrustedPeerRecord, String?, String?) -> Unit,
    onDisconnect: () -> Unit,
    onForgetTrusted: (String) -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalTouchBridgeColors.current
    var manualIp by rememberSaveable { mutableStateOf("") }
    var manualPort by rememberSaveable { mutableStateOf("") }
    var pastedPayload by rememberSaveable { mutableStateOf("") }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }

    val isScanning = state.scanStatus is DiscoveryScanStatus.Scanning
    val isBusyPairingOrConnecting = state.sessionState.phase in setOf(
        SessionPhase.PAIRING,
        SessionPhase.AWAITING_APPROVAL,
        SessionPhase.CONNECTING,
        SessionPhase.RECONNECTING,
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (state.sessionState.isConnected || isBusyPairingOrConnecting) {
            ConnectionStatusBanner(
                sessionState = state.sessionState,
                subtitle = state.pairingVerificationCode?.let {
                    "Verify code $it matches on the other device before approving."
                } ?: state.activeSessionInfo?.peerDisplayName ?: "Secure local Wi-Fi connection",
            )
            TouchBridgeSecondaryButton(
                text = if (state.sessionState.isConnected) "Disconnect" else "Cancel",
                onClick = onDisconnect,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (!state.noticeMessage.isNullOrBlank()) {
            TouchBridgeSectionCard(
                title = "Notice",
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

        // Primary consumer action: QR pairing first
        TouchBridgeSectionCard(
            title = "Add a device",
            subtitle = "Open Share this device on the other phone or tablet and scan its code.",
        ) {
            TouchBridgePrimaryButton(
                text = "Scan QR Code",
                onClick = onLaunchQrScanner,
                enabled = !isBusyPairingOrConnecting,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Saved devices (identity-separated by certificate fingerprint prefix)
        TouchBridgeSectionCard(
            title = "Saved devices",
            subtitle = "Previously paired devices on this network",
        ) {
            if (state.trustedPeers.isEmpty()) {
                EmptyStatePanel(
                    title = "No saved devices yet",
                    message = "Scan a QR code above to pair your first device.",
                )
            } else {
                state.trustedPeers.forEach { peer ->
                    val isThisPeerConnected = state.activeSessionInfo?.peerFingerprintSha256 == peer.fingerprintSha256 &&
                        state.sessionState.isConnected
                    TouchBridgeSectionCard(
                        title = peer.displayName,
                        subtitle = if (isThisPeerConnected) {
                            "Connected • ID ${peer.shortFingerprint.take(4)}"
                        } else {
                            "Saved • ID ${peer.shortFingerprint.take(4)}"
                        },
                        selected = isThisPeerConnected,
                        headerAction = {
                            StatusBadge(
                                label = if (isThisPeerConnected) "Connected" else "Saved",
                                tone = if (isThisPeerConnected) StatusTone.SUCCESS else StatusTone.NEUTRAL,
                            )
                        },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (isThisPeerConnected) {
                                TouchBridgeSecondaryButton(
                                    text = "Disconnect",
                                    onClick = onDisconnect,
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                TouchBridgePrimaryButton(
                                    text = "Connect",
                                    onClick = {
                                        onConnectTrusted(
                                            peer,
                                            manualIp.trim().takeIf { it.isNotEmpty() },
                                            manualPort.trim().takeIf { it.isNotEmpty() },
                                        )
                                    },
                                    enabled = !isBusyPairingOrConnecting,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            TouchBridgeSecondaryButton(
                                text = "Remove",
                                onClick = { onForgetTrusted(peer.fingerprintSha256) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        // Nearby automatic discovery
        TouchBridgeSectionCard(
            title = "Nearby devices",
            subtitle = "Automatic local Wi-Fi discovery",
            headerAction = {
                StatusBadge(
                    label = when (state.scanStatus) {
                        DiscoveryScanStatus.Scanning -> "Scanning"
                        is DiscoveryScanStatus.TimedOutEmpty -> "None found"
                        is DiscoveryScanStatus.Error -> "Unavailable"
                        DiscoveryScanStatus.Idle -> "Ready"
                    },
                    tone = when (state.scanStatus) {
                        DiscoveryScanStatus.Scanning -> StatusTone.INFO
                        is DiscoveryScanStatus.Error -> StatusTone.ERROR
                        else -> StatusTone.NEUTRAL
                    },
                )
            },
        ) {
            state.discoveredReceivers.forEach { receiver ->
                TouchBridgeSectionCard(
                    title = receiver.displayName,
                    subtitle = "${receiver.availability.label}" +
                        if (receiver.fingerprintPrefix8.isNotBlank()) " • ID ${receiver.fingerprintPrefix8.take(4)}" else "",
                    headerAction = {
                        StatusBadge(
                            label = if (receiver.source == DiscoverySource.NSD) "Nearby" else "Manual",
                            tone = StatusTone.INFO,
                        )
                    },
                ) {
                    TouchBridgePrimaryButton(
                        text = "Connect",
                        onClick = {
                            manualIp = receiver.host
                            manualPort = receiver.port.toString()
                            onConnectDiscovered(receiver)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (state.discoveredReceivers.isEmpty()) {
                when (val scan = state.scanStatus) {
                    DiscoveryScanStatus.Scanning ->
                        LoadingStatePanel(message = "Looking for nearby devices...")
                    is DiscoveryScanStatus.TimedOutEmpty ->
                        EmptyStatePanel(
                            title = "No nearby devices found",
                            message = "Some Wi-Fi networks block discovery. Use Scan QR Code or Advanced connection below.",
                        )
                    is DiscoveryScanStatus.Error ->
                        EmptyStatePanel(title = "Discovery unavailable", message = scan.message)
                    DiscoveryScanStatus.Idle ->
                        Text(
                            text = "Tap Scan to search your Wi-Fi network.",
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.secondaryText,
                        )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TouchBridgePrimaryButton(
                    text = if (isScanning) "Stop" else "Scan",
                    onClick = if (isScanning) onStopScan else onStartScan,
                    modifier = Modifier.weight(1f),
                )
                TouchBridgeSecondaryButton(
                    text = "Refresh",
                    onClick = onRefreshNetwork,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Collapsible advanced connection tools (IP/port, pairing URI, network details)
        TouchBridgeSectionCard(
            title = "Advanced connection",
            subtitle = "Manual IP, port, or pasted pairing link",
            headerAction = {
                TouchBridgeSecondaryButton(
                    text = if (showAdvanced) "Hide" else "Show",
                    onClick = { showAdvanced = !showAdvanced },
                )
            },
        ) {
            if (showAdvanced) {
                KeyValueRow(
                    label = "This Device ID",
                    value = state.localShortFingerprint.ifBlank { "Initializing" },
                )
                KeyValueRow(
                    label = "Network",
                    value = state.networkSnapshot.transportLabel,
                    valueColor = if (state.networkSnapshot.isLocalNetworkAvailable) semantic.connected else semantic.error,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = manualIp,
                        onValueChange = { manualIp = it },
                        label = { Text("IP address") },
                        placeholder = { Text("192.168.1.50") },
                        singleLine = true,
                        modifier = Modifier.weight(2f),
                    )
                    OutlinedTextField(
                        value = manualPort,
                        onValueChange = { manualPort = it },
                        label = { Text("Port") },
                        placeholder = { Text("42000") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                TouchBridgeSecondaryButton(
                    text = "Connect Manually",
                    onClick = { onConnectManual(manualIp, manualPort) },
                    enabled = manualIp.isNotBlank() && manualPort.isNotBlank() && !isBusyPairingOrConnecting,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = pastedPayload,
                    onValueChange = { pastedPayload = it },
                    label = { Text("Paste pairing link") },
                    placeholder = { Text("touchbridge://pair?v=1&...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TouchBridgeSecondaryButton(
                    text = "Pair with Link",
                    onClick = {
                        onPairPayload(
                            pastedPayload,
                            manualIp.trim().takeIf { it.isNotEmpty() },
                            manualPort.trim().takeIf { it.isNotEmpty() },
                        )
                    },
                    enabled = pastedPayload.isNotBlank() && !isBusyPairingOrConnecting,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
