package com.wenking.samoyedmusic.feature.library.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme

/** Fixed-position inline search field. Its parent owns placement above scrollable results. */
@Composable
fun LibraryScopedSearchBar(
    state: CollectionSearchState,
    onQueryChange: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "搜索歌曲或歌手",
) {
    if (!state.isActive) return

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(LibraryDensity.toolbarHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        BasicTextField(
            value = state.query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .weight(1f)
                .height(44.dp)
                .focusRequester(focusRequester),
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = KcpTheme.colors.textPrimary),
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(KcpRadii.pill))
                        .background(KcpTheme.colors.glassStrong.copy(alpha = .84f))
                        .padding(horizontal = KcpSpacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.sm),
                ) {
                    LibraryIcon(
                        graphic = LibraryIconGraphic.Search,
                        tint = KcpTheme.colors.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (state.query.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyLarge,
                                color = KcpTheme.colors.textSecondary.copy(alpha = .72f),
                            )
                        }
                        innerTextField()
                    }
                }
            },
        )
        val interactionSource = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .height(KcpDimensions.minimumTouchTarget)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(KcpRadii.pill))
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onCancel,
                )
                .semantics {
                    role = Role.Button
                    contentDescription = "取消集合搜索"
                }
                .padding(horizontal = KcpSpacing.sm),
            contentAlignment = Alignment.Center,
        ) {
            Text("取消", style = MaterialTheme.typography.bodyLarge, color = KcpTheme.colors.accent)
        }
    }
}

/** Reports route-local collection Search to the root Mini Player owner and clears it on disposal. */
@Composable
fun LibraryCollectionSearchActivity(
    isActive: Boolean,
    onActiveChange: (Boolean) -> Unit,
) {
    val currentCallback = rememberUpdatedState(onActiveChange)
    DisposableEffect(isActive) {
        currentCallback.value(isActive)
        onDispose {
            if (isActive) currentCallback.value(false)
        }
    }
}

@Composable
fun LibraryHighlightedMatchText(
    text: String,
    matchRanges: List<IntRange>,
    modifier: Modifier = Modifier,
    color: Color = KcpTheme.colors.textPrimary,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    fontWeight: FontWeight? = null,
) {
    val accent = KcpTheme.colors.accent
    val annotated = remember(text, matchRanges, color, accent) {
        AnnotatedString.Builder(text).apply {
            matchRanges.forEach { range ->
                if (range.first >= 0 && range.last < text.length) {
                    addStyle(
                        SpanStyle(color = accent),
                        start = range.first,
                        end = range.last + 1,
                    )
                }
            }
        }.toAnnotatedString()
    }
    Text(
        text = annotated,
        modifier = modifier,
        style = style,
        color = color,
        fontWeight = fontWeight,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun LibrarySearchNoResults(
    query: String,
    modifier: Modifier = Modifier,
) {
    LibraryEmptyState(
        title = "未找到相关歌曲",
        message = "没有找到与“$query”匹配的歌曲或歌手",
        modifier = modifier,
        graphic = LibraryIconGraphic.Search,
    )
}
