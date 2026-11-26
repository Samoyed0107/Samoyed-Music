package com.wenking.samoyedmusic

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Post0039CrossStageRepairContractTest {
    @Test
    fun releaseSearchAndOptionalMetadataDoNotSelfBlock() {
        val search = source("feature/search/SearchScreen.kt")
        val rows = source("feature/search/SearchResultsSongs.kt")
        val footer = source("feature/search/SearchPaginationFooter.kt")

        assertFalse(search.contains("!com.wenking.samoyedmusic.BuildConfig.DEBUG"))
        assertFalse(search.contains("favoriteSong = null"))
        assertTrue(search.contains("onSongActionRequest(qualified)"))
        assertTrue(rows.contains("val visibleSongs = results.songs"))
        assertTrue(rows.contains("metadataAppending = false"))
        assertFalse(footer.contains("pagination.loadingMore || metadataAppending"))
    }

    @Test
    fun liteVideoAndPlaylistMvUseCurrentRealAuthorityAndVerifiedAlbumAudioIdentity() {
        val videoOwner = source("feature/search/SearchVideoStateOwner.kt")
        val truth = source("feature/metadata/ProviderSongRowTruth.kt")
        val nav = source("core/navigation/KcpNavHost.kt")

        assertTrue(videoOwner.contains("liteVideoAuthorityPreference?.let(::updateLiteVideo1Authority)"))
        assertTrue(truth.contains("relationSongId = albumAudioId"))
        assertFalse(truth.contains("relationSongId = albumAudioId ?:"))
        assertTrue(nav.contains("AppDestination.RemoteVideoGraph.liteRouteFor("))
        assertTrue(nav.contains("onRemoteVideoClick = { target ->"))
    }

    @Test
    fun partialPlaylistFailureIsRecoverableWithoutDiscardingLoadedRows() {
        val owner = source("feature/playlist/RemotePlaylistStateOwner.kt")
        val destination = source("feature/playlist/RemotePlaylistDetailDestination.kt")
        val liteMembership = source("feature/playlist/remote/KugouLitePlaylistMembershipSource.kt")

        assertTrue(owner.contains("val appendError: RemoteDataError? = null"))
        assertTrue(owner.contains("repository.resumePlaylistIncrementally("))
        assertTrue(destination.contains("后续歌曲加载失败；已加载歌曲仍可使用。"))
        assertTrue(destination.contains("继续加载"))
        assertTrue(liteMembership.contains("override suspend fun resumeIncrementally("))
        assertTrue(liteMembership.contains("rawRowsLoaded"))
    }

    @Test
    fun favoriteUnknownPendingAndIncompleteReadbackRemainTruthful() {
        val liteAlbum = source("feature/entitydetail/LiteAlbumDetailDestination.kt")
        val gid = source("feature/search/SearchResultsPlaylists.kt")
        val write = source("feature/account/write/remote/KugouAccountWriteRepository.kt")

        assertTrue(liteAlbum.contains("relationRefreshPending"))
        assertTrue(liteAlbum.contains("val resolved = resolver.resolve(capturedContext, capturedSource)"))
        assertTrue(liteAlbum.contains("if (resolved == LiteAlbumCollectionRelation.NotCollected)"))
        listOf("PendingSave", "ConfirmedSaved", "Failed", "Ambiguous").forEach {
            assertTrue(gid.contains("LiteGidOnlyPlaylistSaveUiState.$it"))
        }
        assertTrue(write.contains("snapshot.hasCompleteCanonicalMembershipTruth()"))
        assertTrue(write.contains("postSnapshot.hasCompleteCanonicalMembershipTruth()"))
    }

    @Test
    fun sharedHeadContractsUseOneTapAlbumCallbackAndProductionLiteWiring() {
        val nav = source("core/navigation/KcpNavHost.kt")
        val app = source("SamoyedMusicApp.kt")
        val artist = source("feature/entitydetail/RemoteArtistDetailDestination.kt")
        val favorites = source("feature/favorite/AccountFavoritesRelationshipContent.kt")

        assertTrue(nav.contains("onCollectAlbum = { detail ->"))
        assertFalse(nav.contains("onCollectAlbum = { detail, _ ->"))
        assertTrue(app.contains("val liteSelected = selectedBackend == KugouBackend.LITE"))
        assertFalse(artist.contains("确认关注歌手"))
        assertFalse(favorites.contains("BuildConfig.DEBUG &&"))
    }

    private fun source(relative: String): String =
        File("src/main/java/com/wenking/samoyedmusic/$relative").readText()
}
