package com.touchbridge.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.touchbridge.app.core.model.StatusTone
import com.touchbridge.app.permissions.NotificationPermissionHelper
import com.touchbridge.app.receiver.ReceiverUiState
import com.touchbridge.app.ui.components.EmptyStatePanel
import com.touchbridge.app.ui.components.PermissionStatusRow
import com.touchbridge.app.ui.components.StatusBadge
import com.touchbridge.app.ui.components.TouchBridgeSecondaryButton
import com.touchbridge.app.ui.components.TouchBridgeSectionCard
import com.touchbridge.app.ui.theme.LocalTouchBridgeColors

@Composable
fun ReceiverPermissionsScreen(
    state: ReceiverUiState,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenAppInfoSettings: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRefreshStatus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalTouchBridgeColors.current
    val readiness = state.readiness

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TouchBridgeSectionCard(
            title = "Accessibility Service",
            headerAction = {
                StatusBadge(
                    label = if (readiness.isAccessibilityReady) "Enabled" else "Disabled",
                    tone = if (readiness.isAccessibilityReady) StatusTone.SUCCESS else StatusTone.NEUTRAL,
                )
            },
        ) {
            PermissionStatusRow(
                title = "TouchBridge Gesture & Cursor Service",
                description = "Required on the tablet to draw the non-touchable cursor overlay and execute authorised remote gestures. Cannot read screen text or passwords.",
                isGranted = readiness.isAccessibilityReady,
                statusText = when {
                    readiness.isAccessibilityReady -> "Connected"
                    readiness.accessibilityEnabledInSettings -> "Enabled (Pending bind)"
                    else -> "Not enabled"
                },
                actionLabel = "Accessibility Settings",
                onActionClick = onOpenAccessibilitySettings,
                secondaryActionLabel = "App Info",
                onSecondaryActionClick = onOpenAppInfoSettings,
            )
            Text(
                text = "If Android marks Accessibility as a restricted setting, open App Info -> ⋮ -> Allow restricted settings, then enable the service.",
                style = MaterialTheme.typography.bodySmall,
                color = semantic.secondaryText,
            )
        }

        TouchBridgeSectionCard(
            title = "Foreground Session Notifications",
            headerAction = {
                StatusBadge(
                    label = if (readiness.notificationPermissionGranted) "Granted" else "Not granted",
                    tone = if (readiness.notificationPermissionGranted) StatusTone.SUCCESS else StatusTone.NEUTRAL,
                )
            },
        ) {
            val requiresPrompt = NotificationPermissionHelper.requiresRuntimePermission()
            val canPromptDirectly = requiresPrompt && !readiness.notificationPermissionGranted && !state.notificationDeniedInSession

            PermissionStatusRow(
                title = "POST_NOTIFICATIONS",
                description = "Required on Android 13+ so active screen-sharing and receiver session indicators remain visible in the notification shade.",
                isGranted = readiness.notificationPermissionGranted,
                statusText = if (readiness.notificationPermissionGranted) "Allowed" else "Denied",
                actionLabel = when {
                    readiness.notificationPermissionGranted -> "Notification Allowed"
                    canPromptDirectly -> "Allow Notifications"
                    else -> "Open App Settings"
                },
                onActionClick = {
                    if (canPromptDirectly) {
                        onRequestNotificationPermission()
                    } else {
                        onOpenAppInfoSettings()
                    }
                },
                actionEnabled = !readiness.notificationPermissionGranted,
            )
        }

        TouchBridgeSectionCard(
            title = "Screen Capture Consent (MediaProjection)",
            headerAction = { StatusBadge(label = "Per-Session", tone = StatusTone.INFO) },
        ) {
            EmptyStatePanel(
                title = "No persistent screen-capture permission",
                message = "Android grants screen capture strictly per session via an explicit system dialog. TouchBridge never requests MediaProjection on app launch; it is requested only when starting live streaming in Milestone 4.",
            )
        }

        TouchBridgeSecondaryButton(
            text = "Refresh OS Permission Status",
            onClick = onRefreshStatus,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
