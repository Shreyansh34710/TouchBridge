package com.touchbridge.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.touchbridge.app.core.model.StatusTone
import com.touchbridge.app.ui.components.StatusBadge
import com.touchbridge.app.ui.components.TouchBridgePrimaryButton
import com.touchbridge.app.ui.components.TouchBridgeSectionCard
import com.touchbridge.app.ui.theme.LocalTouchBridgeColors

@Composable
fun ControllerOnboardingScreen(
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
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = "TouchBridge Controller",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = "Use this phone as the remote controller for an authorised Android tablet running TouchBridge Receiver on the same local Wi-Fi network.",
            style = MaterialTheme.typography.bodyMedium,
            color = semantic.secondaryText,
        )

        TouchBridgeSectionCard(
            title = "How Controller Works",
            headerAction = { StatusBadge(label = "Phone Role", tone = StatusTone.INFO) },
        ) {
            Text(
                text = "1. TouchBridge Controller sends user-initiated pointer, gesture, and remote actions only after pairing and authenticating with a Receiver.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "2. Controller does not require Accessibility Service or Screen Capture permissions on your phone.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "3. Secure local discovery, QR pairing, and control transport arrive in Milestone 2.",
                style = MaterialTheme.typography.bodySmall,
                color = semantic.secondaryText,
            )
        }

        TouchBridgeSectionCard(
            title = "Device Identity",
            subtitle = "Shown to your Receiver tablet when pairing in Milestone 2.",
        ) {
            OutlinedTextField(
                value = deviceName,
                onValueChange = { deviceName = it },
                label = { Text("Phone display name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        TouchBridgePrimaryButton(
            text = "Continue to Controller",
            onClick = { onContinue(deviceName) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
