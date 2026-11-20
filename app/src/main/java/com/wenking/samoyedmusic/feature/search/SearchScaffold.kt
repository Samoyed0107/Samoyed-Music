package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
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
    headerInContent: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = modifier.fillMaxSize(),
    ) {
        SearchAmbientBackground(modifier = Modifier.fillMaxSize())

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
            KcpPage(
                compactHorizontalPadding = if (isPhone) 0.dp else null,
            ) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .widthIn(max = 1120.dp)
                        .fillMaxSize()
                        .then(
                            if (isPhone) {
                                Modifier.padding(top = 8.dp)
                            } else {
                                Modifier.padding(vertical = KcpSpacing.xl)
                            },
                        ),
                ) {
                    if (!headerInContent) {
                        SearchHeader(
                            query = query,
                            onQueryChange = onQueryChange,
                            onClearQuery = onClearQuery,
                            onBack = onBack,
                            onCancel = onCancel,
                            onSubmit = onSubmit,
                            isPhone = isPhone,
                        )
                        resultTabs?.invoke()
                    }
                    content()
                }
            }
        }
    }
}

@Composable
internal fun SearchHeader(
    query: String,
    onQueryChange: (String) -> Unit,
    onClearQuery: () -> Unit,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    onSubmit: ((String) -> Unit)?,
    isPhone: Boolean = false,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val compact = maxWidth < 720.dp
        val phoneCompact = isPhone || CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        val headerSpacing = when {
            phoneCompact -> 8.dp
            compact -> 12.dp
            else -> 18.dp
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (phoneCompact) {
                        Modifier.padding(horizontal = CompactPageVisualPolicy.PhoneHorizontalPadding)
                    } else {
                        Modifier
                    },
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(headerSpacing),
        ) {
            Box(
                modifier = Modifier
                    .size(if (phoneCompact) 40.dp else 44.dp)
                    .shadow(
                        elevation = 3.dp,
                        shape = CircleShape,
                        ambientColor = Color(0x0F0D1A33),
                        spotColor = Color(0x1400D1EB),
                    )
                    .clip(CircleShape)
                    .background(Color(0xD9FFFFFF))
                    .border(1.dp, Color(0xB2D9EBFA), CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClick = onBack,
                    )
                    .semantics { contentDescription = "返回" },
                contentAlignment = Alignment.Center,
            ) {
                KcpIcon(
                    graphic = KcpIconGraphic.Back,
                    tint = Color(0xFF111827),
                    modifier = Modifier.size(if (phoneCompact) 18.dp else 20.dp),
                )
            }

            SearchInput(
                query = query,
                onQueryChange = onQueryChange,
                onClearQuery = onClearQuery,
                onSubmit = onSubmit,
                compact = compact,
                isPhone = phoneCompact,
                modifier = Modifier.weight(1f),
            )

            val cancelText: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
                Text(
                    text = "取消",
                    style = TextStyle(
                        fontFamily = FontFamily.Default,
                        fontWeight = FontWeight.Medium,
                        fontSize = if (phoneCompact) 15.sp else 16.sp,
                        color = Color(0xFF111827),
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (phoneCompact) {
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.defaultMinSize(minWidth = 1.dp, minHeight = 44.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    content = cancelText,
                )
            } else {
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.height(KcpDimensions.minimumTouchTarget),
                    content = cancelText,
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
    isPhone: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    val pillShape = RoundedCornerShape(KcpRadii.pill)

    Box(
        modifier = modifier
            .then(
                if (isPhone) {
                    Modifier.heightIn(min = 42.dp)
                } else {
                    Modifier.height(if (compact) 48.dp else 52.dp)
                },
            )
            .shadow(
                elevation = 3.dp,
                shape = pillShape,
                ambientColor = Color(0x0D0D1F38),
                spotColor = Color(0x1F00D1EB),
            )
            .clip(pillShape)
            .background(Color(0xE5FAFCFF))
            .border(1.2.dp, Color(0xE5D1E8FA), pillShape),
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .then(
                    if (isPhone) {
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 42.dp)
                    } else {
                        Modifier.fillMaxSize()
                    },
                )
                .semantics { contentDescription = "搜索输入框" },
            textStyle = TextStyle(
                fontFamily = FontFamily.Default,
                fontWeight = FontWeight.Normal,
                fontSize = if (isPhone) 15.sp else 16.sp,
                color = Color(0xFF111827),
            ),
            cursorBrush = SolidColor(Color(0xFF0AA4EC)),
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
                        .then(
                            if (isPhone) {
                                Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = 12.dp,
                                        end = if (query.isNotEmpty()) 4.dp else 12.dp,
                                        top = 6.dp,
                                        bottom = 6.dp,
                                    )
                            } else {
                                Modifier
                                    .fillMaxSize()
                                    .padding(start = 18.dp, end = 10.dp)
                            },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isPhone) 8.dp else 12.dp),
                ) {
                    KcpIcon(
                        graphic = KcpIconGraphic.Search,
                        tint = Color(0xFF64748B),
                        modifier = Modifier.size(if (isPhone) 18.dp else 20.dp),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .then(if (isPhone) Modifier else Modifier.fillMaxHeight()),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (query.isEmpty()) {
                            Text(
                                text = "搜索音乐、歌手、专辑、歌单",
                                style = TextStyle(
                                    fontFamily = FontFamily.Default,
                                    fontWeight = FontWeight.Normal,
                                    fontSize = if (isPhone) 14.sp else 16.sp,
                                    color = Color(0xFF94A3B8),
                                ),
                                maxLines = if (isPhone) 1 else Int.MAX_VALUE,
                                softWrap = !isPhone,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = onClearQuery,
                            modifier = Modifier
                                .size(if (isPhone) 32.dp else 36.dp)
                                .semantics { contentDescription = "清空搜索内容" },
                        ) {
                            SearchGlyphIcon(
                                glyph = SearchGlyph.Close,
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(if (isPhone) 16.dp else 18.dp),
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
    val background = Color(0xFFF8FCFF)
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
