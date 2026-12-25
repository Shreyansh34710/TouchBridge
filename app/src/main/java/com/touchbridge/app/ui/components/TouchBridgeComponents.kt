package com.touchbridge.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.touchbridge.app.core.model.StatusTone
import com.touchbridge.app.core.session.SessionState
import com.touchbridge.app.ui.theme.LocalTouchBridgeColors

data class NavDestinationItem(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val contentDescription: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TouchBridgeTopBar(
    title: String,
    subtitle: String? = null,
    canNavigateBack: Boolean = false,
    onNavigateBack: () -> Unit = {},
    trailingContent: @Composable (() -> Unit)? = null,
) {
    val semantic = LocalTouchBridgeColors.current
    Column {
        TopAppBar(
            title = {
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.secondaryText,
                        )
                    }
                }
            },
            navigationIcon = {
                if (canNavigateBack) {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Navigate back",
                        )
                    }
                }
            },
            actions = {
                if (trailingContent != null) {
                    Box(modifier = Modifier.padding(end = 12.dp)) {
                        trailingContent()
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
            ),
        )
        HorizontalDivider(color = semantic.border, thickness = 1.dp)
    }
}

@Composable
fun TouchBridgeAdaptiveScaffold(
    destinations: List<NavDestinationItem>,
    currentRoute: String?,
    onSelectDestination: (String) -> Unit,
    showNavigation: Boolean,
    topBar: @Composable () -> Unit,
    content: @Composable (PaddingValues, Boolean) -> Unit,
) {
    val semantic = LocalTouchBridgeColors.current
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideLayout = maxWidth >= 600.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = topBar,
            bottomBar = {
                if (showNavigation && !isWideLayout) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp,
                    ) {
                        destinations.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { onSelectDestination(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = item.icon,
                                        contentDescription = item.contentDescription,
                                    )
                                },
                                label = { Text(item.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = semantic.selectedSurface,
                                    unselectedIconColor = semantic.secondaryText,
                                    unselectedTextColor = semantic.secondaryText,
                                ),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            if (showNavigation && isWideLayout) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ) {
                        Spacer(modifier = Modifier.padding(top = 12.dp))
                        destinations.forEach { item ->
                            val selected = currentRoute == item.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { onSelectDestination(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = item.icon,
                                        contentDescription = item.contentDescription,
                                    )
                                },
                                label = { Text(item.label) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = semantic.selectedSurface,
                                    unselectedIconColor = semantic.secondaryText,
                                    unselectedTextColor = semantic.secondaryText,
                                ),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize(),
                    ) {
                        content(PaddingValues(0.dp), true)
                    }
                }
            } else {
                content(innerPadding, isWideLayout)
            }
        }
    }
}

@Composable
fun TouchBridgeSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    selected: Boolean = false,
    headerAction: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val semantic = LocalTouchBridgeColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) semantic.selectedSurface else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else semantic.border,
        ),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.secondaryText,
                        )
                    }
                }
                if (headerAction != null) {
                    headerAction()
                }
            }
            content()
        }
    }
}

@Composable
fun StatusBadge(
    label: String,
    tone: StatusTone,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalTouchBridgeColors.current
    val tint = when (tone) {
        StatusTone.SUCCESS -> semantic.connected
        StatusTone.ERROR -> semantic.error
        StatusTone.INFO -> MaterialTheme.colorScheme.primary
        StatusTone.WARNING -> MaterialTheme.colorScheme.primary
        StatusTone.NEUTRAL -> semantic.secondaryText
    }
    Box(
        modifier = modifier
            .background(
                color = tint.copy(alpha = 0.16f),
                shape = RoundedCornerShape(999.dp),
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = tint,
        )
    }
}

@Composable
fun ConnectionStatusBanner(
    sessionState: SessionState,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    val tone = when (sessionState) {
        is SessionState.Connected -> StatusTone.SUCCESS
        is SessionState.Error,
        is SessionState.Rejected, -> StatusTone.ERROR
        SessionState.Discovering,
        SessionState.Pairing,
        is SessionState.AwaitingApproval,
        is SessionState.Connecting,
        is SessionState.Reconnecting,
        is SessionState.Disconnecting, -> StatusTone.INFO
        SessionState.Idle,
        is SessionState.Disconnected, -> StatusTone.NEUTRAL
    }
    val badgeText = if (sessionState.isConnected) "Connected" else sessionState.phase.label

    TouchBridgeSectionCard(
        title = sessionState.displayLabel,
        subtitle = subtitle,
        modifier = modifier,
        headerAction = { StatusBadge(label = badgeText, tone = tone) },
    ) {}
}

@Composable
fun TouchBridgeDeviceCard(
    deviceName: String,
    detail: String,
    statusLabel: String,
    statusTone: StatusTone,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    actionEnabled: Boolean = false,
    onActionClick: () -> Unit = {},
) {
    TouchBridgeSectionCard(
        title = deviceName,
        subtitle = detail,
        modifier = modifier,
        headerAction = { StatusBadge(label = statusLabel, tone = statusTone) },
    ) {
        if (actionLabel != null) {
            TouchBridgeSecondaryButton(
                text = actionLabel,
                onClick = onActionClick,
                enabled = actionEnabled,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
fun PermissionStatusRow(
    title: String,
    description: String,
    isGranted: Boolean,
    statusText: String,
    actionLabel: String,
    onActionClick: () -> Unit,
    modifier: Modifier = Modifier,
    actionEnabled: Boolean = true,
    secondaryActionLabel: String? = null,
    onSecondaryActionClick: (() -> Unit)? = null,
) {
    val semantic = LocalTouchBridgeColors.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            StatusBadge(
                label = statusText,
                tone = if (isGranted) StatusTone.SUCCESS else StatusTone.NEUTRAL,
            )
        }
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = semantic.secondaryText,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TouchBridgePrimaryButton(
                text = actionLabel,
                onClick = onActionClick,
                enabled = actionEnabled,
                modifier = Modifier.weight(1f),
            )
            if (secondaryActionLabel != null && onSecondaryActionClick != null) {
                TouchBridgeSecondaryButton(
                    text = secondaryActionLabel,
                    onClick = onSecondaryActionClick,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
fun SettingsSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    badgeLabel: String? = null,
) {
    val semantic = LocalTouchBridgeColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (badgeLabel != null) {
                    StatusBadge(label = badgeLabel, tone = StatusTone.NEUTRAL)
                }
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = semantic.secondaryText,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.semantics { contentDescription = title },
        )
    }
}

@Composable
fun SettingsSliderRow(
    title: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    badgeLabel: String? = null,
) {
    val semantic = LocalTouchBridgeColors.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (badgeLabel != null) {
                    StatusBadge(label = badgeLabel, tone = StatusTone.NEUTRAL)
                }
            }
            Text(
                text = valueLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = "Stored in DataStore; applies once remote pointer control is enabled in Milestone 3.",
            style = MaterialTheme.typography.bodySmall,
            color = semantic.secondaryText,
        )
    }
}

@Composable
fun SettingsActionRow(
    title: String,
    subtitle: String,
    buttonText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalTouchBridgeColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = semantic.secondaryText,
            )
        }
        TouchBridgeSecondaryButton(text = buttonText, onClick = onClick)
    }
}

@Composable
fun EmptyStatePanel(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    badgeLabel: String? = null,
) {
    val semantic = LocalTouchBridgeColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = semantic.elevatedSurface,
        border = BorderStroke(1.dp, semantic.border),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (badgeLabel != null) {
                    StatusBadge(label = badgeLabel, tone = StatusTone.NEUTRAL)
                }
            }
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = semantic.secondaryText,
            )
        }
    }
}

@Composable
fun ErrorStatePanel(
    title: String,
    errorMessage: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    val semantic = LocalTouchBridgeColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = semantic.error.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, semantic.error),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = semantic.error,
            )
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (actionLabel != null && onRetry != null) {
                TouchBridgeSecondaryButton(
                    text = actionLabel,
                    onClick = onRetry,
                    isDanger = true,
                )
            }
        }
    }
}

@Composable
fun LoadingStatePanel(
    message: String,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalTouchBridgeColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = semantic.elevatedSurface,
        border = BorderStroke(1.dp, semantic.border),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
fun DisabledFeatureBanner(
    title: String,
    reason: String,
    modifier: Modifier = Modifier,
) {
    EmptyStatePanel(
        title = title,
        message = reason,
        modifier = modifier,
        badgeLabel = "Unavailable in M1",
    )
}

@Composable
fun TouchBridgeConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissText: String = "Cancel",
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(confirmText)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(dismissText)
            }
        },
    )
}

@Composable
fun TouchBridgePrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun TouchBridgeSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isDanger: Boolean = false,
) {
    val semantic = LocalTouchBridgeColors.current
    val tint = if (isDanger) semantic.error else MaterialTheme.colorScheme.primary
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (enabled) tint else semantic.border),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = tint),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun KeyValueRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val semantic = LocalTouchBridgeColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = semantic.secondaryText,
            modifier = Modifier.padding(end = 12.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = valueColor,
        )
    }
}
