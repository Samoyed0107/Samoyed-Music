package com.wenking.samoyedmusic.feature.video

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KcpSpacing
import com.wenking.samoyedmusic.core.design.KcpTheme
import com.wenking.samoyedmusic.feature.library.components.LibraryIcon
import com.wenking.samoyedmusic.feature.library.components.LibraryIconGraphic

/**
 * Frosted Glass Center Play/Pause Button matching Figma V02 (Node 469:4583).
 */
@Composable
internal fun VideoGlassCenterPlayPauseButton(
    userPlayIntent: Boolean,
    transportEnabled: Boolean,
    onPlayPause: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val buttonShape = CircleShape
    Box(
        modifier = modifier
            .size(76.dp)
            .shadow(
                elevation = 6.dp,
                shape = buttonShape,
                spotColor = Color(0x33000000),
                ambientColor = Color(0x1F000000),
            )
            .clip(buttonShape)
            .background(Color(0x33FFFFFF)) // Figma #FFFFFF2E frosted glass
            .border(1.dp, Color(0x61FFFFFF), buttonShape) // Figma #FFFFFF61
            .clickable(
                enabled = transportEnabled,
                role = Role.Button,
                onClick = onPlayPause,
            )
            .semantics {
                role = Role.Button
                contentDescription = if (userPlayIntent) "暂停视频" else "播放视频"
            },
        contentAlignment = Alignment.Center,
    ) {
        LibraryIcon(
            graphic = if (userPlayIntent) LibraryIconGraphic.Pause else LibraryIconGraphic.Play,
            tint = Color.White.copy(alpha = if (transportEnabled) 0.95f else 0.45f),
            modifier = Modifier.size(36.dp),
        )
    }
}

/**
 * Polished Video Action Pill matching Figma V01 (Node 356:3589 / 356:3591).
 */
@Composable
internal fun VideoMetadataPillAction(
    label: String,
    contentDescription: String,
    graphic: LibraryIconGraphic,
    onClick: () -> Unit,
    enabled: Boolean = true,
    emphasized: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val pillShape = RoundedCornerShape(999.dp)
    val background = when {
        emphasized -> Color(0xFFE8F2FE) // Figma #E8F2FE
        else -> Color.White.copy(alpha = 0.90f)
    }
    val borderStroke = when {
        emphasized -> BorderStroke(1.dp, Color(0x400385C7))
        else -> BorderStroke(1.dp, Color(0xFFE2E8F0)) // Figma #E2E8F0
    }
    val foreground = when {
        !enabled -> Color(0xFF94A3B8).copy(alpha = 0.6f)
        emphasized -> Color(0xFF0385C7)
        else -> Color(0xFF1E293B)
    }

    Surface(
        shape = pillShape,
        color = background,
        border = borderStroke,
        modifier = modifier
            .height(48.dp)
            .clip(pillShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                role = Role.Button
                this.contentDescription = contentDescription
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LibraryIcon(graphic, foreground, Modifier.size(20.dp))
            Text(
                text = label,
                color = foreground,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
