package com.wenking.samoyedmusic.feature.settings

import androidx.compose.ui.geometry.Rect
import kotlin.math.abs

/** Preview only. The committed category remains the SettingsUiState owner's responsibility. */
internal data class SettingsDragPreview(
    val origin: SettingsCategory,
    val pointerOffset: Float,
    val centerY: Float,
    val hovered: SettingsCategory?,
)

internal fun beginSettingsDrag(
    selected: SettingsCategory, pointerY: Float, bounds: Map<SettingsCategory, Rect>,
): SettingsDragPreview? {
    val item = bounds[selected] ?: return null
    if (!pointerY.isFinite() || pointerY < item.top || pointerY > item.bottom) return null
    return SettingsDragPreview(selected, pointerY - item.center.y, item.center.y, selected)
}

internal fun moveSettingsDrag(
    preview: SettingsDragPreview, pointerY: Float, bounds: Map<SettingsCategory, Rect>,
): SettingsDragPreview {
    val valid = bounds.filterValues { it.height > 0f && it.top.isFinite() && it.bottom.isFinite() }
    if (valid.isEmpty() || !pointerY.isFinite()) return preview.copy(hovered = null)
    val center = (pointerY - preview.pointerOffset).coerceIn(
        valid.values.minOf { it.center.y }, valid.values.maxOf { it.center.y })
    return preview.copy(centerY = center,
        hovered = valid.minByOrNull { abs(it.value.center.y - center) }?.key)
}

internal fun finishSettingsDrag(preview: SettingsDragPreview, cancelled: Boolean): SettingsCategory? =
    if (cancelled) null else preview.hovered
