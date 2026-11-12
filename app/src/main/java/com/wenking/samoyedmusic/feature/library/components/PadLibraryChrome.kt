package com.wenking.samoyedmusic.feature.library.components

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

/** The accepted G03/F01 tab visual, shared without any Favourite business owner. */
@Composable
internal fun <T> PadLibraryCategoryTabs(
    items: List<T>,
    selected: T,
    label: (T) -> String,
    onSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
    centered: Boolean = false,
) {
    val configuration = LocalConfiguration.current
    val screenWidth = configuration.screenWidthDp.dp
    val fontScale = configuration.fontScale
    val isPhone = screenWidth < 600.dp
    val requiresScroll = isPhone && (fontScale > 1.25f || screenWidth < 350.dp)

    if (requiresScroll) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .height(LibraryDensity.categoryTabsHeight)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                CategoryTabItem(
                    item = item,
                    selected = selected,
                    label = label,
                    onSelected = onSelected,
                    horizontalPadding = 10.dp,
                )
            }
        }
    } else if (isPhone) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .height(LibraryDensity.categoryTabsHeight)
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                CategoryTabItem(
                    item = item,
                    selected = selected,
                    label = label,
                    onSelected = onSelected,
                    horizontalPadding = 6.dp,
                )
            }
        }
    } else {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .height(LibraryDensity.categoryTabsHeight)
                .padding(horizontal = 48.dp),
            horizontalArrangement = if (centered) Arrangement.spacedBy(56.dp, Alignment.CenterHorizontally)
                else Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                CategoryTabItem(
                    item = item,
                    selected = selected,
                    label = label,
                    onSelected = onSelected,
                    horizontalPadding = 14.dp,
                )
            }
        }
    }
}

@Composable
private fun <T> CategoryTabItem(
    item: T,
    selected: T,
    label: (T) -> String,
    onSelected: (T) -> Unit,
    horizontalPadding: Dp,
) {
    val active = item == selected
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable { onSelected(item) }
            .padding(horizontal = horizontalPadding, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label(item),
            fontSize = 15.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (active) Color(0xFF00A8FF) else Color(0xFF64748B),
        )
        Box(
            modifier = Modifier
                .width(28.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (active) Color(0xFF00A8FF) else Color.Transparent),
        )
    }
}

/** Accepted Favourite/Purchased pill design; independent from account collection state. */
@Composable
internal fun <T> PadLibrarySegmentedControl(
    items: List<T>,
    selected: T,
    label: (T) -> String,
    onSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isPhone = LocalConfiguration.current.screenWidthDp.dp < 600.dp
    val controlHeight = if (isPhone) 36.dp else 44.dp
    val itemHeight = if (isPhone) 30.dp else 36.dp
    val horizontalPadding = if (isPhone) 16.dp else 24.dp
    val itemFontSize = if (isPhone) 14.sp else 15.sp

    Row(
        modifier = modifier
            .height(controlHeight)
            .clip(RoundedCornerShape(100.dp))
            .background(Color(0xFFF8FCFF).copy(alpha = 0.85f))
            .border(1.dp, Color(0xFFEAF8FF), RoundedCornerShape(100.dp))
            .padding(if (isPhone) 3.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            val active = selected == item
            Box(
                modifier = Modifier
                    .height(itemHeight)
                    .clip(RoundedCornerShape(100.dp))
                    .background(if (active) Color.White.copy(alpha = .96f) else Color.Transparent)
                    .then(
                        if (active) Modifier.border(
                            1.dp, Color(0xFF00A8FF).copy(alpha = .26f), RoundedCornerShape(100.dp),
                        ) else Modifier
                    )
                    .clickable { onSelected(item) }
                    .padding(horizontal = horizontalPadding),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label(item),
                    fontSize = itemFontSize,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) Color(0xFF00A8FF) else Color(0xFF64748B),
                )
            }
        }
    }
}
