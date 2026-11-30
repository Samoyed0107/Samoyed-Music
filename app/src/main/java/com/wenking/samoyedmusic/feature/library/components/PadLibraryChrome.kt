package com.wenking.samoyedmusic.feature.library.components
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import com.wenking.samoyedmusic.core.design.MeasuredSelection
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.selectionLabelColor
import com.wenking.samoyedmusic.core.design.softRaisedRelief
import com.wenking.samoyedmusic.core.design.softRecessedChannel


import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shared production category tabs; the decoration follows each variant's measured geometry. */
@Composable
internal fun <T> PadLibraryCategoryTabs(
    items: List<T>, selected: T, label: (T) -> String, onSelected: (T) -> Unit,
    modifier: Modifier = Modifier, centered: Boolean = false,
) {
    val configuration = LocalConfiguration.current
    val screenWidth = configuration.screenWidthDp.dp
    val isPhone = screenWidth < 600.dp
    val requiresScroll = isPhone && (configuration.fontScale > 1.25f || screenWidth < 350.dp)
    MeasuredSelection(
        selected,
        modifier,
        indicatorWidth = if (isPhone) 20.dp else null,
        bottomInset = if (isPhone) (-6).dp else (-7).dp,
    ) {
        Row(
            Modifier.fillMaxWidth()
                .then(
                    if (isPhone) Modifier.heightIn(min = 36.dp)
                    else Modifier.height(LibraryDensity.categoryTabsHeight),
                )
                .then(if (requiresScroll) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = if (centered) { if (isPhone) 24.dp else 120.dp }
                    else if (isPhone) 12.dp else 48.dp),
            horizontalArrangement = when {
                centered -> Arrangement.spacedBy(if (isPhone) 24.dp else 56.dp, Alignment.CenterHorizontally)
                requiresScroll -> Arrangement.spacedBy(16.dp)
                else -> Arrangement.SpaceBetween
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                CategoryTabItem(item, selected, label, onSelected,
                    if (centered) { if (isPhone) 12.dp else 16.dp }
                    else if (requiresScroll) 10.dp else if (isPhone) 6.dp else 14.dp,
                    isPhone = isPhone,
                    Modifier.selectionTarget(item))
            }
        }
    }
}

@Composable
private fun <T> CategoryTabItem(
    item: T, selected: T, label: (T) -> String, onSelected: (T) -> Unit,
    horizontalPadding: Dp, isPhone: Boolean, modifier: Modifier,
) {
    val active = item == selected
    Column(
        Modifier.clip(RoundedCornerShape(8.dp))
            .selectable(active, role = Role.Tab) { onSelected(item) }
            .padding(horizontal = horizontalPadding, vertical = if (isPhone) 4.dp else 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (isPhone) 3.dp else 4.dp),
    ) {
        Text(
            label(item),
            modifier = modifier,
            fontSize = if (isPhone && active) 16.sp else 15.sp,
            fontWeight = if (isPhone && active) FontWeight.Bold else FontWeight.Medium,
            maxLines = if (isPhone) 1 else Int.MAX_VALUE,
            softWrap = !isPhone,
            color = selectionLabelColor(active, Color(0xFF00A8FF), Color(0xFF64748B)),
        )
        Spacer(Modifier.width(if (isPhone) 20.dp else 28.dp).height(3.dp))
    }
}

/** Accepted Favourite/Purchased pill design; independent from account collection state. */
@Composable
internal fun <T> PadLibrarySegmentedControl(
    items: List<T>, selected: T, label: (T) -> String, onSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
    raisedMaterial: Boolean = true,
    darkSurface: Boolean = false,
    equalWidth: Boolean = false,
    compactDensity: Boolean = false,
) {
    val configuration = LocalConfiguration.current
    val isPhone = configuration.screenWidthDp.dp < 600.dp
    val useCompact = isPhone || compactDensity
    val compactPhone = isPhone && (configuration.screenWidthDp < 380 || configuration.fontScale > 1.2f)
    val controlHeight = when {
        compactDensity -> 32.dp
        isPhone -> 36.dp
        else -> 44.dp
    }
    val itemHeight = when {
        compactDensity -> 26.dp
        isPhone -> 30.dp
        else -> 36.dp
    }
    val horizontalPadding = when {
        compactDensity -> if (equalWidth) 4.dp else 10.dp
        equalWidth -> if (isPhone) 4.dp else 12.dp
        !isPhone -> 24.dp
        items.size >= 3 && configuration.fontScale >= 1.4f -> 7.dp
        items.size >= 3 && compactPhone -> 10.dp
        items.size >= 3 -> 13.dp
        compactPhone -> 12.dp
        else -> 16.dp
    }
    val itemFontSize = when {
        compactDensity && configuration.fontScale >= 1.3f -> 11.5.sp
        compactDensity -> 12.5.sp
        !isPhone -> 15.sp
        items.size >= 3 && configuration.fontScale >= 1.4f -> 12.sp
        items.size >= 3 && compactPhone -> 13.sp
        items.size >= 3 -> 13.5.sp
        else -> 14.sp
    }
    val capsuleShape = RoundedCornerShape(100.dp)
    val interactionSources = remember(items) {
        items.associateWith { MutableInteractionSource() }
    }
    val activeInteractionSource = interactionSources[selected]
    val containerModifier = modifier
        .then(if (useCompact) Modifier.heightIn(min = controlHeight) else Modifier.height(controlHeight))
        .then(
            when {
                darkSurface -> Modifier
                    .clip(capsuleShape)
                    .background(Color.White.copy(alpha = 0.10f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), capsuleShape)
                    .padding(if (useCompact) 3.dp else 4.dp)
                raisedMaterial -> Modifier
                    .softRecessedChannel(shape = capsuleShape)
                    .padding(if (useCompact) 3.dp else 4.dp)
                else -> Modifier
                    .clip(capsuleShape)
                    .background(Color(0xFFF8FCFF).copy(alpha = if (useCompact) 0.80f else 0.85f))
                    .border(1.dp, Color(0xFFEAF8FF).copy(alpha = if (useCompact) 0.95f else 1f), capsuleShape)
                    .padding(if (useCompact) 3.dp else 4.dp)
            },
        )
    MeasuredSelection(
        selected = selected,
        modifier = containerModifier,
        indicatorColor = when {
            darkSurface -> Color.White.copy(alpha = 0.24f)
            raisedMaterial -> Color.Transparent
            else -> Color.White.copy(alpha = .96f)
        },
        indicatorHeight = null,
        indicatorBorder = when {
            darkSurface -> BorderStroke(1.dp, Color.White.copy(alpha = 0.36f))
            raisedMaterial -> null
            else -> BorderStroke(1.dp, Color(0xFF00A8FF).copy(alpha = .26f))
        },
        indicatorModifier = if (!darkSurface && raisedMaterial) {
            Modifier.softRaisedRelief(
                shape = capsuleShape,
                level = SoftMaterialLevel.ControlPill,
                interactionSource = activeInteractionSource,
                compactShadow = true,
            )
        } else {
            Modifier
        },
        clipIndicatorToBounds = darkSurface || !raisedMaterial,
    ) {
        Row(
            modifier = if (equalWidth) Modifier.fillMaxWidth() else Modifier,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                val active = selected == item
                val itemInteractionSource = interactionSources[item] ?: remember { MutableInteractionSource() }
                Box(
                    Modifier
                        .then(if (equalWidth) Modifier.weight(1f) else Modifier)
                        .selectionTarget(item)
                        .then(if (useCompact) Modifier.heightIn(min = itemHeight) else Modifier.height(itemHeight))
                        .clip(RoundedCornerShape(100.dp))
                        .selectable(
                            selected = active,
                            interactionSource = itemInteractionSource,
                            indication = null,
                            role = Role.Tab,
                        ) { onSelected(item) }
                        .padding(horizontal = horizontalPadding, vertical = if (compactDensity) 2.dp else if (isPhone) 3.dp else 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label(item),
                        fontSize = itemFontSize,
                        fontWeight = if (equalWidth) FontWeight.SemiBold else if (useCompact && active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = if (compactDensity) 1 else if (equalWidth) 2 else if (isPhone) 1 else Int.MAX_VALUE,
                        softWrap = if (compactDensity) false else equalWidth || !isPhone,
                        textAlign = if (equalWidth) TextAlign.Center else null,
                        color = if (darkSurface) {
                            if (active) Color.White else Color.White.copy(alpha = 0.65f)
                        } else {
                            selectionLabelColor(active, Color(0xFF00A8FF), Color(0xFF64748B))
                        },
                    )
                }
            }
        }
    }
}
