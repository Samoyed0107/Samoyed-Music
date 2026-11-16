package com.wenking.samoyedmusic.core.navigation
import androidx.compose.foundation.selection.selectable
import com.wenking.samoyedmusic.core.design.MeasuredSelection
import com.wenking.samoyedmusic.core.design.selectionLabelColor


import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.common.pageHorizontalPadding
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.SoftMaterialLevel
import com.wenking.samoyedmusic.core.design.SoftRaisedBox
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
    indicatorFollowFraction: Float? = null,
    onDestinationSelected: (AppDestination) -> Unit,
    onSearch: () -> Unit,
    onRecognition: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val isPhone = maxWidth < 600.dp
        val horizontalPadding = if (isPhone) CompactPageVisualPolicy.PhoneHorizontalPadding else pageHorizontalPadding(maxWidth)

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(horizontal = horizontalPadding)
                .widthIn(max = KcpDimensions.contentMaxWidth)
                .fillMaxWidth()
                .heightIn(min = KcpDimensions.topLevelNavigationHeight)
                .padding(vertical = KcpSpacing.xs),
        ) {
            if (isPhone) {
                // PHONE A/B Symmetrical Top Header (Figma 1210:6050)
                // Center tabs: 发现 & 我的
                PrimaryNavigationTabs(currentDestination, onDestinationSelected, true,
                    indicatorFollowFraction,
                    Modifier.align(Alignment.Center))

                // Right actions: Search + Settings / Search + Recognition (Figma 1210:6052)
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    topLevelActionsFor(currentDestination).forEach { action ->
                        val interactionSource = remember { MutableInteractionSource() }
                        SoftRaisedBox(
                            shape = CircleShape,
                            level = SoftMaterialLevel.ControlCircle,
                            interactionSource = interactionSource,
                            modifier = Modifier
                                .size(36.dp)
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = LocalIndication.current,
                                    role = Role.Button,
                                    onClick = when (action) {
                                        TopLevelAction.Search -> onSearch
                                        TopLevelAction.Recognition -> onRecognition
                                        TopLevelAction.Settings -> onSettings
                                    },
                                )
                                .semantics {
                                    contentDescription = when (action) {
                                        TopLevelAction.Search -> "搜索"
                                        TopLevelAction.Recognition -> "听歌识曲"
                                        TopLevelAction.Settings -> "设置"
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            KcpIcon(
                                graphic = when (action) {
                                    TopLevelAction.Search -> KcpIconGraphic.Search
                                    TopLevelAction.Recognition -> KcpIconGraphic.Recognition
                                    TopLevelAction.Settings -> KcpIconGraphic.Settings
                                },
                                tint = Color(0xFF00A8FF),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            } else {
                PrimaryNavigationTabs(currentDestination, onDestinationSelected, false,
                    indicatorFollowFraction,
                    Modifier.align(Alignment.Center))

                Row(
                    modifier = Modifier
                        .align(Alignment.CenterEnd),
                    horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xxs),
                ) {
                    val useMyRaisedCircles = currentDestination == AppDestination.Library
                    topLevelActionsFor(currentDestination).forEach { action ->
                        val interactionSource = remember { MutableInteractionSource() }
                        IconButton(
                            onClick = when (action) {
                                TopLevelAction.Search -> onSearch
                                TopLevelAction.Recognition -> onRecognition
                                TopLevelAction.Settings -> onSettings
                            },
                            interactionSource = interactionSource,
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
                            if (useMyRaisedCircles) {
                                SoftRaisedBox(
                                    shape = CircleShape,
                                    level = SoftMaterialLevel.ControlCircle,
                                    interactionSource = interactionSource,
                                    modifier = Modifier.size(38.dp),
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
                            } else {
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
    }
}

@Composable
private fun PrimaryNavigationTabs(
    selectedDestination: AppDestination?, onSelected: (AppDestination) -> Unit,
    isPhone: Boolean, indicatorFollowFraction: Float?, modifier: Modifier,
) {
    val isNarrowPhone = isPhone && androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 380
    val phoneFontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val compactTabs = isPhone && (isNarrowPhone || phoneFontScale > 1.2f)
    MeasuredSelection(selectedDestination, modifier,
        indicatorColor = if (isPhone) Color(0xFF00A8FF) else KcpTheme.colors.accent,
        indicatorWidth = if (isPhone) 20.dp else null,
        indicatorHeight = if (isPhone) 3.dp else 4.dp,
        indicatorFollow = indicatorFollowFraction?.let {
            Triple(AppDestination.Discover, AppDestination.Library, it)
        },
        // Keep the underline inside the clipped measured row on both form factors.
        bottomInset = if (isPhone) (-5).dp else (-6).dp) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(
                when {
                    compactTabs -> 12.dp
                    isPhone -> 20.dp
                    else -> 0.dp
                },
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppDestination.topLevelDestinations.forEach { destination ->
                val selected = destination == selectedDestination
                Box(Modifier
                    .then(if (isPhone) Modifier else Modifier.width(88.dp))
                    .height(KcpDimensions.minimumTouchTarget)
                    .clip(RoundedCornerShape(KcpRadii.md))
                    .selectable(selected, role = Role.Tab) { onSelected(destination) }
                    .padding(horizontal = if (isPhone) (if (compactTabs) 4.dp else 8.dp) else 0.dp),
                    contentAlignment = Alignment.Center) {
                    Text(
                        destination.label,
                        modifier = Modifier.selectionTarget(destination),
                        style = MaterialTheme.typography.titleLarge,
                        fontSize = if (isPhone) (if (selected) 18.sp else 16.sp) else 15.sp,
                        lineHeight = if (isPhone) (if (selected) 22.sp else 20.sp) else 18.sp,
                        fontWeight = if (isPhone && selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = if (isPhone) 1 else Int.MAX_VALUE,
                        softWrap = !isPhone,
                        color = selectionLabelColor(selected,
                            if (isPhone) Color(0xFF111827) else KcpTheme.colors.textPrimary,
                            if (isPhone) Color(0xFF86909C) else KcpTheme.colors.textSecondary),
                    )
                }
            }
        }
    }
}
