package com.wenking.samoyedmusic.feature.listeningrank

import com.wenking.samoyedmusic.core.model.FakeMusicData
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.account.session.AccountCapability
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.library.components.CollectionSongRowPlaybackResult
import com.wenking.samoyedmusic.feature.library.components.dispatchCollectionSongRowPlayback
import com.wenking.samoyedmusic.feature.localmusic.Stage1DownloadLibraryState
import com.wenking.samoyedmusic.feature.recent.RecentPlaybackSource
import com.wenking.samoyedmusic.feature.songaction.SongActionId
import com.wenking.samoyedmusic.feature.songaction.songActionsFor
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningRankClosureTest {
    @Test
    fun canonicalPeriodsAreSevenDaysAndAllTime() {
        assertEquals(listOf("近7天", "全部时间"), ListeningRankPeriod.entries.map(ListeningRankPeriod::label))
        val state = Stage1ListeningRankState()
        assertEquals(ListeningRankPeriod.Recent7Days, state.selectedPeriod)
        val sevenDayEntries = state.visibleEntries

        state.selectPeriod(ListeningRankPeriod.AllTime)

        assertEquals(ListeningRankPeriod.AllTime, state.selectedPeriod)
        assertEquals(Stage1ListeningRankData.entries(ListeningRankPeriod.AllTime), state.visibleEntries)
        assertNotEquals(sevenDayEntries, state.visibleEntries)
    }

    @Test
    fun deterministicRankMembershipUsesCanonicalSongIdentity() {
        ListeningRankPeriod.entries.forEach { period ->
            val entries = Stage1ListeningRankData.entries(period)
            assertEquals((1..entries.size).toList(), entries.map(ListeningRankEntry::rank))
            assertEquals(entries.size, entries.map { it.song.id }.distinct().size)
            assertTrue(entries.zipWithNext().all { (left, right) -> left.listenCount >= right.listenCount })
            entries.forEach { entry ->
                assertSame(FakeMusicData.songs.first { it.id == entry.song.id }, entry.song)
            }
        }
    }

    @Test
    fun listeningRankIsAccountLinked_andNotRecentOrDiscoverRanking() {
        assertEquals(ListeningRankOwnership.AccountLinkedStatistics, Stage1ListeningRankData.ownership)
        assertNotEquals(
            RecentPlaybackSource.CurrentDevicePlaybackHistory.name,
            Stage1ListeningRankData.ownership.name,
        )
        assertNotEquals(AppDestination.RecentPlayback.route, AppDestination.ListeningRank.route)
        assertNotEquals(AppDestination.DiscoverRanking.route, AppDestination.ListeningRank.route)
    }

    @Test
    fun loggedOutUsesAccountCapabilityGate_notAnErrorState() {
        assertEquals(ListeningRankAccess.Available, resolveListeningRankAccess(AccountSessionState.LoggedIn))
        val gate = resolveListeningRankAccess(AccountSessionState.LoggedOut) as ListeningRankAccess.LoginRequired
        assertEquals(AccountCapability.ListeningRank, gate.request.intendedCapability)
    }

    @Test
    fun songRowPlaybackDelegatesToTheSharedRootPlayerContract() {
        val entries = Stage1ListeningRankData.entries(ListeningRankPeriod.Recent7Days)
        val queue = listeningRankQueue(entries)
        val controller = FakePlayerController(queue = queue, initialQueueIndex = 0, initiallyPlaying = false)

        val result = dispatchCollectionSongRowPlayback(
            collectionQueue = queue,
            selectedIndex = 2,
            playerState = controller.state,
            onPlayQueue = controller::playQueue,
            onToggleCurrentSong = controller::togglePlayPause,
        )

        assertEquals(CollectionSongRowPlaybackResult.StartedSelectedSong, result)
        assertSame(queue[2], controller.state.currentSong)
        assertEquals(queue, controller.state.queue)
        assertTrue(controller.state.isPlaying)
    }

    @Test
    fun demoDisclosureUsesProductionCopy() {
        assertEquals("演示数据", Stage1ListeningRankData.demoDisclosure)
        listOf("Fake", "Mock", "Stage1 Fake State").forEach { forbidden ->
            assertFalse(Stage1ListeningRankData.demoDisclosure.contains(forbidden, ignoreCase = true))
        }
    }

    @Test
    fun rankOverflowUsesCanonicalDownloadCapabilityForFreeAndVipSongs() {
        val downloads = Stage1DownloadLibraryState(emptyList())
        val allTime = Stage1ListeningRankData.entries(ListeningRankPeriod.AllTime)
        val canonicalId = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            "rank-download",
        ).canonicalId()
        val freeSong = allTime.first { it.song.playbackAccess is com.wenking.samoyedmusic.core.model.PlaybackAccess.Free }
            .song.copy(id = canonicalId)
        val vipSong = freeSong.copy(playbackAccess = com.wenking.samoyedmusic.core.model.PlaybackAccess.VipRequired)

        val freeActions = songActionsFor(downloads.resolve(listeningRankSongActionRequest(freeSong)), false)
        val vipActions = songActionsFor(downloads.resolve(listeningRankSongActionRequest(vipSong)), false)

        assertTrue(freeActions.any { it.id == SongActionId.Download && it.enabled })
        assertTrue(vipActions.any { it.id == SongActionId.Download && it.enabled })
    }
}
