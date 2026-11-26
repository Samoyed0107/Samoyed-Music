package com.wenking.samoyedmusic.feature.songaction

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wenking.samoyedmusic.core.design.MilkyPopoverDefaults
import com.wenking.samoyedmusic.core.design.MilkyPopoverDivider
import com.wenking.samoyedmusic.core.design.MilkyRaisedPopoverCard

private fun favoriteHeartTint(
    isFavorite: Boolean?,
    enabled: Boolean,
): Color = when {
    isFavorite == true && enabled -> Color(0xFFFF4D67)
    isFavorite == true && !enabled -> Color(0x66FF4D67)
    isFavorite == false && enabled -> Color(0xD9141E2E)
    else -> Color(0x59141E2E)
}

/**
 * I01's heart receives real account-scoped membership from SongAction. Unknown state remains
 * neutral and disabled; pending membership keeps the desired shape but cannot be clicked.
 */
/**
 * High-fidelity icon-only Favorite heart action row conforming to I01 specification.
 * Textual label is removed entirely; displays one clickable heart only.
 * Hollow when OFF, bright filled when ON. Accessibility retains spoken label.
 */
@Composable
fun I01SongActionFavoriteRow(
    action: SongAction,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isFavorite: Boolean? = null,
) {
    val enabled = action.enabled && isFavorite != null
    val effectiveColor = favoriteHeartTint(isFavorite = isFavorite, enabled = enabled)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = MilkyPopoverDefaults.MinimumRowHeight)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = action.label
                if (!enabled) disabled()
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.size(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            SongActionHeartIcon(
                filled = isFavorite == true,
                tint = effectiveColor,
                modifier = Modifier.size(20.dp),
            )
        }
        // User explicit override: textual label removed entirely.
        // Row provides full 48dp minimum touch target area.
    }
}

/**
 * Compact 48dp accessible Favorite heart button for Pad floating popover top-right split slot.
 */
@Composable
fun I01PadCompactFavoriteButton(
    action: SongAction,
    onClick: () -> Unit,
    isFavorite: Boolean?,
    modifier: Modifier = Modifier,
) {
    val enabled = action.enabled && isFavorite != null
    val effectiveColor = favoriteHeartTint(isFavorite = isFavorite, enabled = enabled)

    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = action.label
                if (!enabled) disabled()
            },
        contentAlignment = Alignment.Center,
    ) {
        SongActionHeartIcon(
            filled = isFavorite == true,
            tint = effectiveColor,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * High-fidelity I01 Popover Surface container matching Figma node 1049:5616.
 */
@Composable
fun I01SongMoreMenuSurface(
    actions: List<SongAction>,
    onAction: (SongAction) -> Unit,
    modifier: Modifier = Modifier,
    favoriteState: Boolean? = null,
) {
    MilkyRaisedPopoverCard(
        modifier = modifier.widthIn(min = 288.dp, max = 312.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
        ) {
            actions.forEachIndexed { index, action ->
                if (index > 0 && actions[index - 1].group != action.group) {
                    MilkyPopoverDivider(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                if (action.id == SongActionId.Favorite) {
                    I01SongActionFavoriteRow(
                        action = action,
                        onClick = { onAction(action) },
                        isFavorite = favoriteState ?: action.favoriteHeartIsFilledOrNull(),
                    )
                } else {
                    I01StandardActionRow(
                        action = action,
                        onClick = { onAction(action) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun I01StandardActionRow(
    action: SongAction,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val iconTint = when {
        !action.enabled -> MilkyPopoverDefaults.TextDisabled
        action.destructive -> MilkyPopoverDefaults.DestructiveColor
        else -> MilkyPopoverDefaults.TextPrimary.copy(alpha = 0.85f)
    }
    val labelColor = when {
        !action.enabled -> MilkyPopoverDefaults.TextDisabled
        action.destructive -> MilkyPopoverDefaults.DestructiveColor
        else -> MilkyPopoverDefaults.TextPrimary
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = MilkyPopoverDefaults.MinimumRowHeight)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = action.enabled, role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = action.label
                if (!action.enabled) disabled()
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier.size(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            SongActionVectorIcon(
                actionId = action.id,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = action.label,
                softWrap = true,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = labelColor,
            )
            action.supportingText?.let { supportingText ->
                Text(
                    text = supportingText,
                    softWrap = true,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = MilkyPopoverDefaults.TextSecondary,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// PREVIEWS (Labeled PREVIEW-ONLY per Handoff Contract)
// ---------------------------------------------------------------------------

@Preview(name = "PREVIEW-ONLY: I01 Song More - 6 Actions Heart OFF (Figma 1049:5616)", showBackground = true)
@Composable
fun PreviewI01SongMoreSixActionsHeartOff() {
    val sampleActions = listOf(
        SongAction(id = SongActionId.PlayNext, label = "下一首播放", group = SongActionGroup.Playback),
        SongAction(id = SongActionId.Favorite, label = "收藏", group = SongActionGroup.PersonalLibrary),
        SongAction(id = SongActionId.AddToPlaylist, label = "添加到歌单", group = SongActionGroup.PersonalLibrary),
        SongAction(id = SongActionId.Download, label = "下载", group = SongActionGroup.PersonalLibrary),
        SongAction(id = SongActionId.Share, label = "分享", group = SongActionGroup.ExternalInformation),
        SongAction(id = SongActionId.SongInfo, label = "歌曲信息", group = SongActionGroup.ExternalInformation),
    )
    Box(Modifier.padding(24.dp)) {
        I01SongMoreMenuSurface(
            actions = sampleActions,
            onAction = {},
            favoriteState = false, // Heart OFF
        )
    }
}

@Preview(name = "PREVIEW-ONLY: I01 Song More - 4 Actions Heart ON", showBackground = true)
@Composable
fun PreviewI01SongMoreFourActionsHeartOn() {
    val sampleActions = listOf(
        SongAction(id = SongActionId.PlayNext, label = "下一首播放", group = SongActionGroup.Playback),
        SongAction(id = SongActionId.Favorite, label = "取消收藏", group = SongActionGroup.PersonalLibrary),
        SongAction(id = SongActionId.AddToPlaylist, label = "添加到歌单", group = SongActionGroup.PersonalLibrary),
        SongAction(id = SongActionId.SongInfo, label = "歌曲信息", group = SongActionGroup.ExternalInformation),
    )
    Box(Modifier.padding(24.dp)) {
        I01SongMoreMenuSurface(
            actions = sampleActions,
            onAction = {},
            favoriteState = true, // Heart ON
        )
    }
}

@Preview(name = "PREVIEW-ONLY: I01 Favorite Heart OFF State", showBackground = true)
@Composable
fun PreviewI01FavoriteHeartOff() {
    val action = SongAction(id = SongActionId.Favorite, label = "收藏", group = SongActionGroup.PersonalLibrary)
    Box(Modifier.padding(16.dp).width(320.dp)) {
        I01SongActionFavoriteRow(action = action, onClick = {}, isFavorite = false)
    }
}

@Preview(name = "PREVIEW-ONLY: I01 Favorite Heart ON State", showBackground = true)
@Composable
fun PreviewI01FavoriteHeartOn() {
    val action = SongAction(id = SongActionId.Favorite, label = "取消收藏", group = SongActionGroup.PersonalLibrary)
    Box(Modifier.padding(16.dp).width(320.dp)) {
        I01SongActionFavoriteRow(action = action, onClick = {}, isFavorite = true)
    }
}
