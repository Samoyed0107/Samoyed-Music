package com.wenking.samoyedmusic.feature.profile

import com.wenking.samoyedmusic.core.model.FakePlaylistCatalog
import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.account.session.AccountCapability
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.library.FakeMyData
import com.wenking.samoyedmusic.feature.playlist.PlaylistAddRequest
import com.wenking.samoyedmusic.feature.playlist.defaultStage1PlaylistLibraryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileClosureTest {
    @Test
    fun profileIsOneSecondaryDestination_distinctFromSettingsAccount() {
        assertEquals(AppDestination.Profile, AppDestination.fromRoute("profile"))
        assertFalse(AppDestination.Profile.isTopLevel)
        assertFalse(AppDestination.Profile.route == AppDestination.SettingsAccount.route)
    }

    @Test
    fun musicAndInformationAreTheOnlyProfileTabs_andMusicIsDefault() {
        assertEquals(listOf("音乐", "资料"), ProfileTab.entries.map(ProfileTab::label))
        assertEquals(ProfileTab.Music, ProfileTab.entries.first())
    }

    @Test
    fun profileReusesRootAccountSessionGate_andRestoresProfileAfterLogin() {
        assertEquals(ProfileAccess.Available, resolveProfileAccess(AccountSessionState.LoggedIn))
        val gate = resolveProfileAccess(AccountSessionState.LoggedOut) as ProfileAccess.LoginRequired
        assertEquals(AccountCapability.Profile, gate.request.intendedCapability)
    }

    @Test
    fun profileReusesStableMyIdentity_andDisclosesDemoData() {
        assertSame(FakeMyData.identity, Stage1ProfileData.identity)
        assertEquals("演示数据", Stage1ProfileData.demoDisclosure)
        assertProductionCopy(Stage1ProfileData.demoDisclosure)
        Stage1ProfileData.information.forEach { field ->
            assertProductionCopy(field.label)
            assertProductionCopy(field.value)
        }
    }

    @Test
    fun publicPlaylistsProjectCanonicalIdsAndCurrentRootMembershipCounts() {
        Stage1ProfileData.publicPlaylistIds.forEach { playlistId ->
            val playlist = requireNotNull(FakePlaylistCatalog.playlist(playlistId))
            assertEquals("playlist/${playlist.id}", profilePlaylistRoute(playlist))
            assertFalse(profilePlaylistRoute(playlist).startsWith("profile/playlist/"))
        }

        val library = defaultStage1PlaylistLibraryState()
        assertEquals(Stage1ProfileData.publicPlaylistIds, profilePublicPlaylists(library).map { it.id })
        val playlistId = Stage1ProfileData.publicPlaylistIds.first()
        val beforeCount = requireNotNull(profilePublicPlaylists(library).first { it.id == playlistId }.songCount)
        library.addToPlaylists(PlaylistAddRequest.single(FakeMusicData.songs.first()), listOf(playlistId))
        val after = profilePublicPlaylists(library).first { it.id == playlistId }
        assertEquals(beforeCount + 1, after.songCount)
    }

    @Test
    fun profileListeningRankUsesTheCanonicalMyDestination() {
        assertSame(AppDestination.ListeningRank, profileListeningRankDestination())
        assertEquals("my/listening-rank", profileListeningRankDestination().route)
    }

    @Test
    fun profileDoesNotExpandIntoSocialOrAccountManagementProducts() {
        val labels = ProfileTab.entries.map(ProfileTab::label) +
            Stage1ProfileData.information.map(ProfileInformationField::label)
        listOf("动态", "社区", "频道", "评论", "隐私中心", "安全中心", "账号绑定").forEach { forbidden ->
            assertTrue(labels.none { forbidden in it })
        }
    }

    private fun assertProductionCopy(value: String) {
        listOf("Fake", "Mock", "Stage1 Fake State").forEach { forbidden ->
            assertFalse("Production copy contains $forbidden: $value", value.contains(forbidden, ignoreCase = true))
        }
    }
}
