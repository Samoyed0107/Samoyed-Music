package com.wenking.samoyedmusic.feature.library.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality

@Composable
private fun PreviewSongArtwork(
    label: String,
    colors: List<Color>,
    size: Dp = 48.dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(8.dp))
            .background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.take(1),
            style = MaterialTheme.typography.titleMedium,
            color = Color.White.copy(alpha = 0.92f),
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun PreviewPhoneSongRowShowcase(
    modifier: Modifier = Modifier,
    selectionMode: Boolean = false,
) {
    val palettes = listOf(
        listOf(Color(0xFF8CC8E8), Color(0xFFF3C6B8)),
        listOf(Color(0xFF4F82A6), Color(0xFF1D3557)),
        listOf(Color(0xFF91B8D6), Color(0xFFE7D3C5)),
        listOf(Color(0xFF2D3A4A), Color(0xFF5C7088)),
        listOf(Color(0xFFE07A5F), Color(0xFFF2CC8F)),
        listOf(Color(0xFF6D597A), Color(0xFFB56576)),
        listOf(Color(0xFF3D5A80), Color(0xFF98C1D9)),
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFFF8FCFF))
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        LibrarySongRow(
            rowNumber = 1,
            title = "Sample Playing Track",
            isCurrentSong = true,
            isPlaying = true,
            onRowPlayback = {},
            onOverflow = {},
            presentation = LibrarySongRowPresentation.PhoneCompact,
            selection = if (selectionMode) LibrarySongRowSelection(selected = true, onToggle = {}) else null,
            compactDisplay = CanonicalSongRowDisplay(
                artist = "Sample Electronic Artist",
                highestKnownQuality = AudioQuality.SuperQuality,
                vipLabel = "VIP",
                durationLabel = "04:12",
            ),
            artwork = { PreviewSongArtwork("S", palettes[0]) },
        )
        LibrarySongRow(
            rowNumber = 2,
            title = "这是一段非常非常长的中文歌曲标题用于验证360dp窄屏与高字体缩放下的真实可用宽度不会因为徽章挤压而变成零宽度省略号",
            isCurrentSong = false,
            isPlaying = false,
            onRowPlayback = {},
            onOverflow = {},
            presentation = LibrarySongRowPresentation.PhoneCompact,
            selection = if (selectionMode) LibrarySongRowSelection(selected = false, onToggle = {}) else null,
            compactDisplay = CanonicalSongRowDisplay(
                artist = "这是一个非常非常长的合作歌手名称组合用于测试先截断歌手再保留徽章",
                highestKnownQuality = AudioQuality.HiRes,
                vipLabel = "VIP",
                durationLabel = "05:08",
            ),
            artwork = { PreviewSongArtwork("中", palettes[1]) },
        )
        LibrarySongRow(
            rowNumber = 3,
            title = "An Extraordinarily Long Latin Song Title To Verify Single Line Ellipsis And Clean Title Width Allocation",
            isCurrentSong = false,
            isPlaying = false,
            onRowPlayback = {},
            onOverflow = {},
            presentation = LibrarySongRowPresentation.PhoneCompact,
            selection = if (selectionMode) LibrarySongRowSelection(selected = false, onToggle = {}) else null,
            compactDisplay = CanonicalSongRowDisplay(
                artist = "Very Long Featured International Ensemble With Orchestra & Choir",
                highestKnownQuality = AudioQuality.HighQuality,
                vipLabel = null,
                durationLabel = "03:49",
            ),
            artwork = { PreviewSongArtwork("A", palettes[2]) },
        )
        LibrarySongRow(
            rowNumber = 4,
            title = "Unknown Quality No VIP Track",
            isCurrentSong = false,
            isPlaying = false,
            onRowPlayback = {},
            onOverflow = {},
            presentation = LibrarySongRowPresentation.PhoneCompact,
            selection = if (selectionMode) LibrarySongRowSelection(selected = false, onToggle = {}) else null,
            compactDisplay = CanonicalSongRowDisplay(
                artist = "Independent Artist",
                highestKnownQuality = AudioQuality.Unknown,
                vipLabel = null,
                durationLabel = "03:20",
            ),
            artwork = { PreviewSongArtwork("U", palettes[3]) },
        )
        LibrarySongRow(
            rowNumber = 5,
            title = "Playback Disabled Track",
            isCurrentSong = false,
            isPlaying = false,
            playbackEnabled = false,
            onRowPlayback = {},
            onOverflow = {},
            presentation = LibrarySongRowPresentation.PhoneCompact,
            selection = if (selectionMode) LibrarySongRowSelection(selected = false, onToggle = {}) else null,
            compactDisplay = CanonicalSongRowDisplay(
                artist = "Unavailable Source Artist",
                highestKnownQuality = AudioQuality.SuperQuality,
                vipLabel = null,
                durationLabel = "04:01",
            ),
            artwork = { PreviewSongArtwork("D", palettes[4]) },
        )
        LibrarySongRow(
            rowNumber = 6,
            title = "No Overflow Available Track",
            isCurrentSong = false,
            isPlaying = false,
            onRowPlayback = {},
            onOverflow = null,
            presentation = LibrarySongRowPresentation.PhoneCompact,
            selection = if (selectionMode) LibrarySongRowSelection(selected = false, onToggle = {}) else null,
            compactDisplay = CanonicalSongRowDisplay(
                artist = "Read-Only Catalog Artist",
                highestKnownQuality = AudioQuality.HiRes,
                vipLabel = "VIP",
                durationLabel = "02:58",
            ),
            artwork = { PreviewSongArtwork("N", palettes[5]) },
        )
        LibrarySongRow(
            rowNumber = 7,
            title = "Missing Artist Track",
            isCurrentSong = false,
            isPlaying = false,
            onRowPlayback = {},
            onOverflow = {},
            presentation = LibrarySongRowPresentation.PhoneCompact,
            selection = if (selectionMode) LibrarySongRowSelection(selected = false, onToggle = {}) else null,
            compactDisplay = CanonicalSongRowDisplay(
                artist = null,
                highestKnownQuality = AudioQuality.Unknown,
                vipLabel = null,
                durationLabel = null,
            ),
            artwork = { PreviewSongArtwork("M", palettes[6]) },
        )
    }
}

@Preview(name = "PREVIEW-ONLY: Song Row Phone 393dp (1.0x)", widthDp = 393, showBackground = true)
@Composable
fun PreviewPhoneSongRow393dp() {
    KugouConceptTheme {
        PreviewPhoneSongRowShowcase()
    }
}

@Preview(name = "PREVIEW-ONLY: Song Row Phone 360dp (1.0x)", widthDp = 360, showBackground = true)
@Composable
fun PreviewPhoneSongRow360dp() {
    KugouConceptTheme {
        PreviewPhoneSongRowShowcase()
    }
}

@Preview(name = "PREVIEW-ONLY: Song Row Phone 360dp (1.6x)", widthDp = 360, fontScale = 1.6f, showBackground = true)
@Composable
fun PreviewPhoneSongRow360dpLargeFont() {
    KugouConceptTheme {
        PreviewPhoneSongRowShowcase()
    }
}

@Preview(name = "PREVIEW-ONLY: Song Row Phone 411dp (1.3x)", widthDp = 411, fontScale = 1.3f, showBackground = true)
@Composable
fun PreviewPhoneSongRow411dpMediumFont() {
    KugouConceptTheme {
        PreviewPhoneSongRowShowcase()
    }
}

@Preview(name = "PREVIEW-ONLY: Song Row Phone 393dp Selection", widthDp = 393, showBackground = true)
@Composable
fun PreviewPhoneSongRowSelection() {
    KugouConceptTheme {
        PreviewPhoneSongRowShowcase(selectionMode = true)
    }
}

@Preview(name = "PREVIEW-ONLY: Song Row Pad Table 800dp", widthDp = 800, showBackground = true)
@Composable
fun PreviewPadSongRowTable() {
    KugouConceptTheme {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFFF8FCFF))
                .padding(horizontal = 24.dp),
        ) {
            LibrarySongRow(
                rowNumber = 1,
                title = "Sample Pad Table Track",
                isCurrentSong = true,
                isPlaying = true,
                onRowPlayback = {},
                onOverflow = {},
                onMv = {},
                presentation = LibrarySongRowPresentation.PadTable,
                compactDisplay = CanonicalSongRowDisplay(
                    artist = "Sample Artist",
                    highestKnownQuality = AudioQuality.HiRes,
                    vipLabel = "VIP",
                    durationLabel = "04:12",
                ),
                artwork = { PreviewSongArtwork("P", listOf(Color(0xFF8CC8E8), Color(0xFFF3C6B8)), size = 42.dp) },
            )
        }
    }
}
