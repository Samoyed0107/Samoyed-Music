package com.wenking.samoyedmusic.core.design

import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Opt-in material roles for the second Compose polish batch. These map to the
 * existing porcelain/soft-relief levels rather than introducing another shader,
 * dependency, or application-wide theme override.
 *
 * Role describes only the shell: each feature continues to own its content,
 * data, callbacks, loading states and accessibility semantics.
 */
enum class ComposePolishRole {
    EntityHero,
    SearchHistory,
    SearchInput,
    SettingsGroup,
    TodayRecommendations,
}

internal fun ComposePolishRole.materialLevel(): SoftMaterialLevel = when (this) {
    ComposePolishRole.EntityHero,
    ComposePolishRole.SearchHistory -> SoftMaterialLevel.MyBarModerate

    ComposePolishRole.SearchInput -> SoftMaterialLevel.ControlPill
    ComposePolishRole.SettingsGroup,
    ComposePolishRole.TodayRecommendations -> SoftMaterialLevel.MySectionSubtle
}

internal fun ComposePolishRole.materialShape(): Shape = when (this) {
    ComposePolishRole.EntityHero -> RoundedCornerShape(22.dp)
    ComposePolishRole.SearchHistory -> RoundedCornerShape(20.dp)
    ComposePolishRole.SearchInput -> RoundedCornerShape(999.dp)
    ComposePolishRole.SettingsGroup -> RoundedCornerShape(22.dp)
    ComposePolishRole.TodayRecommendations -> RoundedCornerShape(18.dp)
}

/** Material-only wrapper. Does not create a clickable surface or mutate runtime state. */
@Composable
fun ComposePolishSurface(
    role: ComposePolishRole,
    modifier: Modifier = Modifier,
    interactionSource: InteractionSource? = null,
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit,
) {
    SoftRaisedBox(
        shape = role.materialShape(),
        level = role.materialLevel(),
        modifier = modifier,
        interactionSource = interactionSource,
        contentAlignment = contentAlignment,
        content = content,
    )
}
