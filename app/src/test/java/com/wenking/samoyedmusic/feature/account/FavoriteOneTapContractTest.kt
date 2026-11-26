package com.wenking.samoyedmusic.feature.account

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoriteOneTapContractTest {
    @Test
    fun mvArtistAlbumAndLiteGidOnlyHaveNoManualFavoriteConfirmationGate() {
        val mv = source("feature/video/RealMvCollectUi.kt")
        val artist = source("feature/entitydetail/RemoteArtistDetailDestination.kt")
        val album = source("feature/entitydetail/RemoteAlbumDetailDestination.kt")
        val playlists = source("feature/search/SearchResultsPlaylists.kt")
        val liteAlbum = source("feature/entitydetail/LiteAlbumDetailDestination.kt")

        listOf(mv, artist, album, playlists).forEach { text ->
            assertFalse(text.contains("执行真实操作"))
            assertFalse(text.contains("确认收藏"))
        }
        assertFalse(artist.contains("确认关注歌手"))
        assertFalse(playlists.contains("confirmGidOnlySave"))
        assertFalse(liteAlbum.contains("BuildConfig.DEBUG"))

        assertTrue(mv.contains("val writesEnabled = readAuthorized"))
        assertTrue(mv.contains("MvCollectState.Unknown"))
        assertTrue(mv.contains("owner.collect(exact)"))
        assertTrue(mv.contains("owner.cancel(exact)"))

        assertTrue(artist.contains("ArtistFavoriteReadPresentation.Unknown"))
        assertTrue(artist.contains("favoriteOwner?.follow(target)"))
        assertTrue(artist.contains("favoriteOwner?.unfollow(target)"))

        assertTrue(album.contains("is AlbumCollectionRelation.Unknown"))
        assertTrue(album.contains("onCollectAlbum.invoke(state.album)"))
        assertTrue(album.contains("optimisticAlbumDesired = true"))

        assertTrue(playlists.contains("Modifier.clickable(role = Role.Button) { onGidOnlySave() }"))
    }

    @Test
    fun buildTypeIsNotACollectionWriteAdmissionSignal() {
        val gate = source("feature/account/auth/LiteAccountCollectionWriteAuthority.kt")
        val mvOwner = source("feature/account/mvcollect/MvCollectOwner.kt")
        val artistOwner = source("feature/account/artist/ArtistFollowOwner.kt")
        val standardPolicies = source("data/remote/kugou/auth/KugouCloudReadAuthenticatedPolicy.kt")
        val liteMvPolicies = source("data/remote/kugou/auth/KugouMvCollectAuthenticatedPolicies.kt")
        val liteArtistPolicies = source("data/remote/kugou/auth/KugouArtistFollowAuthenticatedPolicies.kt")
        val app = source("SamoyedMusicApp.kt")
        val nav = source("core/navigation/KcpNavHost.kt")

        assertFalse(gate.contains("BuildConfig"))
        assertFalse(gate.contains("debugBuild"))
        assertFalse(gate.contains("debugTestableContracts"))
        assertFalse(mvOwner.contains("BuildConfig.DEBUG"))
        assertFalse(artistOwner.contains("BuildConfig.DEBUG"))
        assertFalse(standardPolicies.contains("BuildConfig.DEBUG"))
        assertFalse(liteMvPolicies.contains("BuildConfig.DEBUG"))
        assertFalse(liteArtistPolicies.contains("BuildConfig.DEBUG"))
        assertFalse(app.contains("BuildConfig.DEBUG && selectedBackend == KugouBackend.LITE"))
        assertFalse(app.contains("BuildConfig.DEBUG && capturedBackend == KugouBackend.LITE"))
        assertFalse(app.contains("BuildConfig.DEBUG && currentBackend == KugouBackend.LITE"))
        assertFalse(app.contains("BuildConfig.DEBUG && backend == KugouBackend.LITE"))
        assertFalse(nav.contains("BuildConfig.DEBUG && accountUnsaveAction?.liteSourceIdentity"))
        assertTrue(app.contains("val liteSelected = selectedBackend == KugouBackend.LITE"))
        assertTrue(nav.contains("KugouBackend.LITE -> accountUnsaveAction?.liteSourceIdentity != null"))
        assertTrue(standardPolicies.contains("ARTIST_FOLLOW_SINGER_PURPOSE to KugouArtistFollowSingerAuthenticatedPolicy()"))
        assertTrue(standardPolicies.contains("MV_COLLECT_MUTATE_PURPOSE to KugouMvCollectStandardCollectPolicy()"))
        assertTrue(liteMvPolicies.contains("productionLiteMvCollectPolicies()"))
        assertTrue(liteArtistPolicies.contains("productionLiteArtistFollowPolicies()"))

        assertTrue(gate.contains("LITE_V4_SAVE_PLAYLIST_CONTRACT"))
        assertTrue(gate.contains("LITE_V4_COLLECT_ALBUM_CONTRACT"))
        assertTrue(gate.contains("LITE_V3_UNCOLLECT_ALBUM_CONTRACT"))
        assertTrue(gate.contains("LITE_V4_ADD_SONGS_CONTRACT"))
        assertTrue(gate.contains("LITE_V4_DELETE_SONGS_CONTRACT"))
        assertTrue(mvOwner.contains("val allowed = setOf(profile)"))
        assertTrue(artistOwner.contains("writeRepository = KugouArtistFollowRepository"))
    }

    private fun source(relativePath: String): String =
        File("src/main/java/com/wenking/samoyedmusic/$relativePath").readText()
}
