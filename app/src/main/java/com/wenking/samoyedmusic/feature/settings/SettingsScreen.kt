package com.wenking.samoyedmusic.feature.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.common.CompactPageVisualPolicy
import com.wenking.samoyedmusic.core.common.KcpPage
import com.wenking.samoyedmusic.core.design.KcpContentLane
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.KcpSpacing
import kotlin.math.abs

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onAction: (SettingsAction) -> Unit,
    onNavigate: (SettingsControl) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val categoryScrollStates = rememberSaveableStateHolder()
    var activeChoiceName by rememberSaveable { mutableStateOf<String?>(null) }
    val activeChoice = activeChoiceName?.let { name ->
        SettingsControl.entries.firstOrNull { it.name == name }
    }
    val categories = SettingsCategory.frozenOrder
    val selectCategory: (SettingsCategory) -> Unit = { category ->
        if (category != state.selectedCategory) {
            activeChoiceName = null
            onAction(SettingsAction.SelectCategory(category))
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isPhone = CompactPageVisualPolicy.isPhoneCompact(maxWidth)
        SettingsAmbientBackground(modifier = Modifier.fillMaxSize())
        if (isPhone) {
            val pagerState = rememberPagerState(
                initialPage = categories.indexOf(state.selectedCategory).coerceAtLeast(0),
                pageCount = { categories.size },
            )
            // SettingsUiState remains the committed category. The pager may preview neighbors
            // without changing persisted settings or dispatching any provider work.
            LaunchedEffect(isPhone, state.selectedCategory) {
                if (!isPhone) return@LaunchedEffect
                val requestedIndex = categories.indexOf(state.selectedCategory)
                if (requestedIndex >= 0 && pagerState.settledPage != requestedIndex) {
                    pagerState.animateScrollToPage(requestedIndex)
                }
            }
            LaunchedEffect(isPhone, pagerState.settledPage) {
                if (!isPhone) return@LaunchedEffect
                val category = categories[pagerState.settledPage]
                if (category != state.selectedCategory) {
                    activeChoiceName = null
                    onAction(SettingsAction.SelectCategory(category))
                }
            }
            Column(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFFF8FCFF)),
                ) {
                    PhoneSettingsHeader(onBack = onBack)
                    PhoneSettingsCategoryTabs(
                        categories = categories,
                        selectedCategory = state.selectedCategory,
                        pagerPosition = pagerState.currentPage + pagerState.currentPageOffsetFraction,
                        onCategorySelected = selectCategory,
                    )
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = Color(0x99E2E8F0),
                    )
                }
                HorizontalPager(
                    state = pagerState,
                    key = { categories[it].name },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .semantics { contentDescription = "设置分类内容分页" },
                ) { page ->
                    val category = categories[page]
                    categoryScrollStates.SaveableStateProvider(category) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .navigationBarsPadding()
                                .padding(
                                    start = CompactPageVisualPolicy.PhoneHorizontalPadding,
                                    top = 16.dp,
                                    end = CompactPageVisualPolicy.PhoneHorizontalPadding,
                                    bottom = 24.dp,
                                ),
                        ) {
                            SettingsContentPanel(
                                state = state.copy(selectedCategory = category),
                                activeChoice = activeChoice,
                                onControlActivated = { control ->
                                    if (category == state.selectedCategory) when (control.interaction) {
                                        SettingsControlInteraction.Toggle -> onAction(SettingsAction.Toggle(control))
                                        SettingsControlInteraction.Choice -> activeChoiceName = control.name
                                        SettingsControlInteraction.Navigation -> onNavigate(control)
                                        SettingsControlInteraction.Action,
                                        SettingsControlInteraction.Passive,
                                        -> Unit
                                    }
                                },
                                onChoiceSelected = { control, optionId ->
                                    if (category == state.selectedCategory) onAction(SettingsAction.SelectChoice(control, optionId))
                                    activeChoiceName = null
                                },
                                onChoiceDismissed = { activeChoiceName = null },
                                isPhone = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(settingsPageCardMotion(pagerState, page, isPhone = true)),
                            )
                        }
                    }
                }
            }
        } else {
            KcpPage(contentLane = KcpContentLane.Default) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(vertical = KcpSpacing.sm),
                ) {
                    SettingsHeader(onBack = onBack)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(top = KcpSpacing.xs, bottom = KcpSpacing.md),
                    ) {
                        SettingsCategoryNavigation(
                            categories = categories,
                            selectedCategory = state.selectedCategory,
                            onCategorySelected = selectCategory,
                            modifier = Modifier.width(240.dp),
                        )
                        AnimatedContent(
                            targetState = state.selectedCategory,
                            transitionSpec = {
                                val targetIndex = categories.indexOf(targetState)
                                val initialIndex = categories.indexOf(initialState)
                                val transition = when {
                                    targetIndex > initialIndex -> {
                                        (slideInVertically(tween(240, easing = FastOutSlowInEasing)) { (it * 0.18f).toInt() } +
                                            fadeIn(tween(220))) togetherWith
                                            (slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { -(it * 0.14f).toInt() } +
                                                fadeOut(tween(180)))
                                    }
                                    targetIndex < initialIndex -> {
                                        (slideInVertically(tween(240, easing = FastOutSlowInEasing)) { -(it * 0.18f).toInt() } +
                                            fadeIn(tween(220))) togetherWith
                                            (slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { (it * 0.14f).toInt() } +
                                                fadeOut(tween(180)))
                                    }
                                    else -> fadeIn(tween(120)) togetherWith fadeOut(tween(120))
                                }
                                transition using SizeTransform(clip = true)
                            },
                            label = "PadSettingsCategoryContent",
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .padding(start = KcpSpacing.lg),
                        ) { category ->
                            categoryScrollStates.SaveableStateProvider(category) {
                                SettingsContentPanel(
                                    state = state.copy(selectedCategory = category),
                                    activeChoice = activeChoice,
                                    onControlActivated = { control ->
                                        if (category == state.selectedCategory) when (control.interaction) {
                                            SettingsControlInteraction.Toggle -> onAction(SettingsAction.Toggle(control))
                                            SettingsControlInteraction.Choice -> activeChoiceName = control.name
                                            SettingsControlInteraction.Navigation -> onNavigate(control)
                                            SettingsControlInteraction.Action,
                                            SettingsControlInteraction.Passive,
                                            -> Unit
                                        }
                                    },
                                    onChoiceSelected = { control, optionId ->
                                        if (category == state.selectedCategory) onAction(SettingsAction.SelectChoice(control, optionId))
                                        activeChoiceName = null
                                    },
                                    onChoiceDismissed = { activeChoiceName = null },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun settingsPageCardMotion(
    pagerState: PagerState,
    page: Int,
    isPhone: Boolean,
): Modifier = Modifier.graphicsLayer {
    val pageDistance = (page - pagerState.currentPage - pagerState.currentPageOffsetFraction)
        .coerceIn(-1f, 1f)
    translationY = pageDistance * (if (isPhone) 6.dp.toPx() else 14.dp.toPx())
    alpha = 1f - abs(pageDistance) * (if (isPhone) 0.06f else 0.10f)
}

@Composable
private fun PhoneSettingsHeader(onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(start = 10.dp, top = 4.dp, end = 16.dp, bottom = 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(KcpDimensions.minimumTouchTarget)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onBack)
                .semantics { contentDescription = "返回" },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color(0xE5FFFFFF))
                    .border(1.dp, Color(0xCCE2E8F0), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                KcpIcon(
                    graphic = KcpIconGraphic.Back,
                    tint = Color(0xFF111827),
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Text(
            text = "设置",
            fontSize = 20.sp,
            color = Color(0xFF111827),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SettingsHeader(onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .size(KcpDimensions.minimumTouchTarget)
                .semantics { contentDescription = "返回" },
        ) {
            KcpIcon(
                graphic = KcpIconGraphic.Back,
                tint = Color(0xFF111827),
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            text = "设置",
            modifier = Modifier.padding(start = 14.dp),
            fontSize = 23.sp,
            color = Color(0xFF111827),
            fontWeight = FontWeight.Bold,
        )
    }
}
