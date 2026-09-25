package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadFailure
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadSnapshot
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadState
import com.wenking.samoyedmusic.feature.library.MyMusicSource
import com.wenking.samoyedmusic.feature.library.MyMusicSummaryProjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudReadRootUiConvergenceTest {
    private val account = AccountIdentity(AccountProvider.KUGOU, "account-a")
    private val generation = SessionGeneration(4)

    @Test
    fun contentProjectionPreservesProviderOrderMembershipIdentityIdentitylessRowsAndRawFlags() {
        val first = item("kv-a", canonicalSong = null, fileName = "first.wma", rawFlag = "odd")
        val second = item("kv-b", canonicalSong = song("song-b", "Second"), fileName = null, rawFlag = null)
        val state = CloudReadState.Content(CloudReadSnapshot(account, generation, 2, listOf(first, second)))

        val rows = cloudReadItems(state)

        assertEquals(listOf("kv-a", "kv-b"), rows.map { it.membershipId.providerKvId })
        assertSame(first, rows[0])
        assertSame(second, rows[1])
        assertNull(rows[0].canonicalSong)
        assertEquals("odd", rows[0].rawFlag)
        assertEquals(account, rows[0].membershipId.accountIdentity)
        assertEquals("first.wma", cloudProviderDisplayName(rows[0]))
    }

    @Test
    fun providerTotalDrivesCountOnlyAfterSuccessfulSnapshotAndZeroCanonicalSongsIsStillContent() {
        val identityless = item("kv-only", canonicalSong = null, fileName = "only.mp3", rawFlag = null)
        val content = CloudReadState.Content(CloudReadSnapshot(account, generation, 1, listOf(identityless)))
        val empty = CloudReadState.Empty(CloudReadSnapshot(account, generation, 0, emptyList()))

        assertEquals(1, cloudMembershipCount(content))
        assertEquals(0, cloudMembershipCount(empty))
        assertEquals(listOf(identityless), cloudReadItems(content))
        assertNull(cloudMembershipCount(CloudReadState.Loading(account)))
        assertNull(cloudMembershipCount(CloudReadState.Error(account, CloudReadFailure.Network)))
        assertNull(cloudMembershipCount(CloudReadState.LoginRequired))
    }

    @Test
    fun nonContentStatesNeverExposeMembershipRowsAsCurrentTruth() {
        assertTrue(cloudReadItems(CloudReadState.LoginRequired).isEmpty())
        assertTrue(cloudReadItems(CloudReadState.Loading(account)).isEmpty())
        assertTrue(cloudReadItems(CloudReadState.Error(account, CloudReadFailure.InvalidResponse)).isEmpty())
        assertTrue(cloudReadItems(CloudReadState.RiskVerificationRequired(account, "risk")).isEmpty())
        assertTrue(cloudReadItems(CloudReadState.ReAuthRequired(account, CloudReadFailure.SessionExpired)).isEmpty())
    }

    @Test
    fun myMusicCloudCountIsUnavailableUntilAProviderSnapshotSucceeds() {
        val summary = MyMusicSummaryProjection(
            favoriteSongCount = 0,
            recentSongCount = 0,
            localTrackCount = 0,
            cloudUploadedCount = null,
        )

        assertEquals(
            "—",
            summary.entries.single { it.source == MyMusicSource.AccountPrivateCloud }.countLabel,
        )
    }

    private fun item(
        kvId: String,
        canonicalSong: Song?,
        fileName: String?,
        rawFlag: String?,
    ) = CloudProviderItem(
        membershipId = CloudMembershipId(account, kvId),
        canonicalSong = canonicalSong,
        providerHash = null,
        providerStandardHash = null,
        audioId = null,
        albumAudioId = null,
        rawFlag = rawFlag,
        sizeBytes = null,
        fileName = fileName,
    )

    private fun song(id: String, title: String) = Song(
        id = id,
        hash = "hash-$id",
        title = title,
        artist = "Artist",
        album = "Album",
        artworkUrl = null,
        durationMs = 180_000L,
        quality = AudioQuality.Unknown,
        playbackAccess = PlaybackAccess.Unresolved,
    )
}
