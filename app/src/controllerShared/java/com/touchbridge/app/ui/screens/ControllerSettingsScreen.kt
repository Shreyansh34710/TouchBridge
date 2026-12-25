package com.touchbridge.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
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
import com.touchbridge.app.BuildConfig
import com.touchbridge.app.controller.ControllerUiState
import com.touchbridge.app.core.model.StreamQualityPreset
import com.touchbridge.app.core.model.ThemeMode
import com.touchbridge.app.core.model.UserSettings
import com.touchbridge.app.ui.components.KeyValueRow
import com.touchbridge.app.ui.components.SettingsActionRow
import com.touchbridge.app.ui.components.SettingsSliderRow
import com.touchbridge.app.ui.components.SettingsSwitchRow
import com.touchbridge.app.ui.components.TouchBridgePrimaryButton
import com.touchbridge.app.ui.components.TouchBridgeSectionCard
import com.touchbridge.app.ui.theme.LocalTouchBridgeColors
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControllerSettingsScreen(
    state: ControllerUiState,
    onSelectTheme: (ThemeMode) -> Unit,
    onSaveDeviceName: (String) -> Unit,
    onSensitivityChange: (Float) -> Unit,
    onHapticChange: (Boolean) -> Unit,
    onStreamQualityChange: (StreamQualityPreset) -> Unit,
    onReplayOnboarding: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalTouchBridgeColors.current
    var editableName by rememberSaveable(state.settings.deviceDisplayName) {
        mutableStateOf(state.settings.deviceDisplayName)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TouchBridgeSectionCard(title = "Appearance") {
            Text(
                text = "Theme",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = state.settings.themeMode == mode,
                        onClick = { onSelectTheme(mode) },
                        label = { Text(mode.label) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
        }

        TouchBridgeSectionCard(title = "Device Identity") {
            OutlinedTextField(
                value = editableName,
                onValueChange = { editableName = it },
                label = { Text("Controller display name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            TouchBridgePrimaryButton(
                text = "Save Display Name",
                onClick = { onSaveDeviceName(editableName) },
                modifier = Modifier.fillMaxWidth(),
            )
            state.noticeMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.connected,
                )
            }
        }

        TouchBridgeSectionCard(
            title = "Control & Stream Preferences",
            subtitle = "Saved now; activated in later milestones.",
        ) {
            SettingsSliderRow(
                title = "Touchpad Sensitivity",
                valueLabel = String.format(Locale.US, "%.1fx", state.settings.touchpadSensitivity),
                value = state.settings.touchpadSensitivity,
                valueRange = UserSettings.MIN_TOUCHPAD_SENSITIVITY..UserSettings.MAX_TOUCHPAD_SENSITIVITY,
                onValueChange = onSensitivityChange,
                badgeLabel = "M3",
            )
            SettingsSwitchRow(
                title = "Haptic Feedback",
                description = "Vibrate lightly on remote actions (active in Milestone 3).",
                checked = state.settings.hapticFeedbackEnabled,
                onCheckedChange = onHapticChange,
                badgeLabel = "M3",
            )
            Text(
                text = "Preferred Future Stream Quality (Active in M4)",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StreamQualityPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = state.settings.preferredStreamQuality == preset,
                        onClick = { onStreamQualityChange(preset) },
                        label = { Text(preset.label) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
        }

        TouchBridgeSectionCard(title = "Application Info") {
            KeyValueRow(label = "Role", value = BuildConfig.APP_ROLE)
            KeyValueRow(label = "Package", value = BuildConfig.APPLICATION_ID)
            KeyValueRow(label = "Version", value = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            SettingsActionRow(
                title = "Onboarding Guide",
                subtitle = "Revisit the Controller introduction screen.",
                buttonText = "Open Guide",
                onClick = onReplayOnboarding,
            )
        }
    }
}
