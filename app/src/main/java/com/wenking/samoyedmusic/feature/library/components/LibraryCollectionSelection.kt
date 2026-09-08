package com.wenking.samoyedmusic.feature.library.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme

@Composable
fun LibraryCollectionBackHandler(
    searchActive: Boolean,
    selectionActive: Boolean,
    onCancelSearch: () -> Unit,
    onExitSelection: () -> Unit,
) {
    BackHandler(enabled = searchActive || selectionActive) {
        when (resolveCollectionBackAction(searchActive, selectionActive)) {
            CollectionBackAction.CancelSearch -> onCancelSearch()
            CollectionBackAction.ExitSelection -> onExitSelection()
            CollectionBackAction.NavigateBack -> Unit
        }
    }
}

@Composable
fun LibrarySelectionHeader(
    selectedCount: Int,
    allSelected: Boolean,
    onToggleAll: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(LibraryDensity.toolbarHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        SelectionHeaderButton(
            label = if (allSelected) "取消全选" else "全选",
            onClick = onToggleAll,
        )
        Text(
            text = "已选 $selectedCount 项",
            style = MaterialTheme.typography.titleMedium,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        SelectionHeaderButton(label = "完成", onClick = onDone)
    }
}

@Composable
private fun SelectionHeaderButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(KcpDimensions.minimumTouchTarget)
            .clip(RoundedCornerShape(KcpRadii.pill))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .padding(horizontal = KcpSpacing.md),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.accent)
    }
}

@Composable
fun LibrarySelectionActionBar(
    policy: CollectionSelectionActionPolicy,
    selectedCount: Int,
    onAction: (CollectionSelectionActionId) -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpGlassSurface(
        level = GlassLevel.Level2,
        shape = RoundedCornerShape(KcpRadii.lg),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = KcpSpacing.xs, vertical = KcpSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            policy.actions.forEach { action ->
                val enabled = action.isEnabled(selectedCount)
                val interaction = if (enabled) {
                    Modifier.clickable(role = Role.Button) { onAction(action.id) }
                } else {
                    Modifier
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = KcpDimensions.minimumTouchTarget)
                        .clip(RoundedCornerShape(KcpRadii.md))
                        .then(interaction)
                        .alpha(if (enabled) 1f else .42f)
                        .semantics {
                            role = Role.Button
                            contentDescription = action.label
                            if (!enabled) disabled()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = action.label,
                        modifier = Modifier.padding(horizontal = KcpSpacing.xs),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (action.destructive) Color(0xFFD94B55) else KcpTheme.colors.accent,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun LibrarySelectionMark(
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val selectedColor = KcpTheme.colors.accent
    val unselectedColor = KcpTheme.colors.textSecondary.copy(alpha = .45f)
    Canvas(modifier) {
        val color = if (selected) selectedColor else unselectedColor
        if (selected) drawCircle(color)
        else drawCircle(color, style = Stroke(width = 1.5.dp.toPx()))

        if (selected) {
            drawLine(
                color = Color.White,
                start = Offset(size.width * .27f, size.height * .52f),
                end = Offset(size.width * .44f, size.height * .68f),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                color = Color.White,
                start = Offset(size.width * .44f, size.height * .68f),
                end = Offset(size.width * .75f, size.height * .34f),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}
