package com.wenking.samoyedmusic.core.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
                Brush.linearGradient(listOf(Color(0xFFFEE2E2), Color(0xFFFECACA)))
            destructive && isPressed ->
                Brush.linearGradient(listOf(Color(0xFFF43F5E), Color(0xFFE11D48)))
            destructive ->
                Brush.linearGradient(listOf(Color(0xFFFF757B), Color(0xFFEF4444)))
            !confirmEnabled ->
                Brush.linearGradient(listOf(Color(0xFFE5EEF6), Color(0xFFD7E4F0)))
            isPressed ->
                Brush.linearGradient(listOf(Color(0xFF38BDF8), Color(0xFF0284C7)))
            else ->
                Brush.linearGradient(listOf(Color(0xFF6CD2FF), Color(0xFF00A8FF)))
        }
        val borderColor = when {
            confirmEnabled -> Color.White.copy(alpha = 0.65f)
            destructive -> Color(0xFFFCA5A5)
            else -> Color(0xFFCBD5E1)
        }
        val confirmTextColor = when {
            !confirmEnabled && destructive -> Color(0xFF9F1239)
            !confirmEnabled -> Color(0xFF64748B)
            else -> Color.White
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
                    BorderStroke(1.dp, borderColor),
                    pillShape,
                )
                .clickable(
                    interactionSource = confirmInteraction,
                    indication = null,
                    enabled = confirmEnabled,
                    role = Role.Button,
                    onClick = onConfirm,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = confirmLabel,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = confirmTextColor,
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

@Composable
fun KcpResponsiveChooserDialog(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    optionsContent: @Composable ColumnScope.() -> Unit,
    statusAndActions: @Composable ColumnScope.() -> Unit = {},
    footerActions: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val screenHeight = LocalConfiguration.current.screenHeightDp.dp
            val availableHeight = if (constraints.hasBoundedHeight) minOf(maxHeight, screenHeight) else screenHeight
            val isCompactHeight = availableHeight < 460.dp
            val reservedChromeHeight = if (!subtitle.isNullOrBlank()) {
                if (isCompactHeight) 168.dp else 196.dp
            } else {
                if (isCompactHeight) 144.dp else 168.dp
            }
            val optionsMaxHeight = (availableHeight - reservedChromeHeight).coerceIn(104.dp, 420.dp)

            SoftRaisedBox(
                shape = RoundedCornerShape(28.dp),
                level = SoftMaterialLevel.MyCardProminent,
                modifier = Modifier
                    .widthIn(max = 500.dp)
                    .fillMaxWidth(0.92f)
                    .padding(vertical = 12.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = if (isCompactHeight) 8.dp else 12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = 24.dp,
                                end = 24.dp,
                                top = if (isCompactHeight) 14.dp else 18.dp,
                                bottom = if (!subtitle.isNullOrBlank()) 4.dp else if (isCompactHeight) 10.dp else 14.dp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp,
                            ),
                            color = Color(0xFF0F1729),
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                        )
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(Color(0xFFF1F5F9))
                                .clickable(role = Role.Button, onClick = onDismiss)
                                .semantics { contentDescription = "关闭$title" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "✕",
                                fontSize = 13.sp,
                                color = Color(0xFF64748B),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }

                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            modifier = Modifier.padding(
                                start = 24.dp,
                                end = 24.dp,
                                bottom = if (isCompactHeight) 8.dp else 12.dp,
                            ),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                            color = Color(0xFF64748B),
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = optionsMaxHeight)
                            .clipToBounds()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = optionsContent,
                    )

                    statusAndActions()

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = 24.dp,
                                end = 24.dp,
                                top = if (isCompactHeight) 10.dp else 14.dp,
                                bottom = if (isCompactHeight) 4.dp else 8.dp,
                            ),
                    ) {
                        footerActions()
                    }
                }
            }
        }
    }
}

@Composable
fun KcpDownloadOptionCard(
    title: String,
    selected: Boolean,
    enabled: Boolean,
    clickable: Boolean = enabled,
    supportingText: String? = null,
    accessibilityStateDescription: String? = null,
    useSelectableSemantics: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardShape = RoundedCornerShape(18.dp)
    val cardBg = when {
        selected && enabled -> Color(0xF2F0F9FF)
        selected -> Color(0x99EEF4FA)
        enabled -> Color(0xE5F7FBFF)
        else -> Color(0x7AF1F5F9)
    }
    val cardBorder = when {
        selected && enabled -> BorderStroke(1.5.dp, Color(0xFF00A8FF))
        selected -> BorderStroke(1.2.dp, Color(0xFF94A3B8))
        enabled -> BorderStroke(1.dp, Color(0xFFE0EBF5))
        else -> BorderStroke(1.dp, Color(0x99CBD5E1))
    }
    val titleColor = when {
        selected && enabled -> Color(0xFF0F1729)
        enabled -> Color(0xFF1E283B)
        else -> Color(0xFF94A3B8)
    }

    val interactionModifier = if (useSelectableSemantics) {
        Modifier.selectable(
            selected = selected,
            enabled = clickable,
            role = Role.RadioButton,
            onClick = onClick,
        )
    } else {
        Modifier
            .clickable(
                enabled = clickable,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .semantics { this.selected = selected }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(cardBg)
            .border(cardBorder, cardShape)
            .then(interactionModifier)
            .then(
                if (!accessibilityStateDescription.isNullOrBlank()) {
                    Modifier.semantics { this.stateDescription = accessibilityStateDescription }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 16.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                ),
                color = titleColor,
            )
            if (!supportingText.isNullOrBlank()) {
                Text(
                    text = supportingText,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = Color(0xFF64748B),
                )
            }
        }

        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(
                    when {
                        selected && enabled -> Color(0xFF00A8FF)
                        selected -> Color(0xFF94A3B8)
                        enabled -> Color(0xE5FFFFFF)
                        else -> Color(0x80E2E8F0)
                    },
                )
                .then(
                    if (!selected) {
                        Modifier.border(
                            BorderStroke(1.5.dp, if (enabled) Color(0xFFB8CCE5) else Color(0xFFCBD5E1)),
                            CircleShape,
                        )
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Text(
                    text = "✓",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}
