package com.wenking.samoyedmusic.feature.player

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLyricsRootNotificationContractTest {
    @Test
    fun playbackSnapshotKeysLyricsNotificationOnQualifiedPlaybackAuthority() {
        val publisher = File("src/main/java/com/wenking/samoyedmusic/playback/oem/MultiOemLyricsPublisher.kt").readText()
        val playerLyrics = File("src/main/java/com/wenking/samoyedmusic/feature/player/PlayerLyrics.kt").readText()
        val service = File("src/main/java/com/wenking/samoyedmusic/playback/PlaybackService.kt").readText()

        // Service -> publisher playback snapshot -> qualified lyrics identity.
        assertTrue(service.contains("MultiOemLyricsPublisher("))
        assertTrue(publisher.contains("playerLyrics.acceptCurrentPlayback(next)"))
        assertTrue(publisher.contains("val occurrenceChanged = currentEntry?.occurrenceId != next?.occurrenceId"))
        assertTrue(publisher.contains("if (next == null) SuperLyricV4Publisher.clear()"))
        assertTrue(playerLyrics.contains("entry?.qualifiedLyricsNotificationIdentity()"))
        assertTrue(playerLyrics.contains("currentQualifiedLyricsIdentity == qualifiedIdentity"))
        assertTrue(playerLyrics.contains("requestJob?.cancel()"))
        assertFalse(publisher.contains("playerLyrics.acceptCurrentSong("))
    }
}
