package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.feature.player.motion.playerArtworkRequest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerArtworkRequestTest {
    @Test fun resizedTargetUsesMatchingSourceCacheAsItsPlaceholderAndNeverAnotherTrack() {
        val context = RuntimeEnvironment.getApplication()
        val url = "https://example.test/cover.jpg"
        val mini = playerArtworkRequest(context, url, "track-a|$url")!!
        val full = playerArtworkRequest(context, url, "track-a|$url")!!
        val next = playerArtworkRequest(context, url, "track-b|$url")!!
        assertEquals(url, full.data)
        assertEquals("player-artwork:track-a|$url", mini.memoryCacheKey)
        assertEquals(mini.memoryCacheKey, full.placeholderMemoryCacheKey?.key)
        assertNotEquals(mini.memoryCacheKey, next.placeholderMemoryCacheKey?.key)
        assertNull(playerArtworkRequest(context, null, "empty"))
    }
}
