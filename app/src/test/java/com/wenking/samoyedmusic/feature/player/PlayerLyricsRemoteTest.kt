package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.LyricsLookupEvidence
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
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.playback.PlaybackPresentation
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import com.wenking.samoyedmusic.playback.toCloudPlaybackQueueEntryOrNull
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerLyricsRemoteTest {
    @Test
    fun lateSongACompletion_neverOverwritesCurrentSongB() = runTest {
        val pending = mutableMapOf<String, MutableList<Continuation<RemoteDataResult<LyricsContent>>>>()
        val repository = PlayerLyricsRepository { evidence ->
            suspendCoroutine { continuation ->
                pending.getOrPut(requireNotNull(evidence.canonicalSongRef).canonicalId(), ::mutableListOf).add(continuation)
            }
        }
        val owner = PlayerLyrics(repository, this)
        val songA = remoteSong("A")
        val songB = remoteSong("B")

        owner.acceptCurrentSong(songA)
        runCurrent()
        owner.acceptCurrentSong(songB)
        runCurrent()

        pending.getValue(songA.id).single().resume(success("stale A"))
        runCurrent()
        assertEquals(PlayerLyricsLoadState.Loading(songB.id), owner.state)
        assertEquals(null, owner.content)

        pending.getValue(songB.id).single().resume(success("current B"))
        runCurrent()
        assertEquals(
            LyricsContent.PlainText(listOf("current B")),
            owner.content,
        )
    }

    @Test
    fun lateSongAError_neverPublishesAfterSongBBecomesCurrent() = runTest {
        val pending = mutableMapOf<String, MutableList<Continuation<RemoteDataResult<LyricsContent>>>>()
        val repository = PlayerLyricsRepository { evidence ->
            suspendCoroutine { continuation ->
                pending.getOrPut(requireNotNull(evidence.canonicalSongRef).canonicalId(), ::mutableListOf).add(continuation)
            }
        }
        val owner = PlayerLyrics(repository, this)
        val songA = remoteSong("A-error")
        val songB = remoteSong("B-current")

        owner.acceptCurrentSong(songA)
        runCurrent()
        owner.acceptCurrentSong(songB)
        runCurrent()

        pending.getValue(songA.id).single().resume(RemoteDataResult.Failure(RemoteDataError.Network))
        runCurrent()
        assertEquals(PlayerLyricsLoadState.Loading(songB.id), owner.state)
        assertEquals(null, owner.content)

        pending.getValue(songB.id).single().resume(success("current B"))
        runCurrent()
        assertEquals(LyricsContent.PlainText(listOf("current B")), owner.content)
    }

    @Test
    fun errorState_doesNotProjectToSuccessfulNone() = runTest {
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository { RemoteDataResult.Failure(RemoteDataError.InvalidResponse) },
            requestScope = this,
        )
        val song = remoteSong("error-projection")

        owner.acceptCurrentSong(song)
        runCurrent()

        assertEquals(PlayerLyricsLoadState.Error(song.id, RemoteDataError.InvalidResponse), owner.state)
        assertEquals(null, owner.content)
    }

    @Test
    fun retry_createsNewGenerationAndOnlyRunsFromCurrentError() = runTest {
        val pending = mutableListOf<Continuation<RemoteDataResult<LyricsContent>>>()
        val repository = PlayerLyricsRepository {
            suspendCoroutine { continuation -> pending += continuation }
        }
        val owner = PlayerLyrics(repository, this)
        val song = remoteSong("retry")

        owner.acceptCurrentSong(song)
        runCurrent()
        owner.retryCurrentSong()
        runCurrent()
        assertEquals(1, pending.size)

        pending[0].resume(RemoteDataResult.Failure(RemoteDataError.Network))
        runCurrent()
        assertTrue(owner.state is PlayerLyricsLoadState.Error)

        owner.retryCurrentSong()
        runCurrent()
        assertEquals(2, pending.size)
        assertEquals(PlayerLyricsLoadState.Loading(song.id), owner.state)

        pending[1].resume(success("retried"))
        runCurrent()
        assertEquals(LyricsContent.PlainText(listOf("retried")), owner.content)
    }

    @Test
    fun nonRemoteSong_keepsExistingStaticLyricsWithoutProviderRequest() = runTest {
        var calls = 0
        val owner = PlayerLyrics(PlayerLyricsRepository {
            calls++
            RemoteDataResult.Success(LyricsContent.None)
        }, this)

        owner.acceptCurrentSong(
            Song(
                id = "song-001",
                hash = null,
                title = "Fixture",
                artist = "Fixture",
                album = null,
                artworkUrl = null,
                durationMs = null,
                quality = AudioQuality.Standard,
                playbackAccess = PlaybackAccess.Free,
            ),
        )

        // The shared owner retains provider/catalog layers internally, but its
        // public UI projection defaults to ORIGINAL until the user opts in.
        assertEquals(
            PlayerLyricsCatalog.forSong("song-001").forDisplayMode(LyricsDisplayMode.ORIGINAL),
            owner.content,
        )
        assertEquals(LyricsDisplayMode.ORIGINAL, owner.displayMode)
        assertEquals(0, calls)
    }

    @Test
    fun sameCanonicalSongWithRicherLookupEvidence_retriesExactlyOnce() = runTest {
        val calls = mutableListOf<LyricsLookupEvidence>()
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository { evidence ->
                calls += evidence
                RemoteDataResult.Success(LyricsContent.None)
            },
            requestScope = this,
        )
        val sparse = remoteSong("same-evidence").copy(hash = null, durationMs = null)
        val richer = sparse.copy(hash = "RICHER-HASH")

        owner.acceptCurrentSong(sparse)
        runCurrent()
        owner.acceptCurrentSong(richer)
        runCurrent()
        owner.acceptCurrentSong(richer.copy(artworkUrl = "https://example.invalid/changed.jpg"))
        runCurrent()

        assertEquals(2, calls.size)
        assertEquals(listOf(null, "RICHER-HASH"), calls.map(LyricsLookupEvidence::hash))
    }

    @Test
    fun equivalentLookupEvidenceForSameCanonicalSong_doesNotDuplicateRequest() = runTest {
        var calls = 0
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository {
                calls++
                RemoteDataResult.Success(LyricsContent.None)
            },
            requestScope = this,
        )
        val song = remoteSong("equivalent")

        owner.acceptCurrentSong(song)
        runCurrent()
        owner.acceptCurrentSong(song.copy(artworkUrl = "https://example.invalid/art.jpg", quality = AudioQuality.HiRes))
        runCurrent()

        assertEquals(1, calls)
    }

    @Test
    fun providerOnlyRankPlaybackLoadsLyricsFromRealProviderEvidenceWithoutCanonicalSong() = runTest {
        val calls = mutableListOf<LyricsLookupEvidence>()
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository { evidence ->
                calls += evidence
                RemoteDataResult.Success(LyricsContent.PlainText(listOf("provider lyrics")))
            },
            requestScope = this,
        )
        val entry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("rank-provider-lyrics"),
            song = null,
            source = PlaybackQueueSource.ProviderNativeRemote,
            sourceContext = PlaybackSourceContext.KugouProviderNativeResolution(
                providerAlbumAudioId = "222",
                providerAudioId = "333",
                providerAlbumId = "444",
                providerHash = "0123456789abcdef0123456789abcdef",
                rankIdentityKey = "rank:1:kugou-album-audio:222",
            ),
            presentation = PlaybackPresentation(
                title = "Provider Only",
                artist = "Artist",
                durationMs = 245_000L,
                playbackAccess = PlaybackAccess.Unresolved,
            ),
            remoteBinding = KugouRemoteBinding(
                provenance = KugouBackendProvenance.Known(KugouBackend.LITE),
                nativeIdentity = KugouNativeIdentity(
                    KugouNativeIdentityRole.ALBUM_AUDIO_ID,
                    "222",
                ),
            ),
        )

        owner.acceptCurrentPlayback(entry)
        runCurrent()

        val evidence = calls.single()
        assertEquals(null, evidence.canonicalSongRef)
        assertEquals("222", evidence.providerAlbumAudioId)
        assertEquals("0123456789abcdef0123456789abcdef", evidence.hash)
        assertEquals(245_000L, evidence.durationMs)
        assertEquals("Artist - Provider Only", evidence.keyword)
        assertEquals(LyricsContent.PlainText(listOf("provider lyrics")), owner.content)
    }

    @Test
    fun sameProviderNativeOccurrenceWithSameEvidence_doesNotRefetch() = runTest {
        var calls = 0
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository {
                calls += 1
                RemoteDataResult.Success(LyricsContent.None)
            },
            requestScope = this,
        )
        val entry = providerNativeEntry("rank-same-evidence")

        owner.acceptCurrentPlayback(entry)
        runCurrent()
        owner.acceptCurrentPlayback(entry.copy(presentation = entry.presentation.copy(artworkUrl = "https://example.com/new.jpg")))
        runCurrent()

        assertEquals(1, calls)
    }

    @Test
    fun sameProviderNativeOccurrenceWithChangedEvidence_refetches() = runTest {
        val calls = mutableListOf<LyricsLookupEvidence>()
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository { evidence ->
                calls += evidence
                RemoteDataResult.Success(LyricsContent.None)
            },
            requestScope = this,
        )
        val entry = providerNativeEntry("rank-changed-evidence")
        val changed = entry.copy(
            sourceContext = (entry.sourceContext as PlaybackSourceContext.KugouProviderNativeResolution).copy(
                providerHash = "fedcba9876543210fedcba9876543210",
            ),
        )

        owner.acceptCurrentPlayback(entry)
        runCurrent()
        owner.acceptCurrentPlayback(changed)
        runCurrent()

        assertEquals(2, calls.size)
        assertEquals(
            listOf("0123456789abcdef0123456789abcdef", "fedcba9876543210fedcba9876543210"),
            calls.map(LyricsLookupEvidence::hash),
        )
    }

    @Test
    fun newProviderNativeOccurrence_supersedesOldEvenWithSameEvidence() = runTest {
        val pending = mutableListOf<Continuation<RemoteDataResult<LyricsContent>>>()
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository {
                suspendCoroutine { continuation -> pending += continuation }
            },
            requestScope = this,
        )
        val first = providerNativeEntry("rank-occurrence-a")
        val second = first.copy(occurrenceId = PlaybackQueueEntryId("rank-occurrence-b"))

        owner.acceptCurrentPlayback(first)
        runCurrent()
        owner.acceptCurrentPlayback(second)
        runCurrent()

        assertEquals(2, pending.size)
        assertTrue(owner.state is PlayerLyricsLoadState.Loading)
        pending[0].resume(success("stale occurrence"))
        pending[1].resume(success("current occurrence"))
        runCurrent()
        assertEquals(LyricsContent.PlainText(listOf("current occurrence")), owner.content)
    }

    @Test
    fun staleProviderNativeSuccess_cannotOverwriteCurrentOccurrence() = runTest {
        val pending = mutableListOf<Continuation<RemoteDataResult<LyricsContent>>>()
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository {
                suspendCoroutine { continuation -> pending += continuation }
            },
            requestScope = this,
        )
        val first = providerNativeEntry("rank-stale-success-a")
        val second = providerNativeEntry("rank-stale-success-b", providerAlbumAudioId = "999")

        owner.acceptCurrentPlayback(first)
        runCurrent()
        owner.acceptCurrentPlayback(second)
        runCurrent()
        pending[0].resume(success("stale provider"))
        runCurrent()

        assertTrue(owner.state is PlayerLyricsLoadState.Loading)
        assertEquals(null, owner.content)
        pending[1].resume(success("current provider"))
        runCurrent()
        assertEquals(LyricsContent.PlainText(listOf("current provider")), owner.content)
    }

    @Test
    fun staleProviderNativeFailure_cannotOverwriteCurrentOccurrence() = runTest {
        val pending = mutableListOf<Continuation<RemoteDataResult<LyricsContent>>>()
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository {
                suspendCoroutine { continuation -> pending += continuation }
            },
            requestScope = this,
        )
        val first = providerNativeEntry("rank-stale-failure-a")
        val second = providerNativeEntry("rank-stale-failure-b", providerAlbumAudioId = "999")

        owner.acceptCurrentPlayback(first)
        runCurrent()
        owner.acceptCurrentPlayback(second)
        runCurrent()
        pending[0].resume(RemoteDataResult.Failure(RemoteDataError.Network))
        runCurrent()

        assertTrue(owner.state is PlayerLyricsLoadState.Loading)
        assertEquals(null, owner.content)
        pending[1].resume(success("current provider"))
        runCurrent()
        assertEquals(LyricsContent.PlainText(listOf("current provider")), owner.content)
    }

    @Test
    fun canonicalAndProviderNativeSwitches_clearPriorLyricsAndUseCurrentEvidence() = runTest {
        val calls = mutableListOf<LyricsLookupEvidence>()
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository { evidence ->
                calls += evidence
                RemoteDataResult.Success(
                    LyricsContent.PlainText(
                        listOf(if (evidence.canonicalSongRef == null) "provider" else "canonical"),
                    ),
                )
            },
            requestScope = this,
        )
        val canonical = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("canonical-occurrence"),
            song = remoteSong("canonical-switch"),
            source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
            remoteBinding = KugouRemoteBinding(
                provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
                nativeIdentity = KugouNativeIdentity(
                    KugouNativeIdentityRole.MIX_SONG_ID,
                    "canonical-switch",
                ),
            ),
        )
        val provider = providerNativeEntry("provider-switch")

        owner.acceptCurrentPlayback(canonical)
        runCurrent()
        assertEquals(LyricsContent.PlainText(listOf("canonical")), owner.content)
        owner.acceptCurrentPlayback(provider)
        assertEquals(null, owner.content)
        runCurrent()
        assertEquals(LyricsContent.PlainText(listOf("provider")), owner.content)
        owner.acceptCurrentPlayback(canonical)
        assertEquals(null, owner.content)
        runCurrent()

        assertEquals(LyricsContent.PlainText(listOf("canonical")), owner.content)
        assertEquals(listOf(false, true, false), calls.map { it.canonicalSongRef == null })
    }

    @Test
    fun providerNativeRetry_onlyRunsFromCurrentErrorAndUsesSameEvidence() = runTest {
        val pending = mutableListOf<Continuation<RemoteDataResult<LyricsContent>>>()
        val calls = mutableListOf<LyricsLookupEvidence>()
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository { evidence ->
                calls += evidence
                suspendCoroutine { continuation -> pending += continuation }
            },
            requestScope = this,
        )
        val entry = providerNativeEntry("rank-provider-retry")

        owner.acceptCurrentPlayback(entry)
        runCurrent()
        owner.retryCurrentSong()
        runCurrent()
        assertEquals(1, pending.size)
        pending[0].resume(RemoteDataResult.Failure(RemoteDataError.Network))
        runCurrent()
        assertTrue(owner.state is PlayerLyricsLoadState.Error)

        owner.retryCurrentSong()
        runCurrent()
        assertEquals(2, pending.size)
        assertTrue(owner.state is PlayerLyricsLoadState.Loading)
        assertEquals(calls[0], calls[1])
        pending[1].resume(success("provider retry"))
        runCurrent()
        assertEquals(LyricsContent.PlainText(listOf("provider retry")), owner.content)
    }

    @Test
    fun serviceLyricsBindingObservesSharedQualifiedPlaybackIdentityRatherThanSongIdAlone() {
        val service = File("src/main/java/com/wenking/samoyedmusic/playback/PlaybackService.kt").readText()
        val app = File("src/main/java/com/wenking/samoyedmusic/SamoyedMusicApp.kt").readText()
        val viewModel = File("src/main/java/com/wenking/samoyedmusic/playback/PlaybackConnectionViewModel.kt").readText()

        assertTrue(service.contains("SharedPlayerLyricsRuntime.playerLyrics"))
        assertTrue(service.contains("oemLyricsPublisher.onPlaybackSnapshot(snapshot)"))
        assertTrue(viewModel.contains("SharedPlayerLyricsRuntime.playerLyrics"))
        assertFalse(app.contains("playerLyrics.acceptCurrentPlayback(playerState.currentOccurrence)"))
        assertFalse(app.contains("playerLyrics.acceptCurrentSong(playerState.currentSong)"))
    }

    @Test
    fun privateMusicCloudEntriesExtractHashAlbumAudioIdAndCleanedKeywordWithAndWithoutCanonicalSong() = runTest {
        val calls = mutableListOf<LyricsLookupEvidence>()
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository { evidence ->
                calls += evidence
                RemoteDataResult.Success(LyricsContent.PlainText(listOf("cloud lyrics")))
            },
            requestScope = this,
        )
        val cloudOnlyItem = CloudProviderItem(
            membershipId = CloudMembershipId(
                accountIdentity = AccountIdentity(AccountProvider.KUGOU, "u1"),
                providerKvId = "kv-1",
                sessionNamespace = KugouSessionNamespace.LITE,
            ),
            canonicalSong = null,
            providerHash = "0123456789abcdef0123456789abcdef",
            providerStandardHash = null,
            audioId = "888",
            albumAudioId = "999",
            rawFlag = null,
            sizeBytes = 1024L,
            fileName = "Jay Chou - Sunny Day.flac",
            providerTitle = null,
            providerArtist = null,
            providerAlbum = null,
            providerDurationMs = 269_000L,
        )
        val cloudOnlyEntry = requireNotNull(cloudOnlyItem.toCloudPlaybackQueueEntryOrNull())
        owner.acceptCurrentPlayback(cloudOnlyEntry)
        runCurrent()

        assertEquals(null, cloudOnlyEntry.remoteBinding)
        val cloudOnlyEvidence = calls.last()
        assertEquals(null, cloudOnlyEvidence.canonicalSongRef)
        assertEquals("0123456789abcdef0123456789abcdef", cloudOnlyEvidence.hash)
        assertEquals("999", cloudOnlyEvidence.providerAlbumAudioId)
        assertEquals("Jay Chou - Sunny Day", cloudOnlyEvidence.keyword)
        assertEquals(269_000L, cloudOnlyEvidence.durationMs)
        assertEquals(KugouBackend.LITE, cloudOnlyEvidence.backend)
        assertEquals(LyricsContent.PlainText(listOf("cloud lyrics")), owner.content)

        val canonicalCloudItem = cloudOnlyItem.copy(
            membershipId = cloudOnlyItem.membershipId.copy(
                providerKvId = "kv-2",
                sessionNamespace = KugouSessionNamespace.STANDARD,
            ),
            canonicalSong = remoteSong("cloud-canonical").copy(providerAlbumAudioId = "777"),
            albumAudioId = null,
            fileName = null,
            providerTitle = null,
            providerArtist = null,
        )
        val canonicalCloudEntry = requireNotNull(canonicalCloudItem.toCloudPlaybackQueueEntryOrNull())
        owner.acceptCurrentPlayback(canonicalCloudEntry)
        runCurrent()

        val canonicalEvidence = calls.last()
        assertEquals(canonicalCloudItem.canonicalSong?.id, canonicalEvidence.canonicalSongRef?.canonicalId())
        assertEquals("0123456789abcdef0123456789abcdef", canonicalEvidence.hash)
        assertEquals("777", canonicalEvidence.providerAlbumAudioId)
        assertEquals("Artist - cloud-canonical", canonicalEvidence.keyword)
        assertEquals(KugouBackend.STANDARD, canonicalEvidence.backend)

        // Placeholder-only cloud item without canonicalSong/fileName still extracts hash without polluting keyword.
        val placeholderCloudItem = cloudOnlyItem.copy(
            membershipId = cloudOnlyItem.membershipId.copy(providerKvId = "kv-3"),
            fileName = null,
            providerTitle = null,
            providerArtist = null,
        )
        val placeholderEvidence = requireNotNull(placeholderCloudItem.toCloudPlaybackQueueEntryOrNull()?.lyricsLookupEvidence())
        assertEquals("0123456789abcdef0123456789abcdef", placeholderEvidence.hash)
        assertEquals(null, placeholderEvidence.keyword)
    }

    @Test
    fun nonCanonicalLocalAndManagedDownloadExtractLocalPathAndCleanedKeywordWhileDemoStaysStatic() = runTest {
        val calls = mutableListOf<LyricsLookupEvidence>()
        val owner = PlayerLyrics(
            repository = PlayerLyricsRepository { evidence ->
                calls += evidence
                RemoteDataResult.Success(LyricsContent.None)
            },
            requestScope = this,
        )
        val downloadEntry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("dl-non-canonical"),
            song = Song(
                id = "download-local-42",
                hash = "abcdef0123456789abcdef0123456789",
                title = "Midnight City",
                artist = "未知歌手",
                album = null,
                artworkUrl = null,
                durationMs = 210_000L,
                quality = AudioQuality.Standard,
                playbackAccess = PlaybackAccess.Free,
            ),
            source = PlaybackQueueSource.ManagedDownload,
            sourceContext = PlaybackSourceContext.LocalMediaLocation("/storage/emulated/0/Music/midnight.flac"),
        )
        owner.acceptCurrentPlayback(downloadEntry)
        runCurrent()

        assertEquals(null, downloadEntry.remoteBinding)
        val evidence = calls.single()
        assertEquals(null, evidence.canonicalSongRef)
        assertEquals("abcdef0123456789abcdef0123456789", evidence.hash)
        assertEquals("Midnight City", evidence.keyword)
        assertEquals("/storage/emulated/0/Music/midnight.flac", evidence.localMediaLocation)
        assertEquals(KugouBackend.STANDARD, evidence.backend)

        val demoEntry = PlaybackQueueEntry(
            occurrenceId = PlaybackQueueEntryId("demo-1"),
            song = Song(
                id = "song-001",
                hash = null,
                title = "Demo",
                artist = "Demo Artist",
                album = null,
                artworkUrl = null,
                durationMs = 180_000L,
                quality = AudioQuality.Standard,
                playbackAccess = PlaybackAccess.Free,
            ),
            source = PlaybackQueueSource.LocalLibrary,
            sourceContext = PlaybackSourceContext.DeterministicDemo("demo-asset-1"),
        )
        owner.acceptCurrentPlayback(demoEntry)
        runCurrent()

        assertEquals(1, calls.size)
        assertEquals(
            PlayerLyricsCatalog.forSong("song-001").forDisplayMode(LyricsDisplayMode.ORIGINAL),
            owner.content,
        )
    }

    private fun success(text: String): RemoteDataResult<LyricsContent> =
        RemoteDataResult.Success(LyricsContent.PlainText(listOf(text)))

    private fun providerNativeEntry(
        occurrenceId: String,
        providerAlbumAudioId: String = "222",
    ): PlaybackQueueEntry = PlaybackQueueEntry(
        occurrenceId = PlaybackQueueEntryId(occurrenceId),
        song = null,
        source = PlaybackQueueSource.ProviderNativeRemote,
        sourceContext = PlaybackSourceContext.KugouProviderNativeResolution(
            providerAlbumAudioId = providerAlbumAudioId,
            providerAudioId = "333",
            providerAlbumId = "444",
            providerHash = "0123456789abcdef0123456789abcdef",
            rankIdentityKey = "rank:1:kugou-album-audio:$providerAlbumAudioId",
        ),
        presentation = PlaybackPresentation(
            title = "Provider Only",
            artist = "Artist",
            durationMs = 245_000L,
            playbackAccess = PlaybackAccess.Unresolved,
        ),
        remoteBinding = KugouRemoteBinding(
            provenance = KugouBackendProvenance.Known(KugouBackend.LITE),
            nativeIdentity = KugouNativeIdentity(
                KugouNativeIdentityRole.ALBUM_AUDIO_ID,
                providerAlbumAudioId,
            ),
        ),
        rankIdentityKey = "rank:1:kugou-album-audio:$providerAlbumAudioId",
    )

    private fun remoteSong(nativeId: String) = Song(
        id = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Song,
            nativeId,
        ).canonicalId(),
        hash = "0123456789abcdef0123456789abcdef",
        title = nativeId,
        artist = "Artist",
        album = null,
        artworkUrl = null,
        durationMs = 120_000L,
        quality = AudioQuality.Standard,
        playbackAccess = PlaybackAccess.Free,
    )
}
