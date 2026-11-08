package com.wenking.samoyedmusic.feature.player

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KaraokeRenderingContractTest {
    @Test fun interpolatorAdvancesSmoothlyBetween350msMedia3Snapshots() {
        val clock = KaraokeTimeInterpolator()
        clock.reconcile(1_000L, true, 100_000_000L)
        assertEquals(1_016L, clock.positionAt(116_000_000L))
        assertEquals(1_349L, clock.positionAt(449_000_000L))
        clock.reconcile(1_350L, true, 450_000_000L)
        assertEquals(1_375L, clock.positionAt(475_000_000L))
    }

    @Test fun pauseFreezesAndLargeSeekSnapsWithoutReplayingOldWordAnimation() {
        val clock = KaraokeTimeInterpolator()
        clock.reconcile(1_000L, true, 0L)
        assertEquals(1_200L, clock.positionAt(200_000_000L))
        clock.reconcile(1_200L, false, 200_000_000L)
        assertEquals(1_200L, clock.positionAt(900_000_000L))
        clock.reconcile(35_000L, false, 1_000_000_000L)
        assertEquals(35_000L, clock.positionAt(4_000_000_000L))
        clock.reconcile(35_000L, true, 4_000_000_000L)
        assertEquals(35_075L, clock.positionAt(4_075_000_000L))
        clock.reconcile(5_000L, true, 4_080_000_000L)
        assertEquals(5_000L, clock.positionAt(4_080_000_000L))
    }

    @Test fun wordSegmentsRetainWholeLineAndProgressWithinToken() {
        val words = listOf(
            TimedLyricWord("If you ever ", 0L, 800L),
            TimedLyricWord("lost a life before this ", 800L, 1_600L),
            TimedLyricWord("for yours", 2_400L, 800L),
        )
        val segments = karaokeSegments(words)
        assertEquals(3, segments.size)
        assertEquals(0, segments[0].start)
        assertEquals(words.sumOf { it.text.length }, segments.last().end)
        assertEquals(0f, karaokeSegmentFraction(900L, 1_000L, segments[0]))
        assertEquals(.5f, karaokeSegmentFraction(1_400L, 1_000L, segments[0]))
        assertEquals(1f, karaokeSegmentFraction(1_800L, 1_000L, segments[0]))
        assertEquals(.25f, karaokeSegmentFraction(2_200L, 1_000L, segments[1]))
    }

    @Test fun nativeAndAppleUseOneStableTextLayoutAndDrawOnlyClock() {
        val root = "src/main/java/com/wenking/samoyedmusic/feature/player/"
        val native = File(root + "ImmersiveLyricsScreen.kt").readText()
        val apple = File(root + "apple/ApplePadLyrics.kt").readText()
        val stable = File(root + "StableKaraokeText.kt").readText()
        assertTrue(native.contains("StableKaraokeText("))
        assertTrue(apple.contains("StableKaraokeText("))
        assertTrue(stable.contains("drawWithCache"))
        assertTrue(stable.contains("val timeMs = framePosition.value"))
        assertTrue(stable.contains("onTextLayout"))
        assertFalse(apple.substringAfter("fun AppleWordByWordText(")
            .substringBefore("fun AppleTimedLyricRow(").contains("for (word in words)"))
    }
}
