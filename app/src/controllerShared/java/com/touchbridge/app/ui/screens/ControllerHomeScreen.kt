package com.touchbridge.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.touchbridge.app.controller.ControllerUiState
import com.touchbridge.app.core.model.StatusTone
import com.touchbridge.app.core.security.TrustedPeerRecord
import com.touchbridge.app.core.session.SessionPhase
import com.touchbridge.app.ui.components.ConnectionStatusBanner
import com.touchbridge.app.ui.components.StatusBadge
import com.touchbridge.app.ui.components.TouchBridgePrimaryButton
import com.touchbridge.app.ui.components.TouchBridgeSecondaryButton
import com.touchbridge.app.ui.components.TouchBridgeSectionCard
import com.touchbridge.app.ui.theme.LocalTouchBridgeColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControllerHomeScreen(
    state: ControllerUiState,
    onOpenDevices: () -> Unit,
    onOpenTouchpad: () -> Unit,
    onOpenLiveScreen: () -> Unit,
    onOpenSmartRemote: () -> Unit,
    onOpenSettings: () -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
    onConnectTrustedPeer: (TrustedPeerRecord) -> Unit = {},
) {
    val semantic = LocalTouchBridgeColors.current
    val activeInfo = state.activeSessionInfo
    val canDisconnect = state.sessionState.phase in setOf(
        SessionPhase.CONNECTED,
        SessionPhase.CONNECTING,
        SessionPhase.RECONNECTING,
        SessionPhase.PAIRING,
        SessionPhase.AWAITING_APPROVAL,
    )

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
                    text = "Your devices.\nWithin reach.",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "What would you like to do?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = semantic.secondaryText,
                )
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = semantic.selectedSurface.copy(alpha = 0.72f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Control another device",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "View its screen and interact.",
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.secondaryText,
                            )
                        }
                    }
                    TouchBridgePrimaryButton(
                        text = "Connect a device →",
                        onClick = onOpenDevices,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, semantic.border),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = semantic.elevatedSurface,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = null,
                            tint = semantic.secondaryText,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Share this device",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Open TouchBridge Receiver on this device to share its screen.",
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.secondaryText,
                        )
                    }
                }
            }
        }

        ConnectionStatusBanner(
            sessionState = state.sessionState,
            subtitle = if (activeInfo != null) {
                "Connected to ${activeInfo.peerDisplayName} • Encrypted local Wi-Fi"
            } else {
                "${state.settings.deviceDisplayName} • ${state.networkSnapshot.transportLabel}"
            },
        )

        if (state.sessionState.isConnected) {
            TouchBridgeSectionCard(
                title = activeInfo?.peerDisplayName ?: "Connected Receiver",
                subtitle = if (state.remoteControlState.authorized) {
                    "Controlling enabled. Tap Live Screen or Touchpad to interact."
                } else {
                    "Ready to view or control. Authorize on the Receiver to unlock touch."
                },
                headerAction = {
                    StatusBadge(
                        label = if (state.remoteControlState.authorized) "Controlling" else "Connected",
                        tone = StatusTone.SUCCESS,
                    )
                },
            ) {
                TouchBridgePrimaryButton(
                    text = "Open Live Screen",
                    onClick = onOpenLiveScreen,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (canDisconnect) {
                    TouchBridgeSecondaryButton(
                        text = "Disconnect",
                        onClick = onDisconnect,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else if (state.trustedPeers.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Saved devices",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                state.trustedPeers.forEach { peer ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, semantic.border),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Column {
                                    Text(
                                        text = peer.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "Previously connected",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = semantic.secondaryText,
                                    )
                                }
                            }
                            TouchBridgePrimaryButton(
                                text = "Connect",
                                onClick = { onConnectTrustedPeer(peer) },
                            )
                        }
                    }
                }
            }
        }

        TouchBridgeSectionCard(
            title = "Control Modes",
            subtitle = if (state.sessionState.isConnected) {
                "Switch quickly between mirroring, touchpad, media & files."
            } else {
                "Preview layouts. Remote controls stay disabled until connected."
            },
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                TouchBridgeSecondaryButton(
                    text = "Touchpad",
                    onClick = onOpenTouchpad,
                )
                TouchBridgeSecondaryButton(
                    text = "Live Screen",
                    onClick = onOpenLiveScreen,
                )
                TouchBridgeSecondaryButton(
                    text = "Smart Remote",
                    onClick = onOpenSmartRemote,
                )
                TouchBridgeSecondaryButton(
                    text = "Settings",
                    onClick = onOpenSettings,
                )
            }
        }
    }
}
