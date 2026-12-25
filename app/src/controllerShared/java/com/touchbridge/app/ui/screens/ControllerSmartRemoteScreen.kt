package com.touchbridge.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.touchbridge.app.controller.ControllerUiState
import com.touchbridge.app.core.connectivity.FileTransferControlState
import com.touchbridge.app.core.model.StatusTone
import com.touchbridge.app.ui.components.ConnectionStatusBanner
import com.touchbridge.app.ui.components.KeyValueRow
import com.touchbridge.app.ui.components.StatusBadge
import com.touchbridge.app.ui.components.TouchBridgePrimaryButton
import com.touchbridge.app.ui.components.TouchBridgeSecondaryButton
import com.touchbridge.app.ui.components.TouchBridgeSectionCard

@Composable
fun ControllerSmartRemoteScreen(
    state: ControllerUiState,
    modifier: Modifier = Modifier,
    onNavBack: () -> Unit = {},
    onNavHome: () -> Unit = {},
    onNavRecents: () -> Unit = {},
    onScroll: (scrollDxNorm: Float, scrollDyNorm: Float) -> Unit = { _, _ -> },
    onVolumeDown: () -> Unit = {},
    onVolumeMute: () -> Unit = {},
    onVolumeUp: () -> Unit = {},
    onMediaPrevious: () -> Unit = {},
    onMediaPlayPause: () -> Unit = {},
    onMediaNext: () -> Unit = {},
    onSendText: (String) -> Unit = {},
    onPickAndSendFile: () -> Unit = {},
    onAcceptIncomingFile: (String) -> Unit = {},
    onDeclineIncomingFile: (String) -> Unit = {},
    onCancelFileTransfer: () -> Unit = {},
) {
    val isConnected = state.sessionState.isConnected
    val rc = state.remoteControlState
    val remoteReady = isConnected && rc.receiverSupportsRemoteControl && rc.authorized && rc.accessibilityReady && rc.screenInteractive
    val fileSupported = isConnected && state.activeSessionInfo?.remoteCapabilities?.supportsFileTransfer == true
    val xfer = state.activeFileTransfer
    var textDraft by remember { mutableStateOf("") }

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
                remoteReady -> "Remote Control active: Volume, Media, Text Input, Navigation & Scrolling enabled."
                isConnected -> rc.statusReason ?: "Authorize Remote Control on Receiver Home to unlock Smart Remote controls."
                else -> "Smart Remote controls stay disabled until connected and authorized."
            },
        )

        TouchBridgeSectionCard(
            title = "Volume Controls",
            subtitle = "Adjusts media audio stream on connected receiver.",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TouchBridgeSecondaryButton(
                    text = "Vol -",
                    onClick = onVolumeDown,
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
                TouchBridgeSecondaryButton(
                    text = "Mute",
                    onClick = onVolumeMute,
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
                TouchBridgePrimaryButton(
                    text = "Vol +",
                    onClick = onVolumeUp,
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        TouchBridgeSectionCard(
            title = "Media Playback",
            subtitle = "Standard Android media transport keys.",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TouchBridgeSecondaryButton(
                    text = "Previous",
                    onClick = onMediaPrevious,
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
                TouchBridgePrimaryButton(
                    text = "Play / Pause",
                    onClick = onMediaPlayPause,
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
                TouchBridgeSecondaryButton(
                    text = "Next",
                    onClick = onMediaNext,
                    enabled = remoteReady,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        TouchBridgeSectionCard(
            title = "Supported Text Input",
            subtitle = "Inserts text into focused non-password fields or copies to Receiver clipboard.",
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
            title = "Android-to-Android File Transfer",
            subtitle = "Encrypted mTLS transfer with explicit recipient approval & SHA-256 verification.",
            headerAction = {
                if (xfer != null) {
                    StatusBadge(
                        label = xfer.state.name,
                        tone = when (xfer.state) {
                            FileTransferControlState.COMPLETED -> StatusTone.SUCCESS
                            FileTransferControlState.FAILED -> StatusTone.ERROR
                            else -> StatusTone.INFO
                        },
                    )
                }
            },
        ) {
            TouchBridgePrimaryButton(
                text = "Send File to Receiver",
                onClick = onPickAndSendFile,
                enabled = fileSupported && (xfer == null || xfer.state !in setOf(FileTransferControlState.TRANSFERRING, FileTransferControlState.PENDING)),
                modifier = Modifier.fillMaxWidth(),
            )
            if (xfer != null) {
                KeyValueRow(label = "File", value = "${xfer.fileName} (${xfer.progressPercent}%)")
                xfer.statusReason?.let { KeyValueRow(label = "Status", value = it) }
                if (xfer.sha256Verified) {
                    KeyValueRow(label = "Integrity", value = "SHA-256 Verified (${xfer.sha256Hex.take(12)})")
                }
                if (xfer.awaitingConsent) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TouchBridgePrimaryButton(
                            text = "Accept File",
                            onClick = { onAcceptIncomingFile(xfer.transferId) },
                            modifier = Modifier.weight(1f),
                        )
                        TouchBridgeSecondaryButton(
                            text = "Decline",
                            onClick = { onDeclineIncomingFile(xfer.transferId) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else if (xfer.state in setOf(FileTransferControlState.PENDING, FileTransferControlState.TRANSFERRING)) {
                    TouchBridgeSecondaryButton(
                        text = "Cancel Transfer",
                        onClick = onCancelFileTransfer,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        TouchBridgeSectionCard(title = "Android Navigation") {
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

        TouchBridgeSectionCard(title = "Page Scrolling") {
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
        }
    }
}
