package com.wenking.samoyedmusic.feature.listeningrank

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankSnapshot
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankState
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h1600dp")
class ListeningRankComposeBehaviorTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun providerOnlyRankRowWithArtworkRendersWithoutCanonicalSong() {
        val entry = ListeningRankEntry(
            ordinal = 1,
            title = "Provider Only",
            artist = "Provider Artist",
            album = "Provider Album",
            durationMs = 245_000L,
            hash = "0123456789abcdef0123456789abcdef",
            quality = AudioQuality.Unknown,
            artworkUrl = "https://example.com/provider.jpg",
            providerAlbumAudioId = "222",
            providerAudioId = "333",
            providerAlbumId = "444",
            canonicalSong = null,
        )
        val snapshot = ListeningRankSnapshot(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "rank-compose-account"),
            sessionGeneration = SessionGeneration(1),
            period = ListeningRankPeriod.RecentWeek,
            entries = listOf(entry),
            accountPlayTotal = null,
            dataDate = null,
        )

        composeRule.setContent {
            KugouConceptTheme {
                ListeningRankScreen(
                    sessionState = AccountSessionState.LoggedIn,
                    state = ListeningRankState.Content(snapshot),
                    onLoadPeriod = {},
                    playerState = FakePlayerController(emptyList()).state,
                    onBack = {},
                    onLoginRequested = {},
                    onPlayQueue = { _, _, _ -> },
                    onPlayPause = {},
                    onSongActionRequest = {},
                )
            }
        }

        composeRule.onNodeWithText("Provider Only").fetchSemanticsNode()
        composeRule.onNodeWithText("Provider Artist").fetchSemanticsNode()
    }
}
