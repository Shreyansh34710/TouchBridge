package com.touchbridge.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.touchbridge.app.core.model.DiagnosticStatus
import com.touchbridge.app.ui.theme.LocalTouchBridgeColors

@Composable
fun DiagnosticSectionCard(
    title: String,
    status: DiagnosticStatus,
    statusLabel: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val semantic = LocalTouchBridgeColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, semantic.border),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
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
                StatusPill(status = status, label = statusLabel)
            }
            content()
        }
    }
}

@Composable
fun StatusPill(
    status: DiagnosticStatus,
    label: String,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalTouchBridgeColors.current
    val pillColor = when (status) {
        DiagnosticStatus.PASSED -> semantic.connected
        DiagnosticStatus.FAILED -> semantic.error
        DiagnosticStatus.IN_PROGRESS -> MaterialTheme.colorScheme.primary
        DiagnosticStatus.STOPPED -> semantic.secondaryText
        DiagnosticStatus.UNAVAILABLE -> semantic.error
        DiagnosticStatus.IDLE -> semantic.secondaryText
    }

    Box(
        modifier = modifier
            .background(
                color = pillColor.copy(alpha = 0.16f),
                shape = RoundedCornerShape(999.dp),
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = pillColor,
        )
    }
}

@Composable
fun DiagnosticKeyValue(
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
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = valueColor,
        )
    }
}
