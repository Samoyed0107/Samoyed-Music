package com.wenking.samoyedmusic.feature.library.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.wenking.samoyedmusic.core.design.MilkyPopoverDefaults
import com.wenking.samoyedmusic.core.design.MilkyPopoverDivider
import com.wenking.samoyedmusic.core.design.MilkyRadioIndicator
import com.wenking.samoyedmusic.core.design.MilkyRaisedPopoverCard
import com.wenking.samoyedmusic.core.design.rememberAnchoredMilkyPopoverPositionProvider
import com.wenking.samoyedmusic.core.design.rememberMilkyPopoverWindowBounds

@Composable
fun <T> LibrarySortPicker(
    expanded: Boolean,
    presentation: CollectionPickerPresentation,
    state: CollectionSortState,
    options: List<CollectionSortOption<T>>,
    onOptionSelected: (CollectionSortOption<T>) -> Unit,
    onDismissRequest: () -> Unit,
) {
    if (!expanded) return

    val bounds = rememberMilkyPopoverWindowBounds()
    val isCompactPhoneWidth = bounds.windowWidthDp < 600.dp
    val preferredMax = if (isCompactPhoneWidth) 312.dp else 336.dp
    val preferredMin = if (isCompactPhoneWidth) 270.dp else 300.dp
    val maxCardWidth = bounds.maxCardWidth(preferredMax)
    val minCardWidth = preferredMin.coerceAtMost(maxCardWidth)
    val maxCardHeight = bounds.maxCardHeight()

    val isTinyOrNarrowModal = bounds.isTinyWindow ||
        (presentation == CollectionPickerPresentation.MediumModal && bounds.windowWidthDp < 280.dp)
    if (isTinyOrNarrowModal || presentation == CollectionPickerPresentation.MediumModal) {
        val dialogMaxWidth = if (isTinyOrNarrowModal) bounds.maxCardWidth(312.dp) else maxCardWidth
        val dialogMinWidth = preferredMin.coerceAtMost(dialogMaxWidth)
        Dialog(
            onDismissRequest = onDismissRequest,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            MilkyRaisedPopoverCard(
                modifier = Modifier
                    .widthIn(min = dialogMinWidth, max = dialogMaxWidth)
                    .heightIn(max = maxCardHeight),
                includeShadowInset = false,
            ) {
                LibrarySortPickerContent(
                    state = state,
                    options = options,
                    onOptionSelected = onOptionSelected,
                    showTitle = presentation == CollectionPickerPresentation.MediumModal && !bounds.isTinyWindow,
                )
            }
        }
    } else {
        Popup(
            popupPositionProvider = rememberAnchoredMilkyPopoverPositionProvider(),
            onDismissRequest = onDismissRequest,
            properties = PopupProperties(
                focusable = true,
                dismissOnBackPress = true,
                dismissOnClickOutside = true,
            ),
        ) {
            MilkyRaisedPopoverCard(
                modifier = Modifier
                    .widthIn(min = minCardWidth, max = maxCardWidth)
                    .heightIn(max = maxCardHeight),
            ) {
                LibrarySortPickerContent(
                    state = state,
                    options = options,
                    onOptionSelected = onOptionSelected,
                    showTitle = false,
                )
            }
        }
    }
}

@Composable
private fun <T> LibrarySortPickerContent(
    state: CollectionSortState,
    options: List<CollectionSortOption<T>>,
    onOptionSelected: (CollectionSortOption<T>) -> Unit,
    showTitle: Boolean = false,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (showTitle) {
            Text(
                text = "选择排序方式",
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                ),
                color = MilkyPopoverDefaults.TextPrimary,
            )
            MilkyPopoverDivider(modifier = Modifier.padding(horizontal = 6.dp))
            Spacer(modifier = Modifier.height(4.dp))
        }
        options.forEach { option ->
            val isSelected = option.isSelectable && option.id == state.selectedOptionId

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = MilkyPopoverDefaults.MinimumRowHeight)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (isSelected) {
                            MilkyPopoverDefaults.RowSelectedBackground
                        } else {
                            Color.Transparent
                        },
                    )
                    .clickable(
                        enabled = option.isSelectable,
                        role = Role.RadioButton,
                        onClick = { onOptionSelected(option) },
                    )
                    .semantics {
                        selected = isSelected
                        if (!option.isSelectable) disabled()
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = option.label,
                        softWrap = true,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 15.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (!option.isSelectable) {
                            MilkyPopoverDefaults.TextDisabled
                        } else if (isSelected) {
                            MilkyPopoverDefaults.TextSelected
                        } else {
                            MilkyPopoverDefaults.TextPrimary
                        },
                    )
                    // Keep source-provided helper text in the model, not in the
                    // popover rows; non-selectable items remain announced as disabled.
                }
                MilkyRadioIndicator(
                    selected = isSelected,
                    enabled = option.isSelectable,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// PREVIEWS (Labeled PREVIEW-ONLY per Handoff Contract)
// ---------------------------------------------------------------------------

@Preview(name = "PREVIEW-ONLY: I01 Sort Picker - Normalized Equal Rhythm (Figma 541:4845)", showBackground = true)
@Composable
fun PreviewI01SortPickerNormalizedRhythm() {
    // Preview-only sample options satisfy the real comparator/availability contracts.
    val noOpComparator = Comparator<String> { _, _ -> 0 }
    val options: List<CollectionSortOption<String>> = listOf(
        CollectionSortOption(id = "time", label = "收藏时间", comparator = noOpComparator),
        CollectionSortOption(id = "title", label = "歌曲名", comparator = noOpComparator),
        CollectionSortOption(id = "artist", label = "歌手名", comparator = noOpComparator),
        CollectionSortOption(id = "play_count", label = "播放次数", comparator = noOpComparator),
        CollectionSortOption(
            id = "custom",
            label = "自定义排序",
            comparator = noOpComparator,
            availability = CollectionSortAvailability.FutureUnavailable,
        ),
    )
    val state = CollectionSortState.create(options, "time")
    Box(Modifier.padding(16.dp)) {
        MilkyRaisedPopoverCard(modifier = Modifier.width(336.dp)) {
            LibrarySortPickerContent(state = state, options = options, onOptionSelected = {})
        }
    }
}

@Preview(name = "PREVIEW-ONLY: I01 Sort Picker - 3 Options (Recent / Local)", showBackground = true)
@Composable
fun PreviewI01SortPickerThreeOptions() {
    val noOpComparator = Comparator<String> { _, _ -> 0 }
    val options: List<CollectionSortOption<String>> = listOf(
        CollectionSortOption(id = "recent", label = "播放时间", comparator = noOpComparator),
        CollectionSortOption(id = "title", label = "歌曲名", comparator = noOpComparator),
        CollectionSortOption(id = "artist", label = "歌手名", comparator = noOpComparator),
    )
    val state = CollectionSortState.create(options, "recent")
    Box(Modifier.padding(16.dp)) {
        MilkyRaisedPopoverCard(modifier = Modifier.width(336.dp)) {
            LibrarySortPickerContent(state = state, options = options, onOptionSelected = {})
        }
    }
}

@Preview(name = "PREVIEW-ONLY: I01 Sort Radio Badges Comparison", showBackground = true)
@Composable
fun PreviewI01SortRadioBadges() {
    Row(
        modifier = Modifier.padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MilkyRadioIndicator(selected = true, enabled = true)
        MilkyRadioIndicator(selected = false, enabled = true)
        MilkyRadioIndicator(selected = false, enabled = false)
    }
}
