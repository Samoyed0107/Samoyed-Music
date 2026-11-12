package com.wenking.samoyedmusic.feature.library.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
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
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme

@OptIn(ExperimentalMaterial3Api::class)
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

    when (presentation) {
        CollectionPickerPresentation.AnchoredPopover -> DropdownMenu(
            expanded = true,
            onDismissRequest = onDismissRequest,
            modifier = Modifier
                .widthIn(min = 300.dp, max = 340.dp)
                .shadow(
                    elevation = 16.dp,
                    shape = RoundedCornerShape(20.dp),
                    ambientColor = Color(0x294085D1),
                    spotColor = Color(0x294085D1),
                )
                .border(1.dp, Color(0xCCCAE5FF), RoundedCornerShape(20.dp)),
            containerColor = Color(0xEBFAFCFF),
            shape = RoundedCornerShape(20.dp),
        ) {
            LibrarySortPickerContent(state, options, onOptionSelected)
        }

        CollectionPickerPresentation.MediumModal -> Dialog(onDismissRequest = onDismissRequest) {
            KcpGlassSurface(
                level = GlassLevel.Level2,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .width(360.dp)
                    .shadow(
                        elevation = 16.dp,
                        shape = RoundedCornerShape(20.dp),
                        ambientColor = Color(0x294085D1),
                        spotColor = Color(0x294085D1),
                    )
                    .border(1.dp, Color(0xCCCAE5FF), RoundedCornerShape(20.dp)),
            ) {
                Column(Modifier.padding(vertical = KcpSpacing.sm)) {
                    LibrarySortPickerContent(state, options, onOptionSelected, showTitle = true)
                }
            }
        }

        CollectionPickerPresentation.CompactBottomSheet -> ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            containerColor = Color(0xF5FFFFFF),
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = KcpSpacing.xl),
            ) {
                LibrarySortPickerContent(state, options, onOptionSelected, showTitle = true)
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
    if (showTitle) {
        Text(
            text = "选择排序方式",
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
            ),
            color = Color(0xFF0D1A33),
        )
        HorizontalDivider(color = Color(0xCCD4E5F7), thickness = 1.dp)
        Spacer(modifier = Modifier.height(4.dp))
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
    ) {
        // Exactly 52dp per option, including the disabled custom option.
        // No extra separator height is inserted before a disabled row.
        options.forEach { option ->
            val isSelected = option.isSelectable && option.id == state.selectedOptionId

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clickable(
                        enabled = option.isSelectable,
                        role = Role.RadioButton,
                        onClick = { onOptionSelected(option) },
                    )
                    .semantics {
                        selected = isSelected
                        if (!option.isSelectable) disabled()
                    }
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = option.label,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 15.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = when {
                            isSelected -> Color(0xFF0D1A33)
                            option.isSelectable -> Color(0xFF0D1A33)
                            else -> Color(0xFF94A3B8) // Disabled custom sort
                        },
                    )
                    // Keep source-provided helper text in the model, not in the fixed-height
                    // popover rows; non-selectable items remain announced as disabled.
                }
                LibrarySortRadioBadge(
                    selected = isSelected,
                    enabled = option.isSelectable,
                )
            }
        }
    }
}

/**
 * High-fidelity trailing radio indicator matching Figma node 541:4845:
 * - Selected: 24dp bright cyan-blue circle (Color(0xFF00A8FF)) with clean white checkmark
 * - Unselected: 24dp white circle with 1.5dp ice-blue border (Color(0xE6C7D9EB))
 * - Disabled: 24dp muted circle (Color(0xFFEDF2F7)) with 1.5dp gray border (Color(0xCCD0D9E3))
 */
@Composable
private fun LibrarySortRadioBadge(
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val size = 24.dp
    when {
        selected -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(Color(0xFF00A8FF)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "✓",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        !enabled -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(Color(0xFFEDF2F7))
                    .border(1.5.dp, Color(0xCCD0D9E3), CircleShape),
            )
        }
        else -> {
            Box(
                modifier = modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(1.5.dp, Color(0xE6C7D9EB), CircleShape),
            )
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
    Box(Modifier.padding(24.dp).width(340.dp)) {
        KcpGlassSurface(
            level = GlassLevel.Level2,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .shadow(16.dp, RoundedCornerShape(20.dp), ambientColor = Color(0x294085D1), spotColor = Color(0x294085D1))
                .border(1.dp, Color(0xCCCAE5FF), RoundedCornerShape(20.dp)),
        ) {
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
    Box(Modifier.padding(24.dp).width(340.dp)) {
        KcpGlassSurface(
            level = GlassLevel.Level2,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .shadow(16.dp, RoundedCornerShape(20.dp), ambientColor = Color(0x294085D1), spotColor = Color(0x294085D1))
                .border(1.dp, Color(0xCCCAE5FF), RoundedCornerShape(20.dp)),
        ) {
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
        LibrarySortRadioBadge(selected = true, enabled = true)
        LibrarySortRadioBadge(selected = false, enabled = true)
        LibrarySortRadioBadge(selected = false, enabled = false)
    }
}
