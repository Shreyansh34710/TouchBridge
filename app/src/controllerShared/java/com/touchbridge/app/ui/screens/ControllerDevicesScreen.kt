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
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ConnectionStatusBanner(
            sessionState = state.sessionState,
            subtitle = state.pairingVerificationCode?.let {
                "Verify code $it matches on Receiver before approving."
            } ?: "TLS 1.3/1.2 pinned connection • Controller ID: ${state.localShortFingerprint.ifBlank { "Initializing" }}",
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

        if (state.sessionState.isConnected || isBusyPairingOrConnecting) {
            TouchBridgeSectionCard(
                title = "Active Session Control",
                subtitle = state.activeSessionInfo?.let {
                    "${it.peerDisplayName} • ${it.host}:${it.port}"
                } ?: state.sessionState.displayLabel,
            ) {
                TouchBridgeSecondaryButton(
                    text = if (state.sessionState.isConnected) "Disconnect" else "Cancel",
                    onClick = onDisconnect,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        TouchBridgeSectionCard(
            title = "Nearby Receivers (NSD)",
            subtitle = "Automatic local Wi-Fi mDNS discovery",
            headerAction = {
                StatusBadge(
                    label = when (state.scanStatus) {
                        DiscoveryScanStatus.Scanning -> "Scanning"
                        is DiscoveryScanStatus.TimedOutEmpty -> "No mDNS"
                        is DiscoveryScanStatus.Error -> "Error"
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
            KeyValueRow(
                label = "Phone Network",
                value = state.networkSnapshot.transportLabel,
                valueColor = if (state.networkSnapshot.isLocalNetworkAvailable) semantic.connected else semantic.error,
            )
            when (val scan = state.scanStatus) {
                DiscoveryScanStatus.Scanning -> {
                    if (state.discoveredReceivers.isEmpty()) {
                        LoadingStatePanel(message = "Browsing _touchbridge._tcp on local Wi-Fi...")
                    }
                }
                is DiscoveryScanStatus.TimedOutEmpty -> {
                    EmptyStatePanel(
                        title = "No mDNS receivers found",
                        message = scan.message,
                    )
                }
                is DiscoveryScanStatus.Error -> {
                    EmptyStatePanel(
                        title = "Discovery error",
                        message = scan.message,
                    )
                }
                DiscoveryScanStatus.Idle -> {
                    if (state.discoveredReceivers.isEmpty()) {
                        EmptyStatePanel(
                            title = "Not scanning",
                            message = "Tap Scan for Receivers or use Manual IP + QR below if campus Wi-Fi blocks mDNS.",
                        )
                    }
                }
            }

            state.discoveredReceivers.forEach { receiver ->
                TouchBridgeSectionCard(
                    title = receiver.displayName,
                    subtitle = "${receiver.host}:${receiver.port} • ${receiver.availability.label}" +
                        if (receiver.fingerprintPrefix8.isNotBlank()) " • ID ${receiver.fingerprintPrefix8}" else "",
                    headerAction = {
                        StatusBadge(
                            label = if (receiver.source == DiscoverySource.NSD) "NSD" else "Manual",
                            tone = StatusTone.INFO,
                        )
                    },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TouchBridgePrimaryButton(
                            text = "Use Endpoint",
                            onClick = {
                                manualIp = receiver.host
                                manualPort = receiver.port.toString()
                                onConnectDiscovered(receiver)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TouchBridgePrimaryButton(
                    text = if (isScanning) "Stop Scan" else "Scan for Receivers",
                    onClick = if (isScanning) onStopScan else onStartScan,
                    modifier = Modifier.weight(1f),
                )
                TouchBridgeSecondaryButton(
                    text = "Refresh Network",
                    onClick = onRefreshNetwork,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        TouchBridgeSectionCard(
            title = "QR Pairing",
            subtitle = "Authenticate first-time receiver trust via camera QR scan or copied pairing payload",
            headerAction = { StatusBadge(label = "TLS Pinned", tone = StatusTone.INFO) },
        ) {
            TouchBridgePrimaryButton(
                text = "Scan Receiver QR Code",
                onClick = onLaunchQrScanner,
                enabled = !isBusyPairingOrConnecting,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = pastedPayload,
                onValueChange = { pastedPayload = it },
                label = { Text("Paste Pairing URI (Optional Fallback)") },
                placeholder = { Text("touchbridge://pair?v=1&...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            TouchBridgeSecondaryButton(
                text = "Pair with Payload",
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

        TouchBridgeSectionCard(
            title = "Manual Connection (LAN IP & Port)",
            subtitle = "Reconnect to a trusted peer or override endpoint when mDNS is blocked",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = manualIp,
                    onValueChange = { manualIp = it },
                    label = { Text("Receiver IP") },
                    placeholder = { Text("192.168.1.40") },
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
        }

        TouchBridgeSectionCard(
            title = "Trusted Devices",
            subtitle = "Paired receivers pinned via Android Keystore SHA-256 certificate fingerprints",
        ) {
            if (state.trustedPeers.isEmpty()) {
                EmptyStatePanel(
                    title = "No trusted receivers",
                    message = "Scan a Receiver QR code above to establish pinned mutual-TLS trust.",
                )
            } else {
                state.trustedPeers.forEach { peer ->
                    val isThisPeerConnected = state.activeSessionInfo?.peerFingerprintSha256 == peer.fingerprintSha256 &&
                        state.sessionState.isConnected
                    TouchBridgeSectionCard(
                        title = peer.displayName,
                        subtitle = "ID ${peer.shortFingerprint} • ${peer.lastKnownHost}:${peer.lastKnownPort}",
                        selected = isThisPeerConnected,
                        headerAction = {
                            StatusBadge(
                                label = if (isThisPeerConnected) "Connected" else "Trusted",
                                tone = if (isThisPeerConnected) StatusTone.SUCCESS else StatusTone.INFO,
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
                                text = "Forget Device",
                                onClick = { onForgetTrusted(peer.fingerprintSha256) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}
