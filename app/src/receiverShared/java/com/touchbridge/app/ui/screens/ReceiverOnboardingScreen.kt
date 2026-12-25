package com.touchbridge.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.touchbridge.app.core.model.StatusTone
import com.touchbridge.app.ui.components.StatusBadge
import com.touchbridge.app.ui.components.TouchBridgePrimaryButton
import com.touchbridge.app.ui.components.TouchBridgeSectionCard
import com.touchbridge.app.ui.theme.LocalTouchBridgeColors

@Composable
fun ReceiverOnboardingScreen(
    initialDeviceName: String,
    onContinue: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalTouchBridgeColors.current
    var deviceName by rememberSaveable(initialDeviceName) { mutableStateOf(initialDeviceName) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 720.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "TouchBridge Receiver",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "Install TouchBridge Receiver on your Android tablet so an authorised TouchBridge Controller phone can navigate and view this screen during an active session.",
                style = MaterialTheme.typography.bodyMedium,
                color = semantic.secondaryText,
            )

            TouchBridgeSectionCard(
                title = "Required Capabilities & Consent",
                headerAction = { StatusBadge(label = "Tablet Role", tone = StatusTone.INFO) },
            ) {
                Text(
                    text = "• Accessibility Service: Enables displaying a non-touchable cursor overlay and dispatching remote touch gestures only after you enable it and authorise a session.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "• Screen Capture (MediaProjection): Requested interactively per streaming session only when screen sharing starts in Milestone 4. Never triggered silently.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "• Full User Control: You can revoke Accessibility or stop any active Receiver session immediately at any time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.secondaryText,
                )
            }

            TouchBridgeSectionCard(
                title = "Tablet Display Name",
                subtitle = "Used to identify this tablet when pairing in Milestone 2.",
            ) {
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    label = { Text("Receiver display name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            TouchBridgePrimaryButton(
                text = "Continue to Receiver",
                onClick = { onContinue(deviceName) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
