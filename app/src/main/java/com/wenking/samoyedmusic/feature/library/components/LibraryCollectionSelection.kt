package com.wenking.samoyedmusic.feature.library.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.design.LocalMiniPlayerClearance
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpDimensions
import com.wenking.samoyedmusic.core.design.KcpGlassSurface
import com.wenking.samoyedmusic.core.design.KcpRadii
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme

@Composable
fun LibraryCollectionBackHandler(
    searchActive: Boolean,
    selectionActive: Boolean,
    onCancelSearch: () -> Unit,
    onExitSelection: () -> Unit,
) {
    BackHandler(enabled = searchActive || selectionActive) {
        when (resolveCollectionBackAction(searchActive, selectionActive)) {
            CollectionBackAction.CancelSearch -> onCancelSearch()
            CollectionBackAction.ExitSelection -> onExitSelection()
            CollectionBackAction.NavigateBack -> Unit
        }
    }
}

/**
 * High-fidelity floating selection header conforming to Figma node 541:4846.
 * Features translucent Milky Glass surface, subtle cyan border, balanced alignment,
 * and 48dp minimum touch targets for "全选" / "取消全选" and "完成" actions.
 */
@Composable
fun LibrarySelectionHeader(
    selectedCount: Int,
    allSelected: Boolean,
    onToggleAll: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KcpGlassSurface(
        level = GlassLevel.Level2,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 10.dp,
                shape = RoundedCornerShape(16.dp),
                ambientColor = Color(0x140F2947),
                spotColor = Color(0x1A33BFFA),
            )
            .border(1.dp, Color(0xE6D1E8F7), RoundedCornerShape(16.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(LibraryDensity.toolbarHeight)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SelectionHeaderButton(
                label = if (allSelected) "取消全选" else "全选",
                onClick = onToggleAll,
            )
            Text(
                text = "已选 $selectedCount 项",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = Color(0xFF121A29),
            )
            SelectionHeaderButton(label = "完成", onClick = onDone)
        }
    }
}

@Composable
private fun SelectionHeaderButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(KcpDimensions.minimumTouchTarget)
            .clip(RoundedCornerShape(KcpRadii.pill))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = label
            }
            .padding(horizontal = KcpSpacing.md),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = Color(0xFF1E94EB),
        )
    }
}

/**
 * High-fidelity floating batch action bar conforming to Figma node 541:4849.
 * Centered glass pill with subtle cyan rim, vertical dividers, and clear
 * enabled/disabled/destructive states. Follows production policy strictly.
 */
@Composable
fun LibrarySelectionActionBar(
    policy: CollectionSelectionActionPolicy,
    selectedCount: Int,
    onAction: (CollectionSelectionActionId) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxWidth().padding(bottom = LocalMiniPlayerClearance.current),
        contentAlignment = Alignment.Center,
    ) {
        KcpGlassSurface(
            level = GlassLevel.Level2,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .widthIn(min = 360.dp, max = 560.dp)
                .fillMaxWidth(0.92f)
                .shadow(
                    elevation = 14.dp,
                    shape = RoundedCornerShape(24.dp),
                    ambientColor = Color(0x1F0F2440),
                    spotColor = Color(0x1A0F2440),
                )
                .border(1.dp, Color(0xD9CAE5FF), RoundedCornerShape(24.dp)),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                policy.actions.forEachIndexed { index, action ->
                    if (index > 0) {
                        VerticalDivider(
                            modifier = Modifier
                                .height(20.dp)
                                .padding(horizontal = 2.dp),
                            color = Color(0x99D3E5F7),
                            thickness = 1.dp,
                        )
                    }
                    val enabled = action.isEnabled(selectedCount)
                    val interaction = if (enabled) {
                        Modifier.clickable(role = Role.Button) { onAction(action.id) }
                    } else {
                        Modifier
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .then(interaction)
                            .alpha(if (enabled) 1f else .38f)
                            .semantics {
                                role = Role.Button
                                contentDescription = action.label
                                if (!enabled) disabled()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = action.label,
                            modifier = Modifier.padding(horizontal = KcpSpacing.xs),
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            color = when {
                                !enabled -> Color(0xFF94A3B8)
                                action.destructive -> Color(0xFFD94B55)
                                else -> Color(0xFF0D1A33)
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/**
 * High-fidelity selection indicator conforming to Figma G03 Manage row controls:
 * - Selected: 24dp bright cyan-blue filled circle (Color(0xFF00A8FF)) with crisp white checkmark
 * - Unselected: 24dp white-filled translucent bubble (Color(0xE6FFFFFF)) with 1.5dp icy border (Color(0xE6C7D9EB))
 */
@Composable
internal fun LibrarySelectionMark(
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    val progress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(135),
        label = "selectionCheck",
    )
    val fill by animateColorAsState(
        targetValue = if (selected) Color(0xFF00A8FF) else Color(0xE6FFFFFF),
        animationSpec = tween(135),
        label = "selectionFill",
    )
    val border by animateColorAsState(
        targetValue = if (selected) Color.Transparent else Color(0xE6C7D9EB),
        animationSpec = tween(135),
        label = "selectionBorder",
    )

    Canvas(modifier.size(24.dp).graphicsLayer {
        scaleX = .96f + .04f * progress
        scaleY = .96f + .04f * progress
    }) {
        drawCircle(fill)
        if (border.alpha > 0f) drawCircle(border, style = Stroke(width = 1.5.dp.toPx()))
        if (progress > 0f) {
            // Drawing follows the immediate selected state; only the visual opacity animates.
            drawLine(
                color = Color.White.copy(alpha = progress),
                start = Offset(size.width * .27f, size.height * .52f),
                end = Offset(size.width * .44f, size.height * .68f),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                color = Color.White.copy(alpha = progress),
                start = Offset(size.width * .44f, size.height * .68f),
                end = Offset(size.width * .75f, size.height * .34f),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// PREVIEWS (Labeled PREVIEW-ONLY per Handoff Contract)
// ---------------------------------------------------------------------------

@Preview(name = "PREVIEW-ONLY: I01 Manage Header (2 Selected)", showBackground = true)
@Composable
fun PreviewI01ManageHeaderTwoSelected() {
    Box(Modifier.padding(16.dp)) {
        LibrarySelectionHeader(
            selectedCount = 2,
            allSelected = false,
            onToggleAll = {},
            onDone = {},
        )
    }
}

/** Preview-only: do not make the unverified Favorites batch-write action clickable. */
private fun previewI01FavoritesSelectionPolicy() = CollectionSelectionPolicies.favorites.copy(
    actions = CollectionSelectionPolicies.favorites.actions.map { action ->
        if (action.id == CollectionSelectionActionId.RemoveFavorite) {
            action.copy(available = false)
        } else {
            action
        }
    },
)

@Preview(name = "PREVIEW-ONLY: I01 Manage Action Bar (4 Actions - 2 Selected)", showBackground = true)
@Composable
fun PreviewI01ManageActionBarTwoSelected() {
    // Preview reflects the current real policy: Pad bulk RemoveFavorite is unavailable.
    val policy = previewI01FavoritesSelectionPolicy()
    Box(Modifier.padding(16.dp)) {
        LibrarySelectionActionBar(
            policy = policy,
            selectedCount = 2,
            onAction = {},
        )
    }
}

@Preview(name = "PREVIEW-ONLY: I01 Manage Action Bar (Zero Selected - Disabled)", showBackground = true)
@Composable
fun PreviewI01ManageActionBarZeroSelected() {
    // Preview reflects the current real policy: Pad bulk RemoveFavorite is unavailable.
    val policy = previewI01FavoritesSelectionPolicy()
    Box(Modifier.padding(16.dp)) {
        LibrarySelectionActionBar(
            policy = policy,
            selectedCount = 0,
            onAction = {},
        )
    }
}

@Preview(name = "PREVIEW-ONLY: I01 Selection Mark Comparison (Selected vs Unselected)", showBackground = true)
@Composable
fun PreviewI01SelectionMarks() {
    Row(
        modifier = Modifier.padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LibrarySelectionMark(selected = true)
        LibrarySelectionMark(selected = false)
    }
}
