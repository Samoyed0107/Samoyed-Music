package com.wenking.samoyedmusic.feature.profile

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.navigation.currentProfileState
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankSnapshot
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankState
import com.wenking.samoyedmusic.feature.listeningrank.accountPlayTotalFor
import com.wenking.samoyedmusic.feature.listeningrank.entriesFor
import com.wenking.samoyedmusic.feature.profile.provider.ProfileFailure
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
            backgroundUrl = "https://img.example/background.jpg",
            staticBackgroundUrl = "https://img.example/background-still.jpg",
            signature = "provider signature",
            followerCount = 12,
        )

        val generation = SessionGeneration(7)
        val projection = profileIdentityProjection(account, ProfileState.Content(snapshot, generation))

        assertEquals("真实昵称", projection.identity.nickname)
        assertEquals("https://img.example/avatar.jpg", projection.avatarUrl)
        assertEquals("https://img.example/background.jpg", projection.backgroundUrl)
        assertEquals("https://img.example/background-still.jpg", projection.staticBackgroundUrl)
        assertEquals("会员状态未接入", projection.identity.vipLabel)
        assertTrue(profileInformationProjection(account, ProfileState.Content(snapshot, generation)).any { it.label == "昵称" && it.value == "真实昵称" })
        assertTrue(profileInformationProjection(account, ProfileState.Content(snapshot, generation)).any { it.label == "粉丝" && it.value == "12" })
    }

    @Test
    fun profileProjectionRejectsSnapshotFromAnotherAccount() {
        val other = AccountIdentity(AccountProvider.KUGOU, "99")
        val projection = profileIdentityProjection(
            account,
            ProfileState.Content(ProfileProviderSnapshot(other, nickname = "Other", backgroundUrl = "https://img.example/other.jpg"), SessionGeneration(7)),
        )

        assertEquals("酷狗账号", projection.identity.nickname)
        assertNull(projection.avatarUrl)
        assertNull(projection.backgroundUrl)
        assertNull(projection.staticBackgroundUrl)
        assertTrue(projection.statusMessage.contains("暂时不可用"))
    }

    @Test
    fun backgroundSelectionUsesSameStaticGifFallbackForBothHeaders() {
        assertEquals("https://img.example/still.png", preferredProfileBackgroundUrl("https://img.example/animated.gif?x=1", "https://img.example/still.png"))
        assertEquals("https://img.example/scene.jpg", preferredProfileBackgroundUrl("https://img.example/scene.jpg", "https://img.example/still.png"))
        assertEquals("relative/background.webp", preferredProfileBackgroundUrl("relative/background.webp", null))
        assertNull(preferredProfileBackgroundUrl("", null))
        val my = source("feature/library/LibraryScreen.kt")
        val profile = source("feature/profile/ProfileScreen.kt")
        assertTrue(my.contains("ProfileBackgroundLayer("))
        assertTrue(profile.contains("ProfileBackgroundLayer("))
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
        assertTrue(app.contains("ListeningRankStateOwner.productionFactory"))
        assertTrue(app.contains("val listeningRankStateOwner: ListeningRankStateOwner = viewModel("))
        assertFalse(app.contains("onDispose { listeningRankStateOwner.close() }"))
    }

    @Test
    fun productionRootPassesLiteCapableProfileStateWithoutWideningOtherPrivateAuthorities() {
        val app = source("SamoyedMusicApp.kt")
        val nav = source("core/navigation/KcpNavHost.kt")

        assertTrue(app.contains("profileState = profileStateOwner.state"))
        assertFalse(app.contains("profileState = if (selectedBackend == KugouBackend.STANDARD)"))
        assertTrue(
            app.contains(
                "val listeningRankAuthenticatedRequestContext = accountListeningRankReadAuthorityOrNull(",
            ),
        )
        assertTrue(
            app.contains(
                "listeningRankState = listeningRankStateOwner.stateFor(listeningRankAuthenticatedRequestContext)",
            ),
        )
        assertTrue(
            app.contains("if (listeningRankAuthenticatedRequestContext != null) {"),
        )
        assertTrue(
            app.contains("listeningRankStateOwner.load(period, reuseCompleted = true)"),
        )
        assertTrue(
            app.contains(
                "cloudReadState = cloudReadStateOwner.state",
            ),
        )
        assertTrue(nav.contains("val privateProfileState = currentProfileState("))
        assertTrue(
            nav.contains(
                "sessionGeneration = selectedAuthContext?.sessionGeneration",
            ),
        )
    }

    @Test
    fun currentProfileState_acceptsCurrentLiteStates_andRejectsLoggedOutStaleOrCrossNamespaceState() {
        val liteGeneration = SessionGeneration(7, KugouSessionNamespace.LITE)
        val standardSameNumberGeneration = SessionGeneration(7, KugouSessionNamespace.STANDARD)
        val nextLiteGeneration = SessionGeneration(8, KugouSessionNamespace.LITE)
        val snapshot = ProfileProviderSnapshot(
            accountIdentity = account,
            nickname = "Lite Nickname",
            avatarUrl = "https://img.example/lite.jpg",
        )
        val content = ProfileState.Content(snapshot, liteGeneration)
        val loading = ProfileState.Loading(account, liteGeneration)
        val error = ProfileState.Error(account, ProfileFailure.Network, liteGeneration)

        assertEquals(content, currentProfileState(content, account, liteGeneration))
        assertEquals(loading, currentProfileState(loading, account, liteGeneration))
        assertEquals(error, currentProfileState(error, account, liteGeneration))

        assertEquals(ProfileState.LoggedOut, currentProfileState(content, null, null))
        assertEquals(ProfileState.LoggedOut, currentProfileState(content, account, nextLiteGeneration))
        assertEquals(
            ProfileState.LoggedOut,
            currentProfileState(
                ProfileState.Content(snapshot, standardSameNumberGeneration),
                account,
                liteGeneration,
            ),
        )
        assertEquals(
            ProfileState.LoggedOut,
            currentProfileState(content, AccountIdentity(AccountProvider.KUGOU, "99"), liteGeneration),
        )
    }

    private fun source(relative: String): String = File("src/main/java/com/wenking/samoyedmusic/$relative").readText()
}
