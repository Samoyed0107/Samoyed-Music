package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme

@Composable
fun SearchScaffold(
    query: String,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    onSubmit: ((String) -> Unit)? = null,
    resultTabs: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = modifier.fillMaxSize(),
    ) {
        SearchAmbientBackground(modifier = Modifier.fillMaxSize())

        KcpPage {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = 1120.dp)
                    .fillMaxSize()
                    .padding(vertical = KcpSpacing.xl),
            ) {
                SearchHeader(
                    query = query,
                    onQueryChange = onQueryChange,
                    onClearQuery = onClearQuery,
                    onBack = onBack,
                    onCancel = onCancel,
                    onSubmit = onSubmit,
                )
                resultTabs?.invoke()
                content()
            }
        }
    }
}

@Composable
private fun SearchHeader(
    query: String,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    onSubmit: ((String) -> Unit)?,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compact = maxWidth < 720.dp
        val headerSpacing = if (compact) KcpSpacing.xs else KcpSpacing.lg

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(headerSpacing),
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(KcpDimensions.minimumTouchTarget)
                    .semantics { contentDescription = "返回" },
            ) {
                KcpIcon(
                    graphic = KcpIconGraphic.Back,
                    tint = KcpTheme.colors.textPrimary,
                    modifier = Modifier.size(24.dp),
                )
            }

            SearchInput(
                query = query,
                onQueryChange = onQueryChange,
                onClearQuery = onClearQuery,
                onSubmit = onSubmit,
                compact = compact,
                modifier = Modifier.weight(1f),
            )

            TextButton(
                onClick = onCancel,
                modifier = Modifier.height(KcpDimensions.minimumTouchTarget),
            ) {
                Text(
                    text = "取消",
                    style = MaterialTheme.typography.bodyLarge,
                    color = KcpTheme.colors.textPrimary,
                )
            }
        }
    }
}

@Composable
private fun SearchInput(
    query: String,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onSubmit: ((String) -> Unit)?,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val shape = RoundedCornerShape(KcpRadii.pill)

    KcpGlassSurface(
        level = GlassLevel.Level1,
        shape = shape,
        modifier = modifier.height(if (compact) 56.dp else 64.dp),
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .fillMaxSize()
                .semantics { contentDescription = "搜索输入框" },
            textStyle = MaterialTheme.typography.titleLarge.copy(
                color = KcpTheme.colors.textPrimary,
            ),
            cursorBrush = SolidColor(KcpTheme.colors.accent),
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                imeAction = searchImeActionFor(hasSubmitHandler = onSubmit != null),
            ),
            keyboardActions = KeyboardActions(
                onSearch = {
                    onSubmit?.let { submit ->
                        submitSearchBoundary(
                            query = query,
                            focusManager = focusManager,
                            onSubmit = submit,
                        )
                    }
                },
                onDone = { focusManager.clearFocus() },
            ),
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = KcpSpacing.lg, end = KcpSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                ) {
                    KcpIcon(
                        graphic = KcpIconGraphic.Search,
                        tint = KcpTheme.colors.textSecondary,
                        modifier = Modifier.size(24.dp),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (query.isEmpty()) {
                            Text(
                                text = "搜索歌曲、歌手、专辑或歌单",
                                style = MaterialTheme.typography.bodyLarge,
                                color = KcpTheme.colors.textSecondary.copy(alpha = 0.72f),
                            )
                        }
                        innerTextField()
                    }
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = onClearQuery,
                            modifier = Modifier
                                .size(KcpDimensions.minimumTouchTarget)
                                .semantics { contentDescription = "清空搜索内容" },
                        ) {
                            SearchGlyphIcon(
                                glyph = SearchGlyph.Close,
                                tint = KcpTheme.colors.textSecondary.copy(alpha = 0.72f),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            },
        )
    }
}

private fun submitSearchBoundary(
    query: String,
    focusManager: FocusManager,
    onSubmit: (String) -> Unit,
) {
    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty()) return
    focusManager.clearFocus()
    onSubmit(normalizedQuery)
}

internal fun searchImeActionFor(hasSubmitHandler: Boolean): ImeAction = if (hasSubmitHandler) {
    ImeAction.Search
} else {
    ImeAction.Done
}

internal enum class SearchGlyph {
    Close,
    History,
    Enter,
}

@Composable
internal fun SearchGlyphIcon(
    glyph: SearchGlyph,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val strokeWidth = 1.8.dp.toPx()
        val width = size.width
        val height = size.height

        when (glyph) {
            SearchGlyph.Close -> {
                drawCircle(
                    color = tint.copy(alpha = 0.18f),
                    radius = size.minDimension * 0.46f,
                    center = center,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.34f, height * 0.34f),
                    end = Offset(width * 0.66f, height * 0.66f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.66f, height * 0.34f),
                    end = Offset(width * 0.34f, height * 0.66f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }

            SearchGlyph.History -> {
                drawCircle(
                    color = tint,
                    radius = size.minDimension * 0.38f,
                    center = center,
                    style = Stroke(width = strokeWidth),
                )
                drawLine(
                    color = tint,
                    start = center,
                    end = Offset(width * 0.50f, height * 0.29f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = center,
                    end = Offset(width * 0.66f, height * 0.57f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }

            SearchGlyph.Enter -> {
                drawLine(
                    color = tint,
                    start = Offset(width * 0.28f, height * 0.72f),
                    end = Offset(width * 0.72f, height * 0.28f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.48f, height * 0.28f),
                    end = Offset(width * 0.72f, height * 0.28f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = tint,
                    start = Offset(width * 0.72f, height * 0.28f),
                    end = Offset(width * 0.72f, height * 0.52f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
private fun SearchAmbientBackground(modifier: Modifier = Modifier) {
    val background = KcpTheme.colors.background
    Canvas(modifier = modifier) {
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    background,
                    Color(0xFFF8FAFF),
                    background,
                ),
                start = Offset.Zero,
                end = Offset(size.width, size.height),
            ),
        )
        drawCircle(
            color = Color(0xFFBCEBFF).copy(alpha = 0.16f),
            radius = size.minDimension * 0.42f,
            center = Offset(size.width * 0.12f, size.height * 0.74f),
        )
        drawCircle(
            color = Color(0xFFDAD8FF).copy(alpha = 0.13f),
            radius = size.minDimension * 0.38f,
            center = Offset(size.width * 0.88f, size.height * 0.22f),
        )
    }
}
