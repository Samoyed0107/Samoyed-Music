package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.feature.download.DownloadAccess
import com.wenking.samoyedmusic.feature.download.DownloadCapabilityResult
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapability
import com.wenking.samoyedmusic.feature.download.DownloadQualityCapabilityRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistDownloadQualityStateOwnerTest {
    @Test fun unknownCatalogTierUsesProviderCapabilitiesAndDoesNotInventHiRes() = runBlocking {
        val song = song("one", AudioQuality.Unknown)
        val owner = PlaylistDownloadQualityStateOwner(DownloadQualityCapabilityRepository { query ->
            assertEquals(song.hash, query.providerContentHash)
            DownloadCapabilityResult.Success(listOf(
                capability(AudioQuality.Standard),
                capability(AudioQuality.HighQuality),
                capability(AudioQuality.SuperQuality),
            ))
        })
        owner.load(request(song), listOf(song))
        assertEquals(
            listOf(AudioQuality.Standard, AudioQuality.HighQuality, AudioQuality.SuperQuality),
            (owner.state as PlaylistDownloadQualityState.Content).options.map { it.quality },
        )
    }

    @Test fun catalogSuperQualityCannotInventMissingProviderTiers() = runBlocking {
        val song = song("one", AudioQuality.SuperQuality)
        val owner = PlaylistDownloadQualityStateOwner(DownloadQualityCapabilityRepository {
            DownloadCapabilityResult.Success(listOf(capability(AudioQuality.HighQuality)))
        })
        owner.load(request(song), listOf(song))
        assertEquals(
            listOf(AudioQuality.HighQuality),
            (owner.state as PlaylistDownloadQualityState.Content).options.map { it.quality },
        )
    }

    @Test fun intersectionAndAccessAggregationArePerQuality() = runBlocking {
        val first = song("one", AudioQuality.Unknown)
        val second = song("two", AudioQuality.SuperQuality)
        val owner = PlaylistDownloadQualityStateOwner(DownloadQualityCapabilityRepository { query ->
            DownloadCapabilityResult.Success(if (requireNotNull(query.songRef).nativeId == "one") {
                listOf(capability(AudioQuality.Standard), capability(AudioQuality.HighQuality),
                    capability(AudioQuality.SuperQuality, DownloadAccess.VipRequired))
            } else {
                listOf(capability(AudioQuality.Standard), capability(AudioQuality.HighQuality, DownloadAccess.VipRequired),
                    capability(AudioQuality.SuperQuality))
            })
        })
        owner.load(request(first, second), listOf(first, second))
        val options = (owner.state as PlaylistDownloadQualityState.Content).options
        assertEquals(listOf(AudioQuality.Standard, AudioQuality.HighQuality, AudioQuality.SuperQuality), options.map { it.quality })
        assertFalse(options[0].requiresPrivilege)
        assertTrue(options[1].requiresPrivilege)
        assertTrue(options[2].requiresPrivilege)
    }

    @Test fun restrictedOrMissingTierNeverBecomesCommonOption() = runBlocking {
        val songs = listOf(song("one", AudioQuality.SuperQuality), song("two", AudioQuality.SuperQuality))
        val owner = PlaylistDownloadQualityStateOwner(DownloadQualityCapabilityRepository { query ->
            DownloadCapabilityResult.Success(if (requireNotNull(query.songRef).nativeId == "one") {
                listOf(capability(AudioQuality.Standard), capability(AudioQuality.HighQuality, DownloadAccess.Unavailable()),
                    capability(AudioQuality.SuperQuality, DownloadAccess.Unresolved),
                    capability(AudioQuality.HiRes, DownloadAccess.AuthRequired))
            } else {
                listOf(capability(AudioQuality.Standard), capability(AudioQuality.HighQuality),
                    capability(AudioQuality.SuperQuality), capability(AudioQuality.HiRes))
            })
        })
        owner.load(request(*songs.toTypedArray()), songs)
        assertEquals(listOf(AudioQuality.Standard),
            (owner.state as PlaylistDownloadQualityState.Content).options.map { it.quality })
    }

    @Test fun failureAndEmptyNeverFallBackToStandard() = runBlocking {
        val song = song("one", AudioQuality.SuperQuality)
        val failing = PlaylistDownloadQualityStateOwner(DownloadQualityCapabilityRepository {
            DownloadCapabilityResult.Failure(RemoteDataError.Network)
        })
        failing.load(request(song), listOf(song))
        assertEquals(PlaylistDownloadQualityState.Error, failing.state)
        val empty = PlaylistDownloadQualityStateOwner(DownloadQualityCapabilityRepository {
            DownloadCapabilityResult.Success(emptyList())
        })
        empty.load(request(song), listOf(song))
        assertEquals(PlaylistDownloadQualityState.Empty, empty.state)
    }

    @Test fun validSongsAreQueriedEvenWhenSelectionContainsInvalidSong() = runBlocking {
        val valid = song("one", AudioQuality.Unknown)
        val invalid = song("two", AudioQuality.Unknown).copy(hash = null)
        val queried = mutableListOf<String>()
        val owner = PlaylistDownloadQualityStateOwner(DownloadQualityCapabilityRepository { query ->
            queried += requireNotNull(query.songRef).nativeId
            DownloadCapabilityResult.Success(listOf(capability(AudioQuality.Standard)))
        })
        owner.load(request(valid, invalid), listOf(valid, invalid))
        assertEquals(listOf("one"), queried)
        assertEquals(PlaylistDownloadQualityState.Empty, owner.state)
    }

    @Test fun staleResultCannotOverwriteNewerSelectionAndConfirmationKeepsExactTier() = runBlocking {
        val first = song("one", AudioQuality.Unknown)
        val second = song("two", AudioQuality.Unknown)
        val oldResult = CompletableDeferred<DownloadCapabilityResult>()
        val owner = PlaylistDownloadQualityStateOwner(DownloadQualityCapabilityRepository { query ->
            if (requireNotNull(query.songRef).nativeId == "one") oldResult.await()
            else DownloadCapabilityResult.Success(listOf(capability(AudioQuality.HighQuality)))
        })
        val old = launch(start = CoroutineStart.UNDISPATCHED) { owner.load(request(first), listOf(first)) }
        assertEquals(PlaylistDownloadQualityState.Loading, owner.state)
        val newRequest = request(second)
        owner.load(newRequest, listOf(second))
        oldResult.complete(DownloadCapabilityResult.Success(listOf(capability(AudioQuality.Standard))))
        old.join()
        val content = owner.state as PlaylistDownloadQualityState.Content
        assertEquals(newRequest, content.request)
        assertEquals(listOf(AudioQuality.HighQuality), content.options.map { it.quality })
        assertEquals(listOf(second) to AudioQuality.HighQuality,
            playlistDownloadConfirmation(newRequest, content, AudioQuality.HighQuality, listOf(second)))
        assertEquals(null, playlistDownloadConfirmation(newRequest, content, AudioQuality.Standard, listOf(second)))
    }

    @Test fun litePolicyShowsAllTiersButEnablesOnlyFreeStandard() = runBlocking {
        val song = song("lite-free", AudioQuality.HiRes)
        val owner = PlaylistDownloadQualityStateOwner(
            repository = DownloadQualityCapabilityRepository {
                DownloadCapabilityResult.Success(
                    listOf(
                        capability(AudioQuality.Standard),
                        capability(AudioQuality.HighQuality),
                        capability(AudioQuality.SuperQuality),
                        capability(AudioQuality.HiRes),
                    ),
                )
            },
            policy = PlaylistDownloadQualityPolicy.LiteStandardOnly,
        )

        val request = request(song)
        owner.load(request, listOf(song))
        val content = owner.state as PlaylistDownloadQualityState.Content

        assertEquals(
            listOf(AudioQuality.Standard, AudioQuality.HighQuality, AudioQuality.SuperQuality, AudioQuality.HiRes),
            content.options.map { it.quality },
        )
        assertEquals(listOf(true, false, false, false), content.options.map { it.enabled })
        assertEquals(listOf(song) to AudioQuality.Standard,
            playlistDownloadConfirmation(request, content, AudioQuality.Standard, listOf(song)))
        assertEquals(null,
            playlistDownloadConfirmation(request, content, AudioQuality.HighQuality, listOf(song)))
        assertTrue(content.options.drop(1).all { it.unavailableReason == "Lite 当前仅支持标准音质下载" })
    }

    @Test fun litePolicyDisablesStandardWhenDownloadEntitlementIsNotFree() = runBlocking {
        val song = song("lite-vip", AudioQuality.Standard)
        val owner = PlaylistDownloadQualityStateOwner(
            repository = DownloadQualityCapabilityRepository {
                DownloadCapabilityResult.Success(
                    listOf(capability(AudioQuality.Standard, DownloadAccess.VipRequired)),
                )
            },
            policy = PlaylistDownloadQualityPolicy.LiteStandardOnly,
        )

        val request = request(song)
        owner.load(request, listOf(song))
        val content = owner.state as PlaylistDownloadQualityState.Content
        val standard = content.options.single { it.quality == AudioQuality.Standard }

        assertFalse(standard.enabled)
        assertTrue(standard.requiresPrivilege)
        assertEquals("当前歌曲需要会员下载权限", standard.unavailableReason)
        assertEquals(null,
            playlistDownloadConfirmation(request, content, AudioQuality.Standard, listOf(song)))
    }

    @Test fun litePolicyDisablesFreeStandardWhenProviderRenditionHashDoesNotMatchSongIdentity() = runBlocking {
        val song = song("lite-mismatch", AudioQuality.Standard)
        val owner = PlaylistDownloadQualityStateOwner(
            repository = DownloadQualityCapabilityRepository {
                DownloadCapabilityResult.Success(
                    listOf(
                        DownloadQualityCapability(
                            AudioQuality.Standard,
                            "fedcba9876543210fedcba9876543210",
                            DownloadAccess.Free,
                        ),
                    ),
                )
            },
            policy = PlaylistDownloadQualityPolicy.LiteStandardOnly,
        )

        val request = request(song)
        owner.load(request, listOf(song))
        val standard = (owner.state as PlaylistDownloadQualityState.Content)
            .options.single { it.quality == AudioQuality.Standard }

        assertFalse(standard.enabled)
        assertEquals("标准音质下载身份不匹配", standard.unavailableReason)
        assertEquals(null,
            playlistDownloadConfirmation(request, owner.state, AudioQuality.Standard, listOf(song)))
    }

    private fun request(vararg songs: Song) = PlaylistDownloadRequest(
        PlaylistDownloadScope.Selection, songs.map(Song::id),
    )

    private fun song(nativeId: String, quality: AudioQuality) = Song(
        id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, nativeId).canonicalId(),
        hash = "0123456789abcdef0123456789abcdef",
        title = nativeId,
        artist = "Artist",
        album = null,
        artworkUrl = null,
        durationMs = 120_000,
        quality = quality,
        playbackAccess = PlaybackAccess.Unresolved,
    )

    private fun capability(quality: AudioQuality, access: DownloadAccess = DownloadAccess.Free) =
        DownloadQualityCapability(quality, "0123456789abcdef0123456789abcdef", access)
}
