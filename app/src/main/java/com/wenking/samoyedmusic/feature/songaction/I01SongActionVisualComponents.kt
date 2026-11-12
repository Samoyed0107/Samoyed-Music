package com.wenking.samoyedmusic.feature.songaction

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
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
import com.wenking.samoyedmusic.core.design.GlassLevel
import com.wenking.samoyedmusic.core.design.KcpGlassSurface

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
    val effectiveColor = when {
        !action.enabled || isFavorite == null -> Color(0x591F2E47)
        isFavorite -> Color(0xFFFF516C) // Genuinely filled favorite-red ON
        else -> Color(0xD91F2E47) // Dark navy hollow OFF
    }
    val glyph = when (isFavorite) {
        true -> "♥"
        else -> "♡"
    }

    val interactionModifier = if (enabled) {
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x59F0F9FF))
            .clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x2EF0F9FF))
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 3.dp)
            .then(interactionModifier)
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
            modifier = Modifier.size(28.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = glyph,
                fontSize = 18.sp,
                fontWeight = if (isFavorite == true) FontWeight.Bold else FontWeight.Medium,
                color = effectiveColor,
            )
        }
        // User explicit override: textual label removed entirely.
        // Row provides full 48dp minimum touch target area.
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
    KcpGlassSurface(
        level = GlassLevel.Level2,
        shape = RoundedCornerShape(20.dp),
        modifier = modifier
            .shadow(
                elevation = 16.dp,
                shape = RoundedCornerShape(20.dp),
                ambientColor = Color(0x1A142E52),
                spotColor = Color(0x1400A8FF),
            )
            .border(1.dp, Color(0xD9D1E6F7), RoundedCornerShape(20.dp))
            .widthIn(min = 280.dp, max = 340.dp),
    ) {
        Column(
            modifier = Modifier
                .width(320.dp)
                .padding(vertical = 14.dp, horizontal = 12.dp),
        ) {
            actions.forEachIndexed { index, action ->
                if (index > 0 && actions[index - 1].group != action.group) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        color = Color(0xD9DBEBF5),
                        thickness = 1.dp,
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
    val interactionModifier = if (action.enabled) {
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x59F0F9FF))
            .clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0x2EF0F9FF))
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 3.dp)
            .then(interactionModifier)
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
            modifier = Modifier.size(28.dp),
            contentAlignment = Alignment.Center,
        ) {
            val iconTint = if (action.enabled) Color(0xD91F2E47) else Color(0x591F2E47)
            Text(
                text = when (action.id) {
                    SongActionId.PlayNext -> "♪"
                    SongActionId.AddToPlaylist -> "✣"
                    SongActionId.Download, SongActionId.DownloadToLocal, SongActionId.CloudDownloadOriginal -> "⇩"
                    SongActionId.Share -> "↗"
                    SongActionId.SongInfo -> "ⓘ"
                    SongActionId.Quality -> "♫"
                    else -> "•"
                },
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
                color = iconTint,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = action.label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                ),
                color = when {
                    !action.enabled -> Color(0xFF64748B)
                    action.destructive -> Color(0xFFD94B55)
                    else -> Color(0xFF141F33)
                },
            )
            action.supportingText?.let { supportingText ->
                Text(
                    text = supportingText,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = Color(0xFF64748B),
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
