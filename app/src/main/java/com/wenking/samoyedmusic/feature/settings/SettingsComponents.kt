package com.wenking.samoyedmusic.feature.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.wenking.samoyedmusic.feature.player.PlayerAppearanceAvailability
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme

@Composable
internal fun SettingsAmbientBackground(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.background(KcpTheme.colors.background)) {
        drawCircle(
            color = Color(0xFFAADFFF).copy(alpha = 0.13f),
            radius = size.minDimension * 0.50f,
            center = Offset(size.width * 0.16f, size.height * 0.30f),
        )
        drawCircle(
            color = Color(0xFFC9D2FF).copy(alpha = 0.12f),
            radius = size.minDimension * 0.48f,
            center = Offset(size.width * 0.86f, size.height * 0.42f),
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.32f),
            radius = size.minDimension * 0.42f,
            center = Offset(size.width * 0.53f, size.height * 0.78f),
        )
    }
}

@Composable
internal fun SettingsCategoryNavigation(
    categories: List<SettingsCategory>,
    selectedCategory: SettingsCategory,
    onCategorySelected: (SettingsCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpGlassSurface(
        level = GlassLevel.Level2,
        shape = RoundedCornerShape(KcpRadii.xxl),
        modifier = modifier.fillMaxHeight(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = KcpSpacing.sm, vertical = KcpSpacing.md),
            verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
        ) {
            categories.forEach { category ->
                SettingsCategoryItem(
                    category = category,
                    selected = category == selectedCategory,
                    onClick = { onCategorySelected(category) },
                )
            }
        }
    }
}

@Composable
private fun SettingsCategoryItem(
    category: SettingsCategory,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(KcpRadii.pill)
    val selectedBrush = Brush.horizontalGradient(
        colors = listOf(
            Color.White.copy(alpha = 0.92f),
            KcpTheme.colors.accentSoft.copy(alpha = 0.88f),
        ),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(shape)
            .then(
                if (selected) Modifier.background(selectedBrush, shape) else Modifier,
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics {
                role = Role.Tab
                this.selected = selected
                contentDescription = "设置分类：${category.label}"
            }
            .padding(horizontal = KcpSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.md),
    ) {
        SettingsCategoryIcon(
            category = category,
            tint = if (selected) KcpTheme.colors.textPrimary else KcpTheme.colors.textSecondary,
            modifier = Modifier.size(23.dp),
        )
        Text(
            text = category.label,
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) KcpTheme.colors.textPrimary else KcpTheme.colors.textSecondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
internal fun SettingsContentPanel(
    state: SettingsUiState,
    activeChoice: SettingsControl?,
    onControlActivated: (SettingsControl) -> Unit,
    onChoiceSelected: (SettingsControl, String) -> Unit,
    onChoiceDismissed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = RoundedCornerShape(KcpRadii.xxl),
        modifier = modifier.fillMaxHeight(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = KcpSpacing.xl, vertical = KcpSpacing.md)
                .verticalScroll(rememberScrollState())
                .semantics {
                    contentDescription = "${state.selectedCategory.label}设置内容"
                },
        ) {
            when (val content = settingsContentFor(state)) {
                is SettingsPanelContent.Rows -> content.rows.forEachIndexed { index, row ->
                    SettingsRow(
                        row = row,
                        choiceExpanded = activeChoice == row.control,
                        selectedChoiceId = selectedChoiceId(state, row.control),
                        choiceOptions = choiceOptionsFor(
                            row.control,
                            PlayerAppearanceAvailability(state.applePadRendererReady),
                        ),
                        onActivate = { onControlActivated(row.control) },
                        onChoiceSelected = { optionId ->
                            onChoiceSelected(row.control, optionId)
                        },
                        onChoiceDismissed = onChoiceDismissed,
                    )
                    if (index != content.rows.lastIndex) {
                        HorizontalDivider(color = KcpTheme.colors.divider)
                    }
                }

                is SettingsPanelContent.Deferred -> SettingsDeferredContent(content)
            }
        }
    }
}

@Composable
private fun SettingsDeferredContent(content: SettingsPanelContent.Deferred) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = KcpSpacing.sm, vertical = KcpSpacing.xl),
        verticalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        Text(
            text = content.title,
            style = MaterialTheme.typography.titleLarge,
            color = KcpTheme.colors.textPrimary,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = content.message,
            style = MaterialTheme.typography.bodyLarge,
            color = KcpTheme.colors.textSecondary,
        )
    }
}

@Composable
private fun SettingsRow(
    row: SettingsRowUiModel,
    choiceExpanded: Boolean,
    selectedChoiceId: String?,
    choiceOptions: List<SettingsChoiceOption>,
    onActivate: () -> Unit,
    onChoiceSelected: (String) -> Unit,
    onChoiceDismissed: () -> Unit,
) {
    val interactionModifier = when (row.interaction) {
        SettingsControlInteraction.Passive -> Modifier
        SettingsControlInteraction.Toggle -> Modifier
            .toggleable(
                value = row.toggleValue == true,
                role = Role.Switch,
                onValueChange = { onActivate() },
            )
            .semantics {
                contentDescription = row.title
            }

        SettingsControlInteraction.Choice,
        SettingsControlInteraction.Action,
        SettingsControlInteraction.Navigation,
        -> Modifier
            .clickable(role = Role.Button, onClick = onActivate)
            .semantics {
                role = Role.Button
                contentDescription = if (row.value == null) {
                    row.title
                } else {
                    "${row.title}，${row.value}"
                }
            }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (row.supportingText == null) 64.dp else 76.dp)
            .then(interactionModifier)
            .padding(horizontal = KcpSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = row.title,
                style = MaterialTheme.typography.bodyLarge,
                color = KcpTheme.colors.textPrimary,
            )
            row.supportingText?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelMedium,
                    color = KcpTheme.colors.textSecondary,
                )
            }
        }
        Box(contentAlignment = Alignment.CenterEnd) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (row.value != null) {
                    Text(
                        text = row.value,
                        modifier = Modifier.padding(end = KcpSpacing.sm),
                        style = MaterialTheme.typography.bodyMedium,
                        color = KcpTheme.colors.textSecondary,
                    )
                }
                when (row.interaction) {
                    SettingsControlInteraction.Toggle -> SettingsToggleIndicator(
                        checked = row.toggleValue == true,
                    )

                    SettingsControlInteraction.Choice -> KcpIcon(
                    graphic = KcpIconGraphic.ChevronRight,
                    tint = KcpTheme.colors.textSecondary,
                    modifier = Modifier.size(19.dp),
                )

                    SettingsControlInteraction.Action -> Text(
                        text = "清除",
                        style = MaterialTheme.typography.labelLarge,
                        color = KcpTheme.colors.accent,
                    )

                    SettingsControlInteraction.Navigation -> KcpIcon(
                        graphic = KcpIconGraphic.ChevronRight,
                        tint = KcpTheme.colors.textSecondary,
                        modifier = Modifier.size(19.dp),
                    )

                    SettingsControlInteraction.Passive -> Unit
                }
            }
            if (row.interaction == SettingsControlInteraction.Choice) {
                SettingsChoiceCard(
                    expanded = choiceExpanded,
                    options = choiceOptions,
                    selectedOptionId = selectedChoiceId,
                    onSelect = onChoiceSelected,
                    onDismiss = onChoiceDismissed,
                )
            }
        }
    }
}

@Composable
private fun SettingsChoiceCard(
    expanded: Boolean,
    options: List<SettingsChoiceOption>,
    selectedOptionId: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(min = 280.dp, max = 360.dp),
        containerColor = KcpTheme.colors.glassStrong,
        shape = RoundedCornerShape(KcpRadii.lg),
    ) {
        options.forEach { option ->
            DropdownMenuItem(
                text = {
                    Column {
                        Text(
                            text = option.label,
                            color = if (option.available) KcpTheme.colors.textPrimary
                            else KcpTheme.colors.textSecondary,
                            fontWeight = if (option.id == selectedOptionId) FontWeight.SemiBold
                            else FontWeight.Normal,
                        )
                        option.supportingText?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.labelMedium,
                                color = KcpTheme.colors.textSecondary,
                            )
                        }
                    }
                },
                trailingIcon = {
                    when {
                        option.id == selectedOptionId -> Text("✓", color = KcpTheme.colors.accent)
                        !option.available -> Text("后续版本", color = KcpTheme.colors.textSecondary)
                    }
                },
                enabled = option.available,
                onClick = { onSelect(option.id) },
            )
        }
    }
}

@Composable
private fun SettingsToggleIndicator(checked: Boolean) {
    Box(
        modifier = Modifier
            .size(width = 42.dp, height = 24.dp)
            .clip(RoundedCornerShape(KcpRadii.pill))
            .background(
                if (checked) KcpTheme.colors.accent else KcpTheme.colors.divider,
            )
            .padding(3.dp),
    ) {
        Box(
            modifier = Modifier
                .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                .size(18.dp)
                .clip(RoundedCornerShape(KcpRadii.pill))
                .background(Color.White),
        )
    }
}

@Composable
private fun SettingsCategoryIcon(
    category: SettingsCategory,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 1.7.dp.toPx()
        val w = size.width
        val h = size.height
        fun line(start: Offset, end: Offset) = drawLine(
            color = tint,
            start = start,
            end = end,
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )

        when (category) {
            SettingsCategory.Playback -> {
                drawCircle(tint, w * 0.38f, Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
                drawCircle(tint, w * 0.11f, Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
                line(Offset(w * 0.23f, h * 0.16f), Offset(w * 0.31f, h * 0.26f))
            }

            SettingsCategory.SoundEffects -> listOf(
                0.18f to 0.54f,
                0.34f to 0.76f,
                0.50f to 0.42f,
                0.66f to 0.68f,
                0.82f to 0.50f,
            ).forEach { (x, scale) ->
                line(Offset(w * x, h * (0.5f - scale / 2)), Offset(w * x, h * (0.5f + scale / 2)))
            }

            SettingsCategory.DownloadsAndStorage -> {
                drawCircle(tint, w * 0.39f, Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
                line(Offset(w * 0.5f, h * 0.22f), Offset(w * 0.5f, h * 0.64f))
                line(Offset(w * 0.34f, h * 0.51f), Offset(w * 0.5f, h * 0.66f))
                line(Offset(w * 0.66f, h * 0.51f), Offset(w * 0.5f, h * 0.66f))
            }

            SettingsCategory.MusicService -> {
                drawCircle(tint, w * 0.34f, Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
                line(Offset(w * 0.42f, h * 0.24f), Offset(w * 0.42f, h * 0.66f))
                line(Offset(w * 0.42f, h * 0.24f), Offset(w * 0.68f, h * 0.31f))
                drawCircle(tint, w * 0.10f, Offset(w * 0.34f, h * 0.69f), style = Stroke(stroke))
            }

            SettingsCategory.Personalization -> {
                drawCircle(tint, w * 0.36f, Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
                line(Offset(w * 0.35f, h * 0.66f), Offset(w * 0.67f, h * 0.34f))
                drawCircle(tint, w * 0.06f, Offset(w * 0.35f, h * 0.66f))
            }

            SettingsCategory.LyricsAndSystem -> {
                val path = Path().apply {
                    moveTo(w * 0.18f, h * 0.24f)
                    lineTo(w * 0.82f, h * 0.24f)
                    lineTo(w * 0.82f, h * 0.68f)
                    lineTo(w * 0.58f, h * 0.68f)
                    lineTo(w * 0.48f, h * 0.82f)
                    lineTo(w * 0.44f, h * 0.68f)
                    lineTo(w * 0.18f, h * 0.68f)
                    close()
                }
                drawPath(path, tint, style = Stroke(stroke, cap = StrokeCap.Round))
                line(Offset(w * 0.32f, h * 0.43f), Offset(w * 0.68f, h * 0.43f))
            }

            SettingsCategory.AccountAndPrivacy -> {
                drawCircle(tint, w * 0.16f, Offset(w * 0.5f, h * 0.32f), style = Stroke(stroke))
                drawArc(
                    color = tint,
                    startAngle = 200f,
                    sweepAngle = 140f,
                    useCenter = false,
                    topLeft = Offset(w * 0.18f, h * 0.46f),
                    size = androidx.compose.ui.geometry.Size(w * 0.64f, h * 0.45f),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }

            SettingsCategory.About -> {
                drawCircle(tint, w * 0.38f, Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
                drawCircle(tint, w * 0.045f, Offset(w * 0.5f, h * 0.33f))
                line(Offset(w * 0.5f, h * 0.47f), Offset(w * 0.5f, h * 0.68f))
            }
        }
    }
}
