package com.kugouconcept.pad.feature.entitydetail

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kugouconcept.pad.core.design.*
import com.kugouconcept.pad.feature.library.components.*

@Composable
internal fun DetailAtmosphere(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        drawCircle(Color(0xFFB8DDFF).copy(alpha = .20f), size.minDimension * .58f, Offset(size.width * .18f, size.height * .18f))
        drawCircle(Color(0xFFD8D4FF).copy(alpha = .14f), size.minDimension * .48f, Offset(size.width * .82f, size.height * .18f))
        repeat(4) { index ->
            val y = size.height * (.18f + index * .045f)
            drawLine(Color.White.copy(alpha = .34f - index * .05f), Offset(0f, y), Offset(size.width, y + size.height * .08f), 3.dp.toPx())
        }
    }
}

@Composable
internal fun EntityArtwork(
    identity: String,
    label: String,
    size: Dp,
    circle: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val palettes = listOf(
        listOf(Color(0xFF152A42), Color(0xFF688FB1), Color(0xFFD2A58F)),
        listOf(Color(0xFF9ECDE5), Color(0xFFE7D7C4), Color(0xFF6087A4)),
        listOf(Color(0xFF3F526B), Color(0xFF9BAFC4), Color(0xFFE7C6B6)),
        listOf(Color(0xFF6C4D56), Color(0xFFB98B7E), Color(0xFFE6C9B4)),
    )
    val colors = palettes[(identity.hashCode() and Int.MAX_VALUE) % palettes.size]
    val shape = if (circle) CircleShape else RoundedCornerShape(KcpRadii.lg)
    Box(
        modifier.size(size).clip(shape).background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Color.White.copy(alpha = .22f), this.size.minDimension * .28f, Offset(this.size.width * .68f, this.size.height * .28f))
            drawCircle(Color(0xFF122237).copy(alpha = .35f), this.size.minDimension * .24f, Offset(this.size.width * .45f, this.size.height * .62f))
        }
        Text(label.take(1), style = MaterialTheme.typography.displaySmall, color = Color.White.copy(alpha = .82f), fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun DetailAction(
    label: String,
    graphic: LibraryIconGraphic,
    onClick: () -> Unit,
    emphasized: Boolean = false,
) {
    Row(
        Modifier.height(48.dp).clip(RoundedCornerShape(KcpRadii.md))
            .background(if (emphasized) KcpTheme.colors.accentSoft else KcpTheme.colors.glassStrong.copy(alpha = .75f))
            .border(1.dp, if (emphasized) KcpTheme.colors.accent.copy(alpha = .20f) else KcpTheme.colors.glassBorder, RoundedCornerShape(KcpRadii.md))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = KcpSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(KcpSpacing.xs),
    ) {
        LibraryIcon(graphic, if (emphasized) KcpTheme.colors.accent else KcpTheme.colors.textPrimary, Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = if (emphasized) KcpTheme.colors.accent else KcpTheme.colors.textPrimary, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun DetailNotice(text: String?) {
    if (text != null) Text(text, style = MaterialTheme.typography.labelLarge, color = KcpTheme.colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun DetailSongTableHeader(showAlbum: Boolean = true) {
    LibrarySongTableHeader {
        LibraryTableHeaderCell("#", Modifier.width(LibraryDensity.indexColumnWidth))
        LibraryTableHeaderCell("歌曲", Modifier.weight(2.2f))
        LibraryTableHeaderCell("歌手", Modifier.weight(1.2f))
        if (showAlbum) LibraryTableHeaderCell("专辑", Modifier.weight(1.5f))
        LibraryTableHeaderCell("时长", Modifier.weight(.72f))
        LibraryTableHeaderCell("操作", Modifier.width(LibraryDensity.actionsColumnWidth))
    }
}
