package com.wenking.samoyedmusic.feature.library.components
import com.wenking.samoyedmusic.core.design.MeasuredSelection
import com.wenking.samoyedmusic.core.design.selectionLabelColor


import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme

data class LibraryToolbarAction(
    val label: String,
    val graphic: LibraryIconGraphic,
    val onClick: (() -> Unit)?,
    val showLabel: Boolean = true,
    val triggerAnchoredContent: (@Composable () -> Unit)? = null,
) {
    val anchorsPopupToTrigger: Boolean
        get() = triggerAnchoredContent != null
}

@Composable
fun <T> LibrarySegmentedControl(
    items: List<T>, selectedItem: T, label: (T) -> String, onItemSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpGlassSurface(level = GlassLevel.Level1, shape = RoundedCornerShape(KcpRadii.pill),
        modifier = modifier.height(LibraryDensity.segmentedControlHeight)) {
        MeasuredSelection(selectedItem, Modifier.fillMaxSize().padding(3.dp),
            indicatorHeight = null,
            indicatorBrush = Brush.horizontalGradient(listOf(Color.White.copy(alpha = .94f),
                KcpTheme.colors.accentSoft.copy(alpha = .88f)))) {
            Row(Modifier.fillMaxSize()) {
                items.forEach { item ->
                    val selected = item == selectedItem
                    Box(Modifier.weight(1f).fillMaxHeight().selectionTarget(item)
                        .clip(RoundedCornerShape(KcpRadii.pill))
                        .selectable(selected, role = Role.Tab) { onItemSelected(item) }
                        .semantics { stateDescription = if (selected) "已选择" else "未选择" },
                        contentAlignment = Alignment.Center) {
                        Text(label(item), style = MaterialTheme.typography.titleMedium,
                            color = selectionLabelColor(selected, KcpTheme.colors.textPrimary, KcpTheme.colors.textSecondary),
                            fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
fun <T> LibraryCategoryTabs(
    items: List<T>, selectedItem: T, label: (T) -> String, onItemSelected: (T) -> Unit,
    modifier: Modifier = Modifier, enabled: (T) -> Boolean = { true },
) {
    MeasuredSelection(selectedItem, modifier.height(LibraryDensity.categoryTabsHeight),
        indicatorColor = KcpTheme.colors.accent, indicatorHeight = 2.dp, bottomInset = (-10).dp) {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.Bottom) {
            items.forEach { item ->
                val selected = item == selectedItem
                Column(Modifier.weight(1f).fillMaxHeight()
                    .selectable(selected, enabled = enabled(item), role = Role.Tab) { onItemSelected(item) }
                    .semantics { stateDescription = if (selected) "已选择" else "未选择" },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    Text(label(item), modifier = Modifier.selectionTarget(item), style = MaterialTheme.typography.titleMedium,
                        color = selectionLabelColor(selected, KcpTheme.colors.accent, KcpTheme.colors.textSecondary),
                        fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Spacer(Modifier.width(38.dp).height(2.dp))
                }
            }
        }
    }
}

@Composable
fun LibraryListToolbar(
    songCount: Int,
    onPlayAll: () -> Unit,
    actions: List<LibraryToolbarAction>,
    modifier: Modifier = Modifier,
    playAllContentDescription: String = "播放全部歌曲",
    playAllEnabled: Boolean = true,
    playAllLabel: String = "播放全部",
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val compact = maxWidth < 760.dp
        val primary: @Composable () -> Unit = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.lg),
            ) {
                LibraryToolbarButton(
                    label = playAllLabel,
                    graphic = LibraryIconGraphic.Play,
                    contentDescription = playAllContentDescription,
                    onClick = onPlayAll.takeIf { playAllEnabled },
                    emphasized = true,
                )
                Text(
                    text = "${songCount}首歌曲",
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textSecondary,
                )
            }
        }
        val secondary: @Composable () -> Unit = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
            ) {
                actions.forEach { action ->
                    Box {
                        LibraryToolbarButton(
                            label = action.label,
                            graphic = action.graphic,
                            contentDescription = action.label,
                            onClick = action.onClick,
                            showLabel = action.showLabel,
                        )
                        action.triggerAnchoredContent?.invoke()
                    }
                }
            }
        }

        if (compact) {
            Column(verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs)) {
                primary()
                secondary()
            }
        } else {
            Row(
                modifier = Modifier
                    .widthIn(max = 960.dp)
                    .fillMaxWidth()
                    .height(LibraryDensity.toolbarHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                primary()
                secondary()
            }
        }
    }
}

@Composable
private fun LibraryToolbarButton(
    label: String,
    graphic: LibraryIconGraphic,
    contentDescription: String,
    onClick: (() -> Unit)?,
    emphasized: Boolean = false,
    showLabel: Boolean = true,
) {
    val interactionModifier = if (onClick != null) {
        Modifier
            .clip(RoundedCornerShape(KcpRadii.pill))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            }
    } else {
        Modifier
    }
    Row(
        modifier = Modifier
            .height(KcpDimensions.minimumTouchTarget)
            .then(interactionModifier)
            .background(
                if (emphasized) KcpTheme.colors.glassStrong.copy(alpha = .86f) else Color.Transparent,
                RoundedCornerShape(KcpRadii.pill),
            )
            .padding(horizontal = if (showLabel) KcpSpacing.sm else KcpSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        LibraryIcon(
            graphic = graphic,
            tint = if (emphasized) KcpTheme.colors.accent else KcpTheme.colors.textSecondary,
            modifier = Modifier.size(19.dp),
        )
        if (showLabel) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (emphasized) KcpTheme.colors.textPrimary else KcpTheme.colors.textSecondary,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
fun LibraryEmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    graphic: LibraryIconGraphic = LibraryIconGraphic.EmptyCollection,
) {
    Box(modifier = modifier.padding(top = LibraryDensity.largeSectionGap), contentAlignment = Alignment.TopCenter) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(KcpTheme.colors.glassSubtle.copy(alpha = .70f)),
                contentAlignment = Alignment.Center,
            ) {
                LibraryIcon(graphic, KcpTheme.colors.accent.copy(alpha = .72f), Modifier.size(30.dp))
            }
            Text(title, style = MaterialTheme.typography.titleMedium, color = KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
            Text(message, style = MaterialTheme.typography.bodyMedium, color = KcpTheme.colors.textSecondary)
        }
    }
}

@Composable
fun LibraryCircleAction(
    graphic: LibraryIconGraphic,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    glass: Boolean = true,
) {
    val button: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .size(KcpDimensions.minimumTouchTarget)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics {
                    role = Role.Button
                    this.contentDescription = contentDescription
                },
            contentAlignment = Alignment.Center,
        ) {
            LibraryIcon(graphic, KcpTheme.colors.textPrimary, Modifier.size(22.dp))
        }
    }
    if (glass) {
        KcpGlassSurface(level = GlassLevel.Level1, shape = CircleShape, modifier = modifier, content = button)
    } else {
        Box(modifier = modifier) { button() }
    }
}
