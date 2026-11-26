package com.wenking.samoyedmusic.feature.library.components
import com.wenking.samoyedmusic.core.design.MeasuredSelection
import com.wenking.samoyedmusic.core.design.selectionLabelColor


import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
import com.wenking.samoyedmusic.core.design.softRaisedRelief
import com.wenking.samoyedmusic.core.design.softRecessedChannel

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
    raisedMaterial: Boolean = false,
) {
    val contentBlock: @Composable () -> Unit = {
        val pillShape = RoundedCornerShape(KcpRadii.pill)
        MeasuredSelection(
            selected = selectedItem,
            modifier = Modifier.fillMaxSize().padding(3.dp),
            indicatorColor = Color.Transparent,
            indicatorHeight = null,
            indicatorBrush = if (raisedMaterial) null else Brush.horizontalGradient(
                listOf(Color.White.copy(alpha = .94f), KcpTheme.colors.accentSoft.copy(alpha = .88f)),
            ),
            indicatorModifier = if (raisedMaterial) {
                Modifier.softRaisedRelief(
                    shape = pillShape,
                    level = SoftMaterialLevel.ControlPill,
                    compactShadow = true,
                )
            } else {
                Modifier
            },
            clipIndicatorToBounds = !raisedMaterial,
        ) {
            Row(Modifier.fillMaxSize()) {
                items.forEach { item ->
                    val selected = item == selectedItem
                    Box(Modifier.weight(1f).fillMaxHeight().selectionTarget(item)
                        .clip(pillShape)
                        .selectable(selected, role = Role.Tab) { onItemSelected(item) }
                        .semantics { stateDescription = if (selected) "已选择" else "未选择" },
                        contentAlignment = Alignment.Center) {
                        Text(label(item), style = MaterialTheme.typography.titleMedium,
                            color = selectionLabelColor(
                                selected,
                                if (raisedMaterial) Color(0xFF00A8FF) else KcpTheme.colors.textPrimary,
                                KcpTheme.colors.textSecondary,
                            ),
                            fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
    if (raisedMaterial) {
        Box(
            modifier = modifier
                .height(LibraryDensity.segmentedControlHeight)
                .softRecessedChannel(shape = RoundedCornerShape(KcpRadii.pill)),
        ) {
            contentBlock()
        }
    } else {
        KcpGlassSurface(
            level = GlassLevel.Level1,
            shape = RoundedCornerShape(KcpRadii.pill),
            modifier = modifier.height(LibraryDensity.segmentedControlHeight),
        ) {
            contentBlock()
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
    raisedMaterial: Boolean = false,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val compact = maxWidth < 760.dp
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        val compactPhoneToolbar = isPhone && (maxWidth < 360.dp || LocalDensity.current.fontScale >= 1.4f)
        val primary: @Composable () -> Unit = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(
                    if (isPhone) (if (compactPhoneToolbar) 8.dp else 10.dp) else KcpSpacing.lg,
                ),
            ) {
                LibraryToolbarButton(
                    label = playAllLabel,
                    graphic = LibraryIconGraphic.Play,
                    contentDescription = playAllContentDescription,
                    onClick = onPlayAll.takeIf { playAllEnabled },
                    emphasized = true,
                    raisedMaterial = raisedMaterial,
                )
                Text(
                    text = "${songCount}首歌曲",
                    style = when {
                        isPhone && raisedMaterial -> MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        isPhone -> MaterialTheme.typography.bodyMedium
                        else -> MaterialTheme.typography.bodyLarge
                    },
                    color = if (isPhone && raisedMaterial) Color(0xFF64748B) else KcpTheme.colors.textSecondary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val secondary: @Composable () -> Unit = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(
                    if (isPhone) (if (compactPhoneToolbar) 4.dp else 6.dp) else KcpSpacing.xs,
                ),
            ) {
                actions.forEach { action ->
                    Box {
                        LibraryToolbarButton(
                            label = action.label,
                            graphic = action.graphic,
                            contentDescription = action.label,
                            onClick = action.onClick,
                            showLabel = action.showLabel,
                            raisedMaterial = raisedMaterial,
                        )
                        action.triggerAnchoredContent?.invoke()
                    }
                }
            }
        }

        if (isPhone) {
            Layout(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                content = {
                    primary()
                    secondary()
                },
            ) { measurables, constraints ->
                val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
                val primaryPlaceable = measurables[0].measure(looseConstraints)
                val secondaryPlaceable = measurables[1].measure(looseConstraints)
                val gapPx = (if (compactPhoneToolbar) 4.dp else 6.dp).roundToPx()
                val rowGapPx = 4.dp.roundToPx()
                val layoutWidth = if (constraints.hasBoundedWidth) {
                    constraints.maxWidth
                } else {
                    (primaryPlaceable.width + gapPx + secondaryPlaceable.width).coerceAtLeast(constraints.minWidth)
                }
                val singleRow = primaryPlaceable.width + gapPx + secondaryPlaceable.width <= layoutWidth
                val layoutHeight = if (singleRow) {
                    maxOf(primaryPlaceable.height, secondaryPlaceable.height)
                } else {
                    primaryPlaceable.height + rowGapPx + secondaryPlaceable.height
                }
                layout(layoutWidth, layoutHeight) {
                    if (singleRow) {
                        primaryPlaceable.placeRelative(
                            x = 0,
                            y = (layoutHeight - primaryPlaceable.height) / 2,
                        )
                        secondaryPlaceable.placeRelative(
                            x = layoutWidth - secondaryPlaceable.width,
                            y = (layoutHeight - secondaryPlaceable.height) / 2,
                        )
                    } else {
                        primaryPlaceable.placeRelative(x = 0, y = 0)
                        secondaryPlaceable.placeRelative(
                            x = (layoutWidth - secondaryPlaceable.width).coerceAtLeast(0),
                            y = primaryPlaceable.height + rowGapPx,
                        )
                    }
                }
            }
        } else if (compact) {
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
    raisedMaterial: Boolean = false,
) {
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    val compactPhone = isPhone &&
        (LocalConfiguration.current.screenWidthDp < 360 || LocalDensity.current.fontScale >= 1.4f)
    val pillShape = RoundedCornerShape(KcpRadii.pill)
    val interactionSource = remember { MutableInteractionSource() }
    if (isPhone && raisedMaterial && !emphasized && !showLabel) {
        val iconActionModifier = if (onClick != null) {
            Modifier
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics {
                    role = Role.Button
                    this.contentDescription = contentDescription
                }
        } else {
            Modifier
        }
        SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.ControlCircle,
            interactionSource = if (onClick != null) interactionSource else null,
            translucentOverlay = true,
            modifier = Modifier
                .heightIn(min = 34.dp)
                .widthIn(min = 34.dp)
                .size(34.dp)
                .then(iconActionModifier),
            contentAlignment = Alignment.Center,
        ) {
            LibraryIcon(
                graphic = graphic,
                tint = Color(0xFF64748B),
                modifier = Modifier.size(17.dp),
            )
        }
        return
    }
    val usePhoneRaisedPlayAll = isPhone && raisedMaterial && emphasized
    val interactionModifier = if (onClick != null) {
        Modifier
            .clip(pillShape)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            }
    } else {
        Modifier
    }
    val rowContent: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .then(
                    if (isPhone) Modifier.heightIn(min = 34.dp)
                    else Modifier.height(KcpDimensions.minimumTouchTarget),
                )
                .then(if (raisedMaterial) Modifier else interactionModifier)
                .then(
                    if (raisedMaterial) Modifier
                    else Modifier.background(
                        if (emphasized) KcpTheme.colors.glassStrong.copy(alpha = .86f) else Color.Transparent,
                        pillShape,
                    ),
                )
                .then(
                    when {
                        usePhoneRaisedPlayAll -> Modifier.padding(
                            start = if (compactPhone) 10.dp else 12.dp,
                            end = if (compactPhone) 12.dp else 14.dp,
                            top = 5.dp,
                            bottom = 5.dp,
                        )
                        isPhone -> Modifier.padding(horizontal = if (emphasized) 12.dp else 8.dp, vertical = 4.dp)
                        else -> Modifier.padding(horizontal = if (showLabel) KcpSpacing.sm else KcpSpacing.md)
                    },
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(
                when {
                    usePhoneRaisedPlayAll && compactPhone -> 4.dp
                    usePhoneRaisedPlayAll -> 6.dp
                    else -> KcpSpacing.xs
                },
            ),
        ) {
            LibraryIcon(
                graphic = graphic,
                tint = when {
                    usePhoneRaisedPlayAll -> Color(0xFF0AA4EC)
                    emphasized -> KcpTheme.colors.accent
                    else -> KcpTheme.colors.textSecondary
                },
                modifier = Modifier.size(if (isPhone) 16.dp else 19.dp),
            )
            if (showLabel) {
                Text(
                    text = label,
                    style = if (usePhoneRaisedPlayAll) {
                        MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                    } else {
                        MaterialTheme.typography.bodyMedium
                    },
                    color = when {
                        usePhoneRaisedPlayAll -> Color(0xFF00A8FF)
                        emphasized -> KcpTheme.colors.textPrimary
                        else -> KcpTheme.colors.textSecondary
                    },
                    fontWeight = if (usePhoneRaisedPlayAll) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    if (raisedMaterial) {
        SoftRaisedBox(
            shape = pillShape,
            level = if (emphasized) SoftMaterialLevel.PlayAllCapsule else SoftMaterialLevel.ControlPill,
            interactionSource = if (onClick != null) interactionSource else null,
            modifier = interactionModifier.then(
                if (usePhoneRaisedPlayAll && onClick == null) Modifier.alpha(0.45f) else Modifier,
            ),
            contentAlignment = Alignment.Center,
        ) { rowContent() }
    } else {
        rowContent()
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
    raisedMaterial: Boolean = false,
    compactRaisedFace: Boolean = false,
) {
    val interactionSource = remember { MutableInteractionSource() }
    if (raisedMaterial && compactRaisedFace) {
        Box(
            modifier = modifier
                .size(KcpDimensions.minimumTouchTarget)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics {
                    role = Role.Button
                    this.contentDescription = contentDescription
                },
            contentAlignment = Alignment.Center,
        ) {
            SoftRaisedBox(
                shape = CircleShape,
                level = SoftMaterialLevel.ControlCircle,
                modifier = Modifier.size(40.dp),
                interactionSource = interactionSource,
                translucentOverlay = true,
                contentAlignment = Alignment.Center,
            ) {
                LibraryIcon(
                    graphic = graphic,
                    tint = Color(0xFF172638),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        return
    }
    val button: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .size(KcpDimensions.minimumTouchTarget)
                .clip(CircleShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics {
                    role = Role.Button
                    this.contentDescription = contentDescription
                },
            contentAlignment = Alignment.Center,
        ) {
            LibraryIcon(graphic, KcpTheme.colors.textPrimary, Modifier.size(22.dp))
        }
    }
    when {
        raisedMaterial -> SoftRaisedBox(
            shape = CircleShape,
            level = SoftMaterialLevel.ControlCircle,
            interactionSource = interactionSource,
            modifier = modifier,
            contentAlignment = Alignment.Center,
        ) { button() }
        glass -> KcpGlassSurface(level = GlassLevel.Level1, shape = CircleShape, modifier = modifier, content = button)
        else -> Box(modifier = modifier) { button() }
    }
}
