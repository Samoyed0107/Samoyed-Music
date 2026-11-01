package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumSongMember
import com.wenking.samoyedmusic.feature.songaction.SongActionContext
import com.wenking.samoyedmusic.feature.songaction.remoteSongActionRequest
import com.wenking.samoyedmusic.feature.account.write.AccountFavoriteMembership
import com.wenking.samoyedmusic.feature.songaction.SongActionId
import com.wenking.samoyedmusic.feature.songaction.SongDownloadState
import com.wenking.samoyedmusic.feature.songaction.songActionsFor
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteAudioDownloadContractTest {
    @Test
    fun liteCompletedStandardRemainsEligibleForExplicitQualityUpgrade() {
        val song = song("upgrade", AudioQuality.Standard)
        val lite = remoteSongActionRequest(song, SongActionContext.Favorites).copy(
            playbackEntry = entry(song, KugouBackend.LITE),
        )
        val standard = remoteSongActionRequest(song, SongActionContext.Favorites).copy(
            playbackEntry = entry(song, KugouBackend.STANDARD),
        )
        val downloadedLite = lite.copy(
            capabilities = lite.capabilities.copy(
                downloadState = SongDownloadState.CompletedManaged(onDeleteConfirmed = {}),
            ),
        )
        assertTrue(canOfferSongQualityUpgrade(lite, setOf(AudioQuality.Standard)))
        assertFalse(canOfferSongQualityUpgrade(standard, emptySet()))
        assertTrue(canOfferSongQualityUpgrade(standard, setOf(AudioQuality.Standard)))
        assertFalse(canOfferSongQualityUpgrade(lite, AudioQuality.providerRequestable.toSet()))
        val upgrade = songActionsFor(
            downloadedLite,
            AccountFavoriteMembership.NotFavorite,
            allowQualityUpgrade = canOfferSongQualityUpgrade(downloadedLite, setOf(AudioQuality.Standard)),
        ).single { it.id == SongActionId.Download }
        assertEquals("升级音质", upgrade.label)
    }

    @Test
    fun liteProvenanceForcesDownloadQualityToStandardWithoutChangingStandardBackend() {
        val song = song("quality", AudioQuality.HiRes)
        val lite = remoteSongActionRequest(song, SongActionContext.RemoteCatalog).copy(
            playbackEntry = entry(song, KugouBackend.LITE),
        )
        val standard = remoteSongActionRequest(song, SongActionContext.RemoteCatalog).copy(
            playbackEntry = entry(song, KugouBackend.STANDARD),
        )

        assertTrue(lite.isLiteDownloadRequest())
        assertEquals(AudioQuality.Standard, requestedDownloadQualityFor(lite))
        assertFalse(standard.isLiteDownloadRequest())
        assertNull(requestedDownloadQualityFor(standard))
    }

    @Test
    fun liteEligibilityRequiresActualFreeStandardDownloadCapability() = runBlocking {
        val free = song("free", AudioQuality.HiRes)
        val vip = song("vip", AudioQuality.Standard)
        val missing = song("missing", AudioQuality.Standard)
        val mismatched = song("mismatched", AudioQuality.Standard)
        val failed = song("failed", AudioQuality.Standard)

        val result = evaluateLiteStandardDownloadEligibility(
            songs = listOf(free, vip, missing, mismatched, failed, free),
            repository = DownloadQualityCapabilityRepository { query ->
                when (requireNotNull(query.songRef).nativeId) {
                    "free" -> DownloadCapabilityResult.Success(
                        listOf(
                            DownloadQualityCapability(AudioQuality.Standard, free.hash!!, DownloadAccess.Free),
                            DownloadQualityCapability(AudioQuality.HighQuality, free.hash, DownloadAccess.Free),
                        ),
                    )
                    "vip" -> DownloadCapabilityResult.Success(
                        listOf(
                            DownloadQualityCapability(AudioQuality.Standard, vip.hash!!, DownloadAccess.VipRequired),
                        ),
                    )
                    "missing" -> DownloadCapabilityResult.Success(
                        listOf(
                            DownloadQualityCapability(AudioQuality.HighQuality, missing.hash!!, DownloadAccess.Free),
                        ),
                    )
                    "mismatched" -> DownloadCapabilityResult.Success(
                        listOf(
                            DownloadQualityCapability(
                                AudioQuality.Standard,
                                "fedcba9876543210fedcba9876543210",
                                DownloadAccess.Free,
                            ),
                        ),
                    )
                    "failed" -> DownloadCapabilityResult.Failure(RemoteDataError.Network)
                    else -> error("unexpected query")
                }
            },
        )

        assertEquals(listOf(free.id), result.eligibleSongs.map(Song::id))
        assertEquals(3, result.notRequestableCount)
        assertEquals(1, result.capabilityFailureCount)
    }

    @Test
    fun standardDownloadRequestIdentityUsesExplicitSelectedQualityRatherThanSongQuality() {
        val song = song("identity", AudioQuality.HiRes)

        val standard = requireNotNull(downloadRequestFor(song, AudioQuality.Standard))
        val hiRes = requireNotNull(downloadRequestFor(song, AudioQuality.HiRes))

        assertEquals(AudioQuality.Standard, standard.requestedQuality)
        assertEquals(AudioQuality.HiRes, hiRes.requestedQuality)
        val sameSongFromAnotherEntrypoint = song.copy(quality = AudioQuality.Standard)
        val sameStandard = requireNotNull(downloadRequestFor(sameSongFromAnotherEntrypoint, AudioQuality.Standard))
        assertEquals(standard.stableId, sameStandard.stableId)
        assertFalse(standard.stableId == hiRes.stableId)
    }

    @Test
    fun liteAlbumMemberDoesNotExposeCanonicalSongIdentityRequiredBySharedDownloadRuntime() {
        val fields = LiteAlbumSongMember::class.java.declaredFields.map { it.name.lowercase() }

        assertTrue(fields.contains("nativeaudioid"))
        assertTrue(fields.contains("nativealbumaudioid"))
        assertFalse(fields.any { it == "songid" || it == "mixsongid" })
        assertFalse(fields.contains("standardfilehash"))
    }

    private fun entry(song: Song, backend: KugouBackend) = PlaybackQueueEntry(
        song = song,
        source = PlaybackQueueSource.RemoteCatalog,
        sourceContext = PlaybackSourceContext.RemoteResolution,
        remoteBinding = KugouRemoteBinding(
            provenance = KugouBackendProvenance.Known(backend),
            nativeIdentity = KugouNativeIdentity(
                role = KugouNativeIdentityRole.MIX_SONG_ID,
                value = RemoteCatalogRef.parseCanonicalId(song.id)!!.nativeId,
            ),
        ),
    )

    private fun song(nativeId: String, quality: AudioQuality) = Song(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            nativeId,
        ).canonicalId(),
        hash = "0123456789abcdef0123456789abcdef",
        title = nativeId,
        artist = "Artist",
        album = "Album",
        artworkUrl = null,
        durationMs = 120_000,
        quality = quality,
        playbackAccess = PlaybackAccess.Unresolved,
    )
}
