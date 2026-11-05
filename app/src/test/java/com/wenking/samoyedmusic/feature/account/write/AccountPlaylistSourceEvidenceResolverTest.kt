package com.wenking.samoyedmusic.feature.account.write

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import com.wenking.samoyedmusic.core.remote.RemotePlayableSource
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceFailure
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountPlaylistSourceEvidenceResolverTest {
    private val songRef = RemoteCatalogRef(
        RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "32100650",
    )
    private val song = Song(
        id = songRef.canonicalId(),
        hash = "B3A52A7A958BF0AED0EBFBA2E9A818B7",
        title = "真实歌曲",
        artist = "测试歌手",
        album = null,
        artworkUrl = null,
        durationMs = 269_000,
        quality = AudioQuality.Unknown,
        playbackAccess = PlaybackAccess.Unresolved,
    )

    @Test
    fun validCanonicalStandardRowCanRequestReadOnlySourceMetadata() = runBlocking {
        var calls = 0
        val resolver = AccountPlaylistSourceEvidenceResolver(RemotePlaybackSourceRepository { request ->
            calls++
            assertEquals(songRef, (request.identity as com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceIdentity.CanonicalCatalog).catalogRef)
            assertEquals(AudioQuality.Standard, request.requestedQuality)
            assertEquals(song.hash, request.fileHash)
            RemotePlaybackSourceResult.Success(
                RemotePlayableSource(
                    uri = "https://example.invalid/unused-not-played",
                    resolvedQuality = AudioQuality.Standard,
                    favoriteWriteMetadata = RemoteFavoriteWriteMetadata(
                        providerHash = "B3A52A7A958BF0AED0EBFBA2E9A818B7",
                        timelenMs = 269_000,
                        sizeBytes = 3_900_000,
                        providerBitrate = 128_000,
                    ),
                )
            )
        })
        val evidence = resolver.resolve(song)
        assertEquals(1, calls)
        assertEquals(songRef, evidence?.canonicalSong)
        assertEquals(3_900_000L, evidence?.sizeBytes)
        assertEquals(128_000, evidence?.providerBitrate)
    }

    @Test
    fun paidSongCanFavoriteFromReadOnlyMetadataWithoutAnyPlayableUrl() = runBlocking {
        var sourceCalls = 0
        var metadataCalls = 0
        val paidSong = song.copy(playbackAccess = PlaybackAccess.VipRequired)
        val resolver = AccountPlaylistSourceEvidenceResolver(
            sourceRepository = RemotePlaybackSourceRepository {
                sourceCalls++
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.VipRequired)
            },
            metadataOnlyResolver = { hash ->
                metadataCalls++
                assertEquals(paidSong.hash, hash)
                RemoteFavoriteWriteMetadata(
                    providerHash = requireNotNull(paidSong.hash),
                    timelenMs = 269_000,
                    sizeBytes = 4_000_000,
                    providerBitrate = 128,
                )
            },
        )
        val resolved = requireNotNull(resolver.resolve(paidSong))
        assertEquals(songRef, resolved.canonicalSong)
        assertEquals(4_000_000L, resolved.sizeBytes)
        assertEquals(1, metadataCalls)
        assertEquals(0, sourceCalls)
    }

    @Test
    fun mismatchedMetadataHashFailsClosedAndDoesNotWrite() = runBlocking {
        var sourceCalls = 0
        val resolver = AccountPlaylistSourceEvidenceResolver(
            sourceRepository = RemotePlaybackSourceRepository {
                sourceCalls++
                RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.VipRequired)
            },
            metadataOnlyResolver = {
                RemoteFavoriteWriteMetadata(
                    providerHash = "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFF",
                    timelenMs = 269_000,
                    sizeBytes = 4_000_000,
                    providerBitrate = 128,
                )
            },
        )
        assertNull(resolver.resolve(song))
        assertEquals(1, sourceCalls)
    }

    @Test
    fun invalidIdentityHashOrUnavailableSourceNeverProduceWriteTuple() = runBlocking {
        var calls = 0
        val resolver = AccountPlaylistSourceEvidenceResolver(RemotePlaybackSourceRepository {
            calls++
            RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing)
        })
        assertFalse(accountPlaylistSourceEvidenceEligible(song.copy(hash = null)))
        assertFalse(accountPlaylistSourceEvidenceEligible(song.copy(hash = "fake-hash")))
        assertFalse(accountPlaylistSourceEvidenceEligible(song.copy(id = "some-local-id")))
        assertNull(resolver.resolve(song.copy(hash = null)))
        assertNull(resolver.resolve(song.copy(id = "some-local-id")))
        assertEquals(0, calls)
        assertTrue(accountPlaylistSourceEvidenceEligible(song))
        assertNull(resolver.resolve(song))
        assertEquals(1, calls)
    }

    @Test
    fun sourceWithoutCompleteProviderWriteMetadataFailsClosed() = runBlocking {
        val resolver = AccountPlaylistSourceEvidenceResolver(RemotePlaybackSourceRepository {
            RemotePlaybackSourceResult.Success(RemotePlayableSource(
                uri = "https://example.invalid/not-played",
                resolvedQuality = AudioQuality.Standard,
                favoriteWriteMetadata = null,
            ))
        })
        assertNull(resolver.resolve(song))
    }
}
