package com.wenking.samoyedmusic.feature.player

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLyricsRootNotificationContractTest {
    @Test
    fun productionRootKeysLyricsNotificationOnQualifiedPlaybackAuthority() {
        val app = File("src/main/java/com/wenking/samoyedmusic/SamoyedMusicApp.kt").readText()
        val lyricsEffect = app
            .substringAfter("val playerState = playerController.state")
            .substringBefore("val lyricsState = playerLyrics.state")

        assertTrue(lyricsEffect.contains("qualifiedLyricsNotificationIdentity"))
        assertTrue(lyricsEffect.contains("LaunchedEffect(qualifiedLyricsNotificationIdentity)"))
        assertFalse(lyricsEffect.contains("playerState.currentOccurrence?.lyricsLookupEvidence(),"))
    }
}
