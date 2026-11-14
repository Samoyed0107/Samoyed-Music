package com.wenking.samoyedmusic.feature.library.components
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import com.wenking.samoyedmusic.core.design.MeasuredSelection
import com.wenking.samoyedmusic.core.design.selectionLabelColor


import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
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
    MeasuredSelection(selected, modifier, bottomInset = (-7).dp) {
        Row(
            Modifier.fillMaxWidth().height(LibraryDensity.categoryTabsHeight)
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
                    Modifier.selectionTarget(item))
            }
        }
    }
}

@Composable
private fun <T> CategoryTabItem(
    item: T, selected: T, label: (T) -> String, onSelected: (T) -> Unit,
    horizontalPadding: Dp, modifier: Modifier,
) {
    val active = item == selected
    Column(
        Modifier.clip(RoundedCornerShape(8.dp))
            .selectable(active, role = Role.Tab) { onSelected(item) }
            .padding(horizontal = horizontalPadding, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label(item), modifier = modifier, fontSize = 15.sp, fontWeight = FontWeight.Medium,
            color = selectionLabelColor(active, Color(0xFF00A8FF), Color(0xFF64748B)))
        Spacer(Modifier.width(28.dp).height(3.dp))
    }
}

/** Accepted Favourite/Purchased pill design; independent from account collection state. */
@Composable
internal fun <T> PadLibrarySegmentedControl(
    items: List<T>, selected: T, label: (T) -> String, onSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    val controlHeight = if (isPhone) 36.dp else 44.dp
    val itemHeight = if (isPhone) 30.dp else 36.dp
    val horizontalPadding = if (isPhone) 16.dp else 24.dp
    val itemFontSize = if (isPhone) 14.sp else 15.sp
    MeasuredSelection(selected,
        modifier.height(controlHeight).clip(RoundedCornerShape(100.dp))
            .background(Color(0xFFF8FCFF).copy(alpha = .85f))
            .border(1.dp, Color(0xFFEAF8FF), RoundedCornerShape(100.dp))
            .padding(if (isPhone) 3.dp else 4.dp),
        indicatorColor = Color.White.copy(alpha = .96f), indicatorHeight = null,
        indicatorBorder = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF00A8FF).copy(alpha = .26f)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            items.forEach { item ->
                val active = selected == item
                Box(Modifier.selectionTarget(item).height(itemHeight)
                    .clip(RoundedCornerShape(100.dp))
                    .selectable(active, role = Role.Tab) { onSelected(item) }
                    .padding(horizontal = horizontalPadding), contentAlignment = Alignment.Center) {
                    Text(label(item), fontSize = itemFontSize, fontWeight = FontWeight.Medium,
                        color = selectionLabelColor(active, Color(0xFF00A8FF), Color(0xFF64748B)))
                }
            }
        }
    }
}
