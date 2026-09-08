package com.wenking.samoyedmusic.feature.library.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
            modifier = Modifier.widthIn(min = 300.dp, max = 360.dp),
            containerColor = KcpTheme.colors.glassStrong,
            shape = RoundedCornerShape(KcpRadii.lg),
        ) {
            LibrarySortPickerContent(state, options, onOptionSelected)
        }

        CollectionPickerPresentation.MediumModal -> Dialog(onDismissRequest = onDismissRequest) {
            KcpGlassSurface(
                level = GlassLevel.Level2,
                shape = RoundedCornerShape(KcpRadii.xl),
                modifier = Modifier.width(460.dp),
            ) {
                Column(Modifier.padding(vertical = KcpSpacing.sm)) {
                    LibrarySortPickerContent(state, options, onOptionSelected, showTitle = true)
                }
            }
        }

        CollectionPickerPresentation.CompactBottomSheet -> ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            containerColor = KcpTheme.colors.glassStrong,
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
            modifier = Modifier.padding(horizontal = KcpSpacing.lg, vertical = KcpSpacing.sm),
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        HorizontalDivider(color = KcpTheme.colors.divider)
    }
    options.forEach { option ->
        val isSelected = option.isSelectable && option.id == state.selectedOptionId
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (option.supportingText == null) 52.dp else 64.dp)
                .clickable(
                    enabled = option.isSelectable,
                    role = Role.RadioButton,
                    onClick = { onOptionSelected(option) },
                )
                .semantics {
                    selected = isSelected
                    if (!option.isSelectable) disabled()
                }
                .padding(horizontal = KcpSpacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (option.isSelectable) {
                        KcpTheme.colors.textPrimary
                    } else {
                        KcpTheme.colors.textSecondary
                    },
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                )
                option.supportingText?.let { supportingText ->
                    Text(
                        text = supportingText,
                        style = MaterialTheme.typography.bodySmall,
                        color = KcpTheme.colors.textSecondary.copy(alpha = .72f),
                    )
                }
            }
            Text(
                text = if (isSelected) "✓" else "",
                style = MaterialTheme.typography.titleLarge,
                color = if (isSelected) KcpTheme.colors.accent else Color.Transparent,
            )
        }
    }
}
