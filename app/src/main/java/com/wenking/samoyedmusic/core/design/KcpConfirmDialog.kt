package com.wenking.samoyedmusic.core.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Only restyles existing confirmations; does not decide if one should appear.
 * Direct favorite/unfavorite must never enter this dialog.
 */
@Composable
fun KcpConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    dismissEnabled: Boolean = true,
    dismissLabel: String = "取消",
    centerMessage: Boolean = true,
    onOutsideDismiss: () -> Unit = onDismiss,
    bodyContent: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Dialog(
        onDismissRequest = { if (dismissEnabled) onOutsideDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        SoftRaisedBox(
            shape = RoundedCornerShape(32.dp),
            level = SoftMaterialLevel.MyCardProminent,
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(0.91f)
                .padding(vertical = 8.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = KcpTheme.colors.textPrimary,
                    textAlign = TextAlign.Center,
                )
                if (message.isNotBlank()) {
                    val useCenter = if (bodyContent == null && message.length <= 42) {
                        centerMessage
                    } else {
                        centerMessage
                    }
                    Text(
                        text = message,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodyLarge,
                        color = KcpTheme.colors.textSecondary,
                        textAlign = if (useCenter) TextAlign.Center else TextAlign.Start,
                    )
                }
                if (bodyContent != null) {
                    bodyContent()
                }
                KcpConfirmActionRow(
                    confirmLabel = confirmLabel,
                    onConfirm = onConfirm,
                    onDismiss = onDismiss,
                    destructive = destructive,
                    confirmEnabled = confirmEnabled,
                    dismissEnabled = dismissEnabled,
                    dismissLabel = dismissLabel,
                )
            }
        }
    }
}

@Composable
fun KcpConfirmActionRow(
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    dismissEnabled: Boolean = true,
    dismissLabel: String = "取消",
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val cancelInteraction = remember { MutableInteractionSource() }
        val pillShape = RoundedCornerShape(999.dp)
        SoftRaisedBox(
            shape = pillShape,
            level = SoftMaterialLevel.ControlPill,
            interactionSource = cancelInteraction,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable(
                    interactionSource = cancelInteraction,
                    indication = null,
                    enabled = dismissEnabled,
                    role = Role.Button,
                    onClick = onDismiss,
                )
                .alpha(if (dismissEnabled) 1f else 0.45f),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = dismissLabel,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = KcpTheme.colors.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        val confirmInteraction = remember { MutableInteractionSource() }
        val isPressed by confirmInteraction.collectIsPressedAsState()
        val fill = when {
            destructive && !confirmEnabled ->
                Brush.linearGradient(listOf(Color(0xFFFFB4B8), Color(0xFFF87171)))
            destructive && isPressed ->
                Brush.linearGradient(listOf(Color(0xFFF43F5E), Color(0xFFE11D48)))
            destructive ->
                Brush.linearGradient(listOf(Color(0xFFFF757B), Color(0xFFEF4444)))
            !confirmEnabled ->
                Brush.linearGradient(listOf(Color(0xFFBAE6FD), Color(0xFF7DD3FC)))
            isPressed ->
                Brush.linearGradient(listOf(Color(0xFF38BDF8), Color(0xFF0284C7)))
            else ->
                Brush.linearGradient(listOf(Color(0xFF6CD2FF), Color(0xFF00A8FF)))
        }
        val glowColor = if (destructive) Color(0x40EF4444) else Color(0x4000A8FF)
        Box(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .shadow(
                    elevation = if (confirmEnabled && !isPressed) 6.dp else 0.dp,
                    shape = pillShape,
                    ambientColor = glowColor,
                    spotColor = glowColor,
                )
                .clip(pillShape)
                .background(fill)
                .border(
                    BorderStroke(1.dp, Color.White.copy(alpha = if (confirmEnabled) 0.65f else 0.35f)),
                    pillShape,
                )
                .clickable(
                    interactionSource = confirmInteraction,
                    indication = null,
                    enabled = confirmEnabled,
                    role = Role.Button,
                    onClick = onConfirm,
                )
                .alpha(if (confirmEnabled) 1f else 0.45f),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = confirmLabel,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun KcpNoticeDialog(
    title: String,
    message: String,
    confirmLabel: String = "知道了",
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        SoftRaisedBox(
            shape = RoundedCornerShape(32.dp),
            level = SoftMaterialLevel.MyCardProminent,
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(0.91f)
                .padding(vertical = 8.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = KcpTheme.colors.textPrimary,
                    textAlign = TextAlign.Center,
                )
                if (message.isNotBlank()) {
                    Text(
                        text = message,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp)
                            .verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodyLarge,
                        color = KcpTheme.colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
                val interactionSource = remember { MutableInteractionSource() }
                val isPressed by interactionSource.collectIsPressedAsState()
                val pillShape = RoundedCornerShape(999.dp)
                val fill = if (isPressed) {
                    Brush.linearGradient(listOf(Color(0xFF38BDF8), Color(0xFF0284C7)))
                } else {
                    Brush.linearGradient(listOf(Color(0xFF6CD2FF), Color(0xFF00A8FF)))
                }
                Box(
                    modifier = Modifier
                        .widthIn(min = 140.dp, max = 220.dp)
                        .heightIn(min = 46.dp)
                        .shadow(
                            elevation = if (!isPressed) 6.dp else 0.dp,
                            shape = pillShape,
                            ambientColor = Color(0x4000A8FF),
                            spotColor = Color(0x4000A8FF),
                        )
                        .clip(pillShape)
                        .background(fill)
                        .border(
                            BorderStroke(1.dp, Color.White.copy(alpha = 0.65f)),
                            pillShape,
                        )
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                            onClick = onDismiss,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = confirmLabel,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
