package com.wenking.samoyedmusic.feature.discover

import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.feature.songaction.ProviderNativeSongActionRequest
import com.wenking.samoyedmusic.feature.songaction.SongActionCapabilities
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.SongActionId
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.SongInformation
import com.wenking.samoyedmusic.feature.songaction.SongMediaOrigin
import com.wenking.samoyedmusic.feature.songaction.providerNativeSongActionsFor
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LitePublicRankIntegrationContractTest {
    @Test
    fun discoverRankingUsesProviderNativeQueueSharedActionsAndSharedD1() {
        val screen = source("feature/discover/LitePublicRankingScreen.kt")
        val wrapper = source("feature/discover/DiscoverCollectionScreen.kt")
        val nav = source("core/navigation/KcpNavHost.kt")

        assertTrue(wrapper.contains("LitePublicRankingScreen("))
        assertTrue(nav.contains("composable(AppDestination.DiscoverRanking.route)"))
        assertTrue(nav.contains("onPlayQueueEntries = onPlayerPlayQueueEntries"))
        assertTrue(nav.contains("onQueueNextEntries = onPlayerQueueNextEntries"))
        assertTrue(screen.contains("toPlaybackQueueEntryOrNull("))
        assertTrue(screen.contains("ProviderNativeSongActionRequest("))
        assertTrue(screen.contains("providerNativeDownloadCandidate"))
        assertTrue(screen.contains("resolveProviderNativeDownloadState"))
        assertTrue(screen.contains("LiteAlbumDownloadConfirmation("))
        assertTrue(screen.contains("onQueueNextEntries(selectedEntries)"))
        assertFalse(screen.contains("remoteSongActionRequest("))
        assertFalse(screen.contains("PlaylistAddRequest"))
    }

    @Test
    fun providerNativeRankMenuExposesRequiredSupportedActionsWithoutFakeWrites() {
        val entry = rankEntry()
        val request = ProviderNativeSongActionRequest(
            title = "Rank song",
            context = SongActionContext.RemoteCatalog,
            capabilities = SongActionCapabilities(
                canPlayNext = true,
                canDownload = true,
                downloadState = SongDownloadState.Available,
                canShare = true,
                canShowInformation = true,
            ),
            information = SongInformation(SongMediaOrigin.Remote, emptyList()),
            playbackEntry = entry,
        )

        assertEquals(
            listOf(SongActionId.PlayNext, SongActionId.Download, SongActionId.Share, SongActionId.SongInfo),
            providerNativeSongActionsFor(request).map { it.id },
        )
    }

    @Test
    fun listeningRankRemainsSeparatePrivateRecent7DaysAllTimeSurface() {
        val listening = source("feature/listeningrank/ListeningRankScreen.kt")
        val listeningModels = source("feature/listeningrank/ListeningRankModels.kt")
        val destination = source("core/navigation/AppDestination.kt")
        // The visual segment now renders the enum via a shared pill instead of
        // repeating Recent7Days literally in screen layout source.
        assertTrue(listening.contains("items = ListeningRankPeriod.entries"))
        assertTrue(listening.contains("PadLibrarySegmentedControl("))
        assertTrue(listening.contains("onSelected = onPeriodSelected"))
        assertTrue(listeningModels.contains("Recent7Days"))
        assertTrue(listeningModels.contains("AllTime"))
        assertTrue(listeningModels.contains("ListeningRankOwnership.AccountLinkedStatistics"))
        assertFalse(listening.contains("LitePublicRank"))
        assertFalse(listeningModels.contains("LitePublicRank"))
        assertTrue(destination.contains("data object DiscoverRanking"))
        assertTrue(destination.contains("data object ListeningRank"))
    }

    private fun rankEntry(): PlaybackQueueEntry = PlaybackQueueEntry(
        song = null,
        source = PlaybackQueueSource.ProviderNativeRemote,
        sourceContext = PlaybackSourceContext.KugouProviderNativeResolution(
            providerAlbumAudioId = "101",
            providerAudioId = "201",
            providerAlbumId = "301",
            providerHash = "0123456789ABCDEF0123456789ABCDEF",
            rankIdentityKey = "rank:1:101",
        ),
        remoteBinding = KugouRemoteBinding(
            provenance = KugouBackendProvenance.Known(KugouBackend.LITE),
            nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "101"),
        ),
        presentation = PlaybackPresentation(
            title = "Rank song",
            artist = "Artist",
            playbackAccess = PlaybackAccess.Unresolved,
        ),
        rankIdentityKey = "rank:1:101",
    )

    private fun source(relative: String): String = File("src/main/java/com/wenking/samoyedmusic/$relative").readText()
}
