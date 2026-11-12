package com.wenking.samoyedmusic.core.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpSpacing

fun pageHorizontalPadding(
    windowWidth: Dp,
    compactOverride: Dp? = null,
): Dp = when {
    windowWidth >= KcpDimensions.expandedWindowWidth -> KcpDimensions.pagePaddingExpanded
    windowWidth >= KcpDimensions.mediumWindowWidth -> KcpDimensions.pagePaddingMedium
    else -> compactOverride ?: KcpDimensions.pagePaddingCompact
}

@Composable
fun KcpPage(
    modifier: Modifier = Modifier,
    contentLane: KcpContentLane = KcpContentLane.Default,
    compactHorizontalPadding: Dp? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val horizontalPadding = pageHorizontalPadding(maxWidth, compactHorizontalPadding)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = horizontalPadding),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = contentLane.maxWidth)
                    .fillMaxSize(),
                content = content,
            )
        }
    }
}

@Composable
fun KcpScrollablePage(
    modifier: Modifier = Modifier,
    contentLane: KcpContentLane = KcpContentLane.Default,
    content: @Composable ColumnScope.() -> Unit,
) {
    KcpPage(modifier = modifier, contentLane = contentLane) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(vertical = KcpSpacing.xxl),
            content = content,
        )
    }
}
