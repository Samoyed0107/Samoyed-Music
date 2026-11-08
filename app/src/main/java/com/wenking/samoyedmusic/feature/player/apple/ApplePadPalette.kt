package com.wenking.samoyedmusic.feature.player.apple

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.wenking.samoyedmusic.playback.PlaybackPresentation

/**
 * Apple Music style palette contract.
 *
 * Provides visual color seeds for the multi-stop background gradient and ambient glow layers.
 * Real-time bitmap extraction is owned by WebCodex; Gemini provides the visual presentation contract
 * and safe fallback palettes.
 */
@Immutable
data class ApplePalette(
    val backgroundStops: List<Pair<Float, Color>>,
    val glowDepth: Color,
    val glowSunset: Color,
    val glowCool: Color,
) {
    companion object {
        /** Exact Figma 1297:6530 Take Me Hand reference palette */
        val Default = ApplePalette(
            backgroundStops = listOf(
                0.00f to Color(0xFF4B5872),
                0.30f to Color(0xFF684B5E),
                0.65f to Color(0xFF382C3E),
                1.00f to Color(0xFF1F1926),
            ),
            glowDepth = Color(0xFF8E577F),
            glowSunset = Color(0xFFD98296),
            glowCool = Color(0xFF6888B5),
        )

        val SunsetAmber = ApplePalette(
            backgroundStops = listOf(
                0.00f to Color(0xFF5E4534),
                0.30f to Color(0xFF7A4D43),
                0.65f to Color(0xFF3E2728),
                1.00f to Color(0xFF241618),
            ),
            glowDepth = Color(0xFF9E5C48),
            glowSunset = Color(0xFFE58C6B),
            glowCool = Color(0xFF7A859E),
        )

        val OceanCyan = ApplePalette(
            backgroundStops = listOf(
                0.00f to Color(0xFF325268),
                0.30f to Color(0xFF2C636B),
                0.65f to Color(0xFF1F3842),
                1.00f to Color(0xFF132228),
            ),
            glowDepth = Color(0xFF3F7F8C),
            glowSunset = Color(0xFF57B8BF),
            glowCool = Color(0xFF5078A6),
        )

        val VioletIndigo = ApplePalette(
            backgroundStops = listOf(
                0.00f to Color(0xFF423B68),
                0.30f to Color(0xFF56396E),
                0.65f to Color(0xFF2B203E),
                1.00f to Color(0xFF191326),
            ),
            glowDepth = Color(0xFF7A4A94),
            glowSunset = Color(0xFFC070C8),
            glowCool = Color(0xFF5E6CA8),
        )

        val ForestTeal = ApplePalette(
            backgroundStops = listOf(
                0.00f to Color(0xFF345244),
                0.30f to Color(0xFF2E6347),
                0.65f to Color(0xFF203B2B),
                1.00f to Color(0xFF132319),
            ),
            glowDepth = Color(0xFF488A62),
            glowSunset = Color(0xFF76C48B),
            glowCool = Color(0xFF487A8C),
        )

        val AvailablePalettes = listOf(Default, SunsetAmber, OceanCyan, VioletIndigo, ForestTeal)
    }
}

fun applePaletteFor(song: PlaybackPresentation?): ApplePalette {
    if (song == null) return ApplePalette.Default
    val index = (song.artworkSeed.hashCode() and Int.MAX_VALUE) % ApplePalette.AvailablePalettes.size
    return ApplePalette.AvailablePalettes[index]
}
