package com.wenking.samoyedmusic.core.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.common.pageHorizontalPadding
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme

internal enum class TopLevelAction {
    Search,
    Recognition,
    Settings,
    ;

    val destination: AppDestination
        get() = when (this) {
            Search -> AppDestination.Search
            Recognition -> AppDestination.Recognition
            Settings -> AppDestination.Settings
        }
}

internal fun topLevelActionsFor(destination: AppDestination?): List<TopLevelAction> = when (destination) {
    AppDestination.Discover -> listOf(TopLevelAction.Search, TopLevelAction.Recognition)
    AppDestination.Library -> listOf(TopLevelAction.Search, TopLevelAction.Settings)
    else -> listOf(TopLevelAction.Search)
}

@Composable
fun TopLevelNavigation(
    currentDestination: AppDestination?,
    onDestinationSelected: (AppDestination) -> Unit,
    onSearch: () -> Unit,
    onRecognition: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val horizontalPadding = pageHorizontalPadding(maxWidth)

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(horizontal = horizontalPadding)
                .widthIn(max = KcpDimensions.contentMaxWidth)
                .fillMaxWidth()
                .heightIn(min = KcpDimensions.topLevelNavigationHeight)
                .padding(vertical = KcpSpacing.xs),
        ) {
            Row(modifier = Modifier.align(Alignment.Center)) {
                AppDestination.topLevelDestinations.forEach { destination ->
                    val isSelected = destination == currentDestination
                    Box(
                        modifier = Modifier
                            .width(88.dp)
                            .height(KcpDimensions.minimumTouchTarget)
                            .clip(RoundedCornerShape(KcpRadii.md))
                            .clickable(role = Role.Tab) { onDestinationSelected(destination) }
                            .semantics {
                                selected = isSelected
                                role = Role.Tab
                            },
                    ) {
                        Text(
                            text = destination.label,
                            modifier = Modifier.align(Alignment.Center),
                            style = MaterialTheme.typography.titleLarge,
                            fontSize = 15.sp,
                            lineHeight = 18.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) {
                                KcpTheme.colors.textPrimary
                            } else {
                                KcpTheme.colors.textSecondary
                            },
                        )
                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .width(18.dp)
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(KcpRadii.pill))
                                    .background(KcpTheme.colors.accent),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .align(Alignment.CenterEnd),
                horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
            ) {
                topLevelActionsFor(currentDestination).forEach { action ->
                    IconButton(
                        onClick = when (action) {
                            TopLevelAction.Search -> onSearch
                            TopLevelAction.Recognition -> onRecognition
                            TopLevelAction.Settings -> onSettings
                        },
                        modifier = Modifier
                            .size(KcpDimensions.minimumTouchTarget)
                            .semantics {
                                contentDescription = when (action) {
                                    TopLevelAction.Search -> "搜索"
                                    TopLevelAction.Recognition -> "听歌识曲"
                                    TopLevelAction.Settings -> "设置"
                                }
                            },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            KcpIcon(
                                graphic = when (action) {
                                    TopLevelAction.Search -> KcpIconGraphic.Search
                                    TopLevelAction.Recognition -> KcpIconGraphic.Recognition
                                    TopLevelAction.Settings -> KcpIconGraphic.Settings
                                },
                                tint = KcpTheme.colors.accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
