package com.wenking.samoyedmusic.feature.profile

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankSnapshot
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankState
import com.wenking.samoyedmusic.feature.listeningrank.accountPlayTotalFor
import com.wenking.samoyedmusic.feature.listeningrank.entriesFor
import com.wenking.samoyedmusic.feature.profile.provider.ProfileProviderSnapshot
import com.wenking.samoyedmusic.feature.profile.provider.ProfileState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileRankRootConvergenceTest {
    private val account = AccountIdentity(AccountProvider.KUGOU, "42")

    @Test
    fun profileProjectionUsesProviderNicknameAvatarAndKeepsVipUnclaimed() {
        val snapshot = ProfileProviderSnapshot(
            accountIdentity = account,
            nickname = "真实昵称",
            avatarUrl = "https://img.example/avatar.jpg",
            signature = "provider signature",
            followerCount = 12,
        )

        val generation = SessionGeneration(7)
        val projection = profileIdentityProjection(account, ProfileState.Content(snapshot, generation))

        assertEquals("真实昵称", projection.identity.nickname)
        assertEquals("https://img.example/avatar.jpg", projection.avatarUrl)
        assertEquals("会员状态未接入", projection.identity.vipLabel)
        assertTrue(profileInformationProjection(account, ProfileState.Content(snapshot, generation)).any { it.label == "昵称" && it.value == "真实昵称" })
        assertTrue(profileInformationProjection(account, ProfileState.Content(snapshot, generation)).any { it.label == "粉丝" && it.value == "12" })
    }

    @Test
    fun profileProjectionRejectsSnapshotFromAnotherAccount() {
        val other = AccountIdentity(AccountProvider.KUGOU, "99")
        val projection = profileIdentityProjection(
            account,
            ProfileState.Content(ProfileProviderSnapshot(other, nickname = "Other"), SessionGeneration(7)),
        )

        assertEquals("酷狗账号", projection.identity.nickname)
        assertNull(projection.avatarUrl)
        assertTrue(projection.statusMessage.contains("暂时不可用"))
    }

    @Test
    fun providerRankProjectionPreservesOrdinalAndHasNoPerSongCount() {
        val song = Song(
            id = "remote_kugou_song_1",
            hash = "provider-hash",
            title = "Song",
            artist = "Artist",
            album = null,
            artworkUrl = null,
            durationMs = null,
            quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Unresolved,
        )
        val snapshot = ListeningRankSnapshot(
            accountIdentity = account,
            sessionGeneration = SessionGeneration(3),
            period = ListeningRankPeriod.RecentWeek,
            entries = listOf(ListeningRankEntry(7, song)),
            accountPlayTotal = 123,
            dataDate = "2026-09-26",
        )
        val state = ListeningRankState.Content(snapshot)

        assertEquals(listOf(7), state.entriesFor(ListeningRankPeriod.RecentWeek).map { it.ordinal })
        assertEquals(123L, state.accountPlayTotalFor(ListeningRankPeriod.RecentWeek))
        assertTrue(state.entriesFor(ListeningRankPeriod.Cumulative).isEmpty())
    }

    @Test
    fun productionSourcesNoLongerOwnStage1RankOrFabricatedCounts() {
        val nav = source("core/navigation/KcpNavHost.kt")
        val screen = source("feature/listeningrank/ListeningRankScreen.kt")
        val profile = source("feature/profile/ProfileScreen.kt")
        val app = source("SamoyedMusicApp.kt")

        assertFalse(nav.contains("remember { Stage1ListeningRankState() }"))
        assertFalse(screen.contains("state: Stage1ListeningRankState"))
        assertFalse(profile.contains("listeningRankState: Stage1ListeningRankState"))
        assertFalse(screen.contains("entry.listenCount"))
        assertFalse(profile.contains("entry.listenCount"))
        assertTrue(app.contains("ProfileStateOwner.productionFactory"))
        assertTrue(app.contains("ListeningRankStateOwner("))
    }

    private fun source(relative: String): String = File("src/main/java/com/wenking/samoyedmusic/$relative").readText()
}
