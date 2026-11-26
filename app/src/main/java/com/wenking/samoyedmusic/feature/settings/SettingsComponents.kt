package com.wenking.samoyedmusic.feature.settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.wenking.samoyedmusic.core.design.ComposePolishRole
import com.wenking.samoyedmusic.core.design.ComposePolishSurface
import com.wenking.samoyedmusic.core.design.KcpIcon
import com.wenking.samoyedmusic.core.design.KcpIconGraphic
import com.wenking.samoyedmusic.core.design.MilkyPopoverDefaults
import com.wenking.samoyedmusic.core.design.MilkyRadioIndicator
import com.wenking.samoyedmusic.core.design.MilkyRaisedPopoverCard
import com.wenking.samoyedmusic.core.design.rememberAnchoredMilkyPopoverPositionProvider
import com.wenking.samoyedmusic.core.design.rememberMilkyPopoverWindowBounds
import com.wenking.samoyedmusic.feature.player.PlayerAppearanceAvailability
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

@Composable
internal fun SettingsAmbientBackground(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.background(Color(0xFFF8FCFF))) {
        // Figma G06 ambient background: cool ice-white #F8FCFF with soft radial glows
        drawCircle(
            color = Color(0xFFAADFFF).copy(alpha = 0.14f),
            radius = size.minDimension * 0.52f,
            center = Offset(size.width * 0.16f, size.height * 0.30f),
        )
        drawCircle(
            color = Color(0xFFC9D2FF).copy(alpha = 0.12f),
            radius = size.minDimension * 0.48f,
            center = Offset(size.width * 0.86f, size.height * 0.42f),
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.40f),
            radius = size.minDimension * 0.44f,
            center = Offset(size.width * 0.53f, size.height * 0.78f),
        )
    }
}

@Composable
internal fun SettingsCategoryNavigation(
    categories: List<SettingsCategory>, selectedCategory: SettingsCategory,
    onCategorySelected: (SettingsCategory) -> Unit, modifier: Modifier = Modifier,
) {
    val containerShape = RoundedCornerShape(24.dp)
    val scroll = rememberScrollState()
    val measured = remember { mutableStateMapOf<SettingsCategory, Rect>() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var preview by remember { mutableStateOf<SettingsDragPreview?>(null) }
    val currentSelection by rememberUpdatedState(selectedCategory)
    val currentCommit by rememberUpdatedState(onCategorySelected)
    val bounds = measured.mapValues { it.value.translate(-origin) }
    val currentBounds by rememberUpdatedState(bounds)
    LaunchedEffect(selectedCategory, categories) { preview = null }
    Surface(shape = containerShape, color = Color(0x9EFFFFFF),
        border = BorderStroke(1.dp, Color(0x8CFFFFFF)), shadowElevation = 0.dp, tonalElevation = 0.dp,
        modifier = modifier.fillMaxHeight().shadow(1.dp, containerShape, clip = false,
            spotColor = Color(0x060D1729), ambientColor = Color(0x060D1729))) {
        Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(categories) {
                // Dragging the selected pill selects; the rest of the rail still scrolls normally.
                // Initial-pass consumption after vertical slop prevents verticalScroll stealing this drag.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val selectedBounds = currentBounds[currentSelection]
                    if (selectedBounds == null || !selectedBounds.contains(down.position)) return@awaitEachGesture
                    val pending = beginSettingsDrag(currentSelection, down.position.y, currentBounds)
                        ?: return@awaitEachGesture
                    var dragging = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            if (!change.pressed) {
                                if (dragging) {
                                    val released = moveSettingsDrag(preview ?: pending, change.position.y, currentBounds)
                                    finishSettingsDrag(released, cancelled = false)?.let { target ->
                                        if (target != currentSelection) currentCommit(target)
                                    }
                                    change.consume()
                                }
                                break
                            }
                            val delta = change.position - down.position
                            if (!dragging && abs(delta.x) > viewConfiguration.touchSlop && abs(delta.x) > abs(delta.y)) break
                            if (dragging || (abs(delta.y) > viewConfiguration.touchSlop && abs(delta.y) >= abs(delta.x))) {
                                dragging = true
                                preview = moveSettingsDrag(preview ?: pending, change.position.y, currentBounds)
                                change.consume()
                            }
                        }
                    } finally {
                        // CANCEL, lost pointer, disposal and normal release all return the decoration to truth.
                        preview = null
                    }
                }
            }) {
            val highlighted = preview?.hovered ?: selectedCategory
            val item = bounds[highlighted]
            if (item != null) {
                val shape = RoundedCornerShape(16.dp)
                val targetTop = preview?.let { it.centerY - item.height / 2f } ?: item.top
                val top by animateFloatAsState(targetTop,
                    if (preview != null) snap() else spring(dampingRatio = .86f, stiffness = 420f), label = "settingsHighlightY")
                val density = androidx.compose.ui.platform.LocalDensity.current
                Box(Modifier.offset { IntOffset(item.left.roundToInt(), top.roundToInt()) }
                    .size(with(density) { item.width.toDp() }, with(density) { item.height.toDp() })
                    .shadow(2.dp, shape, clip = false, spotColor = Color(0x1400A8F5), ambientColor = Color(0x1400A8F5))
                    .background(Color.White, shape).border(1.dp, Color(0x4240BFFA), shape))
            }
            Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 16.dp)
                .verticalScroll(scroll, enabled = preview == null), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.forEach { category ->
                    SettingsCategoryItem(category, category == selectedCategory,
                        focused = preview?.hovered == category,
                        onClick = { currentCommit(category) },
                        modifier = Modifier.onGloballyPositioned {
                            val position = it.positionInRoot()
                            measured[category] = Rect(position.x, position.y,
                                position.x + it.size.width, position.y + it.size.height)
                        })
                }
            }
        }
    }
}

@Composable
private fun SettingsCategoryItem(
    category: SettingsCategory, selected: Boolean, focused: Boolean,
    onClick: () -> Unit, modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .96f else if (focused) 1.03f else 1f,
        spring(dampingRatio = .78f, stiffness = 420f), label = "settingsCategoryScale")
    val contentColor by animateColorAsState(if (selected || focused) Color(0xFF00A8F5) else Color(0xFF64748B),
        tween(180, easing = FastOutSlowInEasing), label = "TabContentColor")
    Row(modifier.fillMaxWidth().height(52.dp).graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(RoundedCornerShape(16.dp))
        .clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick)
        .semantics { role = Role.Tab; this.selected = selected; contentDescription = "设置分类：${category.label}" }
        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsCategoryIcon(category, contentColor, Modifier.size(22.dp))
        Text(category.label, fontSize = 17.sp, color = contentColor, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun PhoneSettingsCategoryTabs(
    categories: List<SettingsCategory>,
    selectedCategory: SettingsCategory,
    onCategorySelected: (SettingsCategory) -> Unit,
    modifier: Modifier = Modifier,
    pagerPosition: Float? = null,
) {
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val edgeMarginPx = with(density) { 16.dp.toPx() }
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    val tabBounds = remember { mutableStateMapOf<SettingsCategory, Pair<Float, Int>>() }
    var hasCompletedInitialReveal by remember { mutableStateOf(false) }

    val selectedBounds = tabBounds[selectedCategory]
    val indicatorCenter = pagerPosition?.let { settingsTabIndicatorCenter(categories, tabBounds, it) }
    LaunchedEffect(selectedCategory, viewportWidthPx, selectedBounds, scrollState.maxValue) {
        val bounds = selectedBounds ?: return@LaunchedEffect
        if (viewportWidthPx <= 0) return@LaunchedEffect
        val (tabLeft, tabWidth) = bounds
        val tabRight = tabLeft + tabWidth
        val visibleStart = scrollState.value.toFloat()
        val visibleEnd = visibleStart + viewportWidthPx
        val target = when {
            tabLeft < visibleStart + edgeMarginPx ->
                (tabLeft - edgeMarginPx).roundToInt().coerceIn(0, scrollState.maxValue)
            tabRight > visibleEnd - edgeMarginPx ->
                (tabRight - viewportWidthPx + edgeMarginPx).roundToInt().coerceIn(0, scrollState.maxValue)
            else -> scrollState.value
        }
        if (!hasCompletedInitialReveal) {
            if (target != scrollState.value) {
                scrollState.scrollTo(target)
            }
            hasCompletedInitialReveal = true
        } else if (target != scrollState.value) {
            scrollState.animateScrollTo(target)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .background(Color(0x8CFFFFFF))
            .onSizeChanged { viewportWidthPx = it.width },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                categories.forEach { category ->
                    PhoneSettingsCategoryTabItem(
                        category = category,
                        selected = category == selectedCategory,
                        showIndividualIndicator = pagerPosition == null,
                        onClick = { onCategorySelected(category) },
                        modifier = Modifier.onGloballyPositioned { coords ->
                            tabBounds[category] = coords.positionInParent().x to coords.size.width
                        },
                    )
                }
            }
            if (indicatorCenter != null) {
                val halfIndicatorPx = with(density) { 9.dp.toPx() }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset { IntOffset((indicatorCenter - halfIndicatorPx).roundToInt(), 0) }
                        .padding(bottom = 4.dp)
                        .size(width = 18.dp, height = 3.dp)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(Color(0xFF00A8FF)),
                )
            }
        }
    }
}

/** Indicator geometry is relative to the full horizontally scrollable tab row. */
internal fun settingsTabIndicatorCenter(
    categories: List<SettingsCategory>,
    bounds: Map<SettingsCategory, Pair<Float, Int>>,
    position: Float,
): Float? {
    if (categories.isEmpty()) return null
    val clamped = position.coerceIn(0f, categories.lastIndex.toFloat())
    val firstIndex = floor(clamped).toInt()
    val secondIndex = (firstIndex + 1).coerceAtMost(categories.lastIndex)
    val first = bounds[categories[firstIndex]] ?: return null
    val second = bounds[categories[secondIndex]] ?: first
    val firstCenter = first.first + first.second / 2f
    val secondCenter = second.first + second.second / 2f
    return firstCenter + (secondCenter - firstCenter) * (clamped - firstIndex)
}

@Composable
private fun PhoneSettingsCategoryTabItem(
    category: SettingsCategory,
    selected: Boolean,
    showIndividualIndicator: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentColor by animateColorAsState(
        targetValue = if (selected) Color(0xFF00A8FF) else Color(0xFF64748B),
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "PhoneSettingsTabColor",
    )
    val indicatorColor by animateColorAsState(
        targetValue = if (selected && showIndividualIndicator) Color(0xFF00A8FF) else Color.Transparent,
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "PhoneSettingsTabIndicatorColor",
    )

    Column(
        modifier = modifier
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics {
                role = Role.Tab
                this.selected = selected
                contentDescription = "设置分类：${category.label}"
            }
            .padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Text(
            text = category.label,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
        )
        Box(
            modifier = Modifier
                .size(width = 18.dp, height = 3.dp)
                .clip(RoundedCornerShape(1.5.dp))
                .background(indicatorColor),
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
    isPhone: Boolean = false,
) {
    val contentModifier = if (isPhone) {
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .semantics {
                contentDescription = "${state.selectedCategory.label}设置内容"
            }
    } else {
        Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 24.dp)
            .verticalScroll(rememberScrollState())
            .semantics {
                contentDescription = "${state.selectedCategory.label}设置内容"
            }
    }
    val dividerColor = if (isPhone) Color(0x80E2E8F0) else Color(0xB2E2E8F0)

    ComposePolishSurface(
        role = ComposePolishRole.SettingsGroup,
        modifier = if (isPhone) {
            modifier.fillMaxWidth()
        } else {
            modifier.fillMaxHeight()
        },
    ) {
        Column(modifier = contentModifier) {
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
                        isPhone = isPhone,
                    )
                    if (index != content.rows.lastIndex) {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = dividerColor,
                        )
                    }
                }

                is SettingsPanelContent.Deferred -> SettingsDeferredContent(
                    content = content,
                    isPhone = isPhone,
                )
            }
        }
    }
}

@Composable
private fun SettingsDeferredContent(
    content: SettingsPanelContent.Deferred,
    isPhone: Boolean = false,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                vertical = if (isPhone) 40.dp else 64.dp,
                horizontal = if (isPhone) 8.dp else 24.dp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Figma Wave Badge (Node 270:1703): 5 vertical equalizer bars
            Canvas(modifier = Modifier.size(width = 44.dp, height = 36.dp)) {
                val stroke = 3.5.dp.toPx()
                val w = size.width
                val h = size.height
                val barColor = Color(0xFF0AA4EC)
                val bars = listOf(
                    0.15f to 0.35f,
                    0.32f to 0.70f,
                    0.50f to 1.00f,
                    0.68f to 0.70f,
                    0.85f to 0.35f,
                )
                bars.forEach { (x, scale) ->
                    drawLine(
                        color = barColor,
                        start = Offset(w * x, h * (0.5f - scale / 2)),
                        end = Offset(w * x, h * (0.5f + scale / 2)),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
            }
            Text(
                text = "${content.title}功能将在后续版本提供",
                fontSize = if (isPhone) 17.sp else 19.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF111827),
                textAlign = TextAlign.Center,
            )
            Text(
                text = "当前版本专注基础播放体验（${content.message}）",
                fontSize = if (isPhone) 14.sp else 15.sp,
                color = Color(0xFF64748B),
                textAlign = TextAlign.Center,
            )
        }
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
    isPhone: Boolean = false,
) {
    val isInteractive = row.interaction != SettingsControlInteraction.Passive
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

    val minHeight = if (isPhone) 54.dp else 52.dp
    val gapDp = if (isPhone) 12.dp else 16.dp

    Layout(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .then(interactionModifier)
            .padding(
                horizontal = if (isPhone) 0.dp else 12.dp,
                vertical = if (isPhone) 10.dp else 8.dp,
            ),
        content = {
            Text(
                text = row.title,
                fontSize = if (isPhone) 15.sp else 17.sp,
                fontWeight = FontWeight.Normal,
                color = if (isInteractive) Color(0xFF111827) else Color(0xFF334155),
                maxLines = if (isPhone) 3 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
            Box(contentAlignment = Alignment.CenterEnd) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isPhone) 6.dp else 8.dp),
                ) {
                    if (row.value != null) {
                        Text(
                            text = row.value,
                            fontSize = if (isPhone) 14.sp else 15.sp,
                            color = if (row.interaction == SettingsControlInteraction.Passive) {
                                Color(0xFF94A3B8)
                            } else {
                                Color(0xFF64748B)
                            },
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    when (row.interaction) {
                        SettingsControlInteraction.Toggle -> SettingsToggleIndicator(
                            checked = row.toggleValue == true,
                            isPhone = isPhone,
                        )

                        SettingsControlInteraction.Choice -> KcpIcon(
                            graphic = KcpIconGraphic.ChevronRight,
                            tint = Color(0xFF94A3B8),
                            modifier = Modifier.size(if (isPhone) 16.dp else 18.dp),
                        )

                        SettingsControlInteraction.Action -> Text(
                            text = "清除",
                            fontSize = if (isPhone) 14.sp else 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFF00A8F5),
                        )

                        SettingsControlInteraction.Navigation -> KcpIcon(
                            graphic = KcpIconGraphic.ChevronRight,
                            tint = Color(0xFF94A3B8),
                            modifier = Modifier.size(if (isPhone) 16.dp else 18.dp),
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
                        isPhone = isPhone,
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val gapPx = gapDp.roundToPx()
        val verticalRowGapPx = 4.dp.roundToPx()
        val maxWidth = constraints.maxWidth
        val trailingPlaceable = measurables[1].measure(Constraints(maxWidth = maxWidth))
        val naturalTitleWidth = measurables[0].maxIntrinsicWidth(Constraints.Infinity)

        if (naturalTitleWidth + gapPx + trailingPlaceable.width <= maxWidth) {
            val titleNatural = measurables[0].measure(Constraints(maxWidth = maxWidth))
            val layoutHeight = maxOf(titleNatural.height, trailingPlaceable.height, constraints.minHeight)
            layout(maxWidth, layoutHeight) {
                titleNatural.placeRelative(0, (layoutHeight - titleNatural.height) / 2)
                trailingPlaceable.placeRelative(
                    maxWidth - trailingPlaceable.width,
                    (layoutHeight - trailingPlaceable.height) / 2,
                )
            }
        } else if (row.value == null || trailingPlaceable.width <= (maxWidth * 0.42f).toInt()) {
            val availableTitleWidth = (maxWidth - trailingPlaceable.width - gapPx).coerceAtLeast(0)
            val wrappedTitle = measurables[0].measure(Constraints(maxWidth = availableTitleWidth))
            val layoutHeight = maxOf(wrappedTitle.height, trailingPlaceable.height, constraints.minHeight)
            layout(maxWidth, layoutHeight) {
                wrappedTitle.placeRelative(0, (layoutHeight - wrappedTitle.height) / 2)
                trailingPlaceable.placeRelative(
                    maxWidth - trailingPlaceable.width,
                    (layoutHeight - trailingPlaceable.height) / 2,
                )
            }
        } else {
            val titleNatural = measurables[0].measure(Constraints(maxWidth = maxWidth))
            val stackedHeight = titleNatural.height + verticalRowGapPx + trailingPlaceable.height
            val layoutHeight = maxOf(stackedHeight, constraints.minHeight)
            val topOffset = (layoutHeight - stackedHeight) / 2
            layout(maxWidth, layoutHeight) {
                titleNatural.placeRelative(0, topOffset)
                trailingPlaceable.placeRelative(
                    maxWidth - trailingPlaceable.width,
                    topOffset + titleNatural.height + verticalRowGapPx,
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
    isPhone: Boolean = false,
) {
    if (!expanded) return

    val bounds = rememberMilkyPopoverWindowBounds()
    val maxWidth = bounds.maxCardWidth(if (isPhone) 312.dp else 344.dp)
    val minWidth = (if (isPhone) 232.dp else 268.dp).coerceAtMost(maxWidth)
    val maxHeight = bounds.maxCardHeight()
    val cardModifier = Modifier
        .widthIn(min = minWidth, max = maxWidth)
        .heightIn(max = maxHeight)

    val cardContent: @Composable ColumnScope.() -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            options.forEach { option ->
                val isSelected = option.id == selectedOptionId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = MilkyPopoverDefaults.MinimumRowHeight)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (isSelected) {
                                MilkyPopoverDefaults.RowSelectedBackground
                            } else {
                                Color.Transparent
                            },
                        )
                        .clickable(
                            enabled = option.available,
                            role = Role.RadioButton,
                        ) { onSelect(option.id) }
                        .semantics {
                            selected = isSelected
                            if (!option.available) disabled()
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = option.label,
                            color = when {
                                !option.available -> MilkyPopoverDefaults.TextDisabled
                                isSelected -> MilkyPopoverDefaults.TextSelected
                                else -> MilkyPopoverDefaults.TextPrimary
                            },
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 15.sp,
                            softWrap = true,
                        )
                    }
                    if (!option.available) {
                        SettingsOptionUnavailableBadge()
                    } else {
                        MilkyRadioIndicator(
                            selected = isSelected,
                            enabled = true,
                        )
                    }
                }
            }
        }
    }

    if (bounds.isTinyWindow) {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            MilkyRaisedPopoverCard(
                modifier = cardModifier,
                includeShadowInset = false,
                content = cardContent,
            )
        }
    } else {
        Popup(
            popupPositionProvider = rememberAnchoredMilkyPopoverPositionProvider(),
            onDismissRequest = onDismiss,
            properties = PopupProperties(
                focusable = true,
                dismissOnBackPress = true,
                dismissOnClickOutside = true,
            ),
        ) {
            MilkyRaisedPopoverCard(
                modifier = cardModifier,
                content = cardContent,
            )
        }
    }
}

@Composable
private fun SettingsOptionUnavailableBadge() {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(Color(0xFFF1F5F9))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = "后续版本",
            fontSize = 11.sp,
            color = Color(0xFF94A3B8),
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun SettingsToggleIndicator(
    checked: Boolean,
    isPhone: Boolean = false,
) {
    val trackWidth = if (isPhone) 44.dp else 50.dp
    val trackHeight = if (isPhone) 24.dp else 28.dp
    val knobSize = if (isPhone) 20.dp else 22.dp
    val trackPadding = if (isPhone) 2.dp else 3.dp
    val trackColor = when {
        isPhone && checked -> Color(0xFF00A8FF)
        isPhone -> Color(0xFFCBD5E1)
        checked -> Color(0xFF0AA4EC)
        else -> Color(0xFFE2E8F0)
    }
    val alignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    Box(
        modifier = Modifier
            .size(width = trackWidth, height = trackHeight)
            .clip(RoundedCornerShape(100.dp))
            .background(trackColor)
            .padding(trackPadding),
    ) {
        Box(
            modifier = Modifier
                .align(alignment)
                .size(knobSize)
                .shadow(
                    elevation = if (isPhone) 1.5.dp else 2.dp,
                    shape = RoundedCornerShape(100.dp),
                    spotColor = if (isPhone) Color(0x2E001426) else Color(0x3300264D),
                )
                .background(Color.White, RoundedCornerShape(100.dp)),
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
        val stroke = 1.6.dp.toPx()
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
                // Figma Icon_Playback: Outer circle + play triangle + sound indicator dots
                drawCircle(tint, w * 0.40f, Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
                val playPath = Path().apply {
                    moveTo(w * 0.44f, h * 0.35f)
                    lineTo(w * 0.64f, h * 0.50f)
                    lineTo(w * 0.44f, h * 0.65f)
                    close()
                }
                drawPath(playPath, tint)
                drawCircle(tint, stroke * 0.7f, Offset(w * 0.22f, h * 0.28f))
                drawCircle(tint, stroke * 0.7f, Offset(w * 0.32f, h * 0.18f))
            }

            SettingsCategory.SoundEffects -> {
                // Figma Icon_SoundEffects: 5 vertical equalizer bars
                listOf(
                    0.18f to 0.28f,
                    0.34f to 0.54f,
                    0.50f to 0.76f,
                    0.66f to 0.50f,
                    0.82f to 0.22f,
                ).forEach { (x, scale) ->
                    line(Offset(w * x, h * (0.5f - scale / 2)), Offset(w * x, h * (0.5f + scale / 2)))
                }
            }

            SettingsCategory.DownloadsAndStorage -> {
                // Figma Icon_DownloadStorage: Outer circle + downward arrow
                drawCircle(tint, w * 0.40f, Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
                line(Offset(w * 0.5f, h * 0.30f), Offset(w * 0.5f, h * 0.68f))
                line(Offset(w * 0.36f, h * 0.54f), Offset(w * 0.5f, h * 0.68f))
                line(Offset(w * 0.64f, h * 0.54f), Offset(w * 0.5f, h * 0.68f))
            }

            SettingsCategory.MusicService -> {
                // Eighth visual variant: Outer circle + musical note (stem, note head, beam)
                drawCircle(tint, w * 0.40f, Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
                line(Offset(w * 0.56f, h * 0.28f), Offset(w * 0.56f, h * 0.65f))
                line(Offset(w * 0.56f, h * 0.28f), Offset(w * 0.72f, h * 0.36f))
                drawCircle(tint, w * 0.11f, Offset(w * 0.45f, h * 0.66f))
            }

            SettingsCategory.Personalization -> {
                // Figma Icon_Personalization: Outer circle + diagonal control/slider
                drawCircle(tint, w * 0.40f, Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
                line(Offset(w * 0.30f, h * 0.70f), Offset(w * 0.70f, h * 0.30f))
                drawCircle(tint, stroke * 1.5f, Offset(w * 0.42f, h * 0.58f))
            }

            SettingsCategory.LyricsAndSystem -> {
                // Figma Icon_LyricsSystem: Speech bubble with two lines
                val path = Path().apply {
                    moveTo(w * 0.18f, h * 0.22f)
                    lineTo(w * 0.82f, h * 0.22f)
                    lineTo(w * 0.82f, h * 0.68f)
                    lineTo(w * 0.58f, h * 0.68f)
                    lineTo(w * 0.46f, h * 0.82f)
                    lineTo(w * 0.42f, h * 0.68f)
                    lineTo(w * 0.18f, h * 0.68f)
                    close()
                }
                drawPath(path, tint, style = Stroke(stroke, cap = StrokeCap.Round))
                line(Offset(w * 0.32f, h * 0.40f), Offset(w * 0.68f, h * 0.40f))
                line(Offset(w * 0.32f, h * 0.52f), Offset(w * 0.56f, h * 0.52f))
            }

            SettingsCategory.AccountAndPrivacy -> {
                // Figma Icon_AccountPrivacy: Avatar (head circle + shoulder arc)
                drawCircle(tint, w * 0.17f, Offset(w * 0.5f, h * 0.32f), style = Stroke(stroke))
                drawArc(
                    color = tint,
                    startAngle = 195f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = Offset(w * 0.20f, h * 0.48f),
                    size = androidx.compose.ui.geometry.Size(w * 0.60f, h * 0.42f),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }

            SettingsCategory.About -> {
                // Figma Icon_About: Info circle (circle + dot + line)
                drawCircle(tint, w * 0.40f, Offset(w * 0.5f, h * 0.5f), style = Stroke(stroke))
                drawCircle(tint, stroke * 0.8f, Offset(w * 0.5f, h * 0.33f))
                line(Offset(w * 0.5f, h * 0.45f), Offset(w * 0.5f, h * 0.68f))
            }
        }
    }
}
