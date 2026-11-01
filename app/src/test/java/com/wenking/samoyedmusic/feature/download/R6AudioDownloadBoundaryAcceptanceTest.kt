package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.download.*
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.feature.download.data.persistence.*
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.songaction.*
import com.wenking.samoyedmusic.playback.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** R6 acceptance witnesses for backend authority, hash binding, persistence, and qualified state. */
class R6AudioDownloadBoundaryAcceptanceTest {
    private val hash = "0123456789abcdef0123456789abcdef"
    private val changed = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    private val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "123")
    private fun song(quality: AudioQuality = AudioQuality.Standard) = Song(ref.canonicalId(), hash, "R5 Song", "Artist", null, null, 1000, quality, PlaybackAccess.Free)
    private fun action(backend: KugouBackend) = remoteSongActionRequest(song(), SongActionContext.RemoteCatalog).copy(
        playbackEntry = PlaybackQueueEntry(song = song(), source = PlaybackQueueSource.RemoteCatalog, sourceContext = PlaybackSourceContext.RemoteResolution,
            remoteBinding = KugouRemoteBinding(KugouBackendProvenance.Known(backend), KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "123"))))
    private fun capability(access: DownloadAccess, rendition: String = hash) = KugouDownloadPrivilegeEvidence(mapOf(AudioQuality.Standard to
        KugouDownloadRenditionEvidence(DownloadQualityCapability(AudioQuality.Standard, rendition, access), KugouDownloadProviderPrivilege(null, null, null, null))))
    private fun source(rendition: String = hash) = KugouDownloadSourceEvidence(1, null, null, null,
        listOf("https://fsandroid.kugou.com/never-fetched.mp3"), emptyList(), "mp3", 1000, 128000, 8, rendition, 0, "128", emptyList(), 0)

    @Test fun liteVipAndAuthRevalidationFailClosedWithoutStandardAuthDispatch() = runBlocking {
        val lite = action(KugouBackend.LITE)
        assertTrue(lite.isLiteDownloadRequest())
        val admission = evaluateLiteStandardDownloadEligibility(listOf(lite.song), DownloadQualityCapabilityRepository {
            DownloadCapabilityResult.Success(listOf(DownloadQualityCapability(AudioQuality.Standard, hash, DownloadAccess.Free)))
        })
        assertEquals(1, admission.eligibleSongs.size)
        val durableRequest = downloadRequestFor(
            admission.eligibleSongs.single(),
            requireNotNull(requestedDownloadQualityFor(lite)),
            requestedDownloadBackendFor(lite),
        )!!
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), durableRequest.backendProvenance)

        listOf(DownloadAccess.VipRequired, DownloadAccess.AuthRequired).forEach { access ->
            var standardAuthCalls = 0
            var anonymousCalls = 0
            val repository = KugouDownloadSourceRepository(
                privilegeDataSource = KugouDownloadPrivilegeDataSource {
                    RemoteDataResult.Success(capability(access))
                },
                sourceDataSource = KugouDownloadSourceDataSource { _, _ ->
                    anonymousCalls++
                    RemoteDataResult.Success(source())
                },
                authenticatedSourceDataSource = KugouAuthenticatedDownloadSourceDataSource { _, _, _ ->
                    standardAuthCalls++
                    KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.LoggedOut)
                },
            )
            val result = repository.resolve(durableRequest)
            assertTrue(result is DownloadSourceResult.Failure)
            assertTrue((result as DownloadSourceResult.Failure).failure is DownloadSourceFailure.AccessRestricted)
            assertEquals(0, standardAuthCalls)
            assertEquals(0, anonymousCalls)
        }
    }

    @Test fun liteFreeAuthorityRemainsQualifiedAndUsesAnonymousSource() = runBlocking {
        val lite = action(KugouBackend.LITE)
        val request = downloadRequestFor(
            lite.song,
            requireNotNull(requestedDownloadQualityFor(lite)),
            requestedDownloadBackendFor(lite),
        )!!
        var anonymousCalls = 0
        var standardAuthCalls = 0
        val result = KugouDownloadSourceRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource { RemoteDataResult.Success(capability(DownloadAccess.Free)) },
            sourceDataSource = KugouDownloadSourceDataSource { _, _ ->
                anonymousCalls++
                RemoteDataResult.Success(source())
            },
            authenticatedSourceDataSource = KugouAuthenticatedDownloadSourceDataSource { _, _, _ ->
                standardAuthCalls++
                KugouAuthenticatedTrackerDataResult.Failure(KugouAuthenticatedTrackerFailure.LoggedOut)
            },
        ).resolve(request)
        assertTrue(result is DownloadSourceResult.Success)
        assertEquals(KugouBackendProvenance.Known(KugouBackend.LITE), request.backendProvenance)
        assertEquals(hash, (result as DownloadSourceResult.Success).descriptor.providerRenditionHash)
        assertEquals(1, anonymousCalls)
        assertEquals(0, standardAuthCalls)
    }

    @Test fun liteChangedStandardRenditionFailsClosedBeforeSourceDispatch() = runBlocking {
        val lite = action(KugouBackend.LITE)
        val request = downloadRequestFor(
            lite.song,
            requireNotNull(requestedDownloadQualityFor(lite)),
            requestedDownloadBackendFor(lite),
        )!!
        var sourceCalls = 0
        val result = KugouDownloadSourceRepository(
            privilegeDataSource = KugouDownloadPrivilegeDataSource {
                RemoteDataResult.Success(capability(DownloadAccess.Free, changed))
            },
            sourceDataSource = KugouDownloadSourceDataSource { _, _ ->
                sourceCalls++
                RemoteDataResult.Success(source(changed))
            },
        ).resolve(request)
        assertTrue(result is DownloadSourceResult.Failure)
        assertTrue((result as DownloadSourceResult.Failure).failure is DownloadSourceFailure.InvalidSource)
        assertEquals(0, sourceCalls)
    }

    @Test fun canonicalBackendAuthorityPersistsAndSeparatesStableIdentity() {
        val lite = action(KugouBackend.LITE)
        val standard = action(KugouBackend.STANDARD)
        val a = downloadRequestFor(lite.song, requireNotNull(requestedDownloadQualityFor(lite)), requestedDownloadBackendFor(lite))!!
        val b = downloadRequestFor(standard.song, AudioQuality.Standard, requestedDownloadBackendFor(standard))!!
        assertNotEquals(a, b)
        assertNotEquals(a.stableId, b.stableId)
        var payload: String? = null
        val file = object : ManagedDownloadStateFile {
            override fun read() = payload
            override fun write(value: String) { payload = value }
        }
        val repo = AtomicFileManagedDownloadRepository(file)
        repo.putAttempt(
            ManagedDownloadAttempt(
                a.stableId,
                a,
                ManagedDownloadPresentationMetadata("R6", "Artist", null, null, 1000),
                "D:/r6-never-opened.part",
                ManagedDownloadAttemptPhase.Paused,
                updatedAtEpochMillis = 1,
            ),
        )
        val reopened = AtomicFileManagedDownloadRepository(file)
        assertEquals(a, reopened.getAttempt(a.stableId)!!.requestIdentity)
        assertNull(reopened.getAttempt(b.stableId))
        assertTrue(payload!!.contains("\"backend\":\"LITE\""))
    }

    @Test fun standardHqCompletionDoesNotSatisfyLiteStandardState() {
        val hq = downloadRequestFor(
            song(AudioQuality.HighQuality),
            AudioQuality.HighQuality,
            KugouBackendProvenance.Known(KugouBackend.STANDARD),
        )!!
        val completed = CompletedDownload(
            hq.stableId, hq, ref, AudioQuality.HighQuality, AudioQuality.HighQuality, changed,
            DownloadContainerFamily.Mp3, "mp3", "audio/mpeg", MediaStoreAssetKey("external_primary", 123), 8, 1,
            ManagedDownloadPresentationMetadata("R6", "Artist", null, null, 1000), ManagedDownloadAvailability.Available,
        )
        val state = ProductionDownloadRootState(
            durableState = ManagedDownloadPersistentState(completedById = mapOf(hq.stableId to completed)),
            songStates = mapOf(ref.canonicalId() to ProductionDownloadState.Completed(completed)),
            initialized = true,
            qualifiedStates = mapOf(hq.stableId to ProductionDownloadState.Completed(completed)),
        )
        val lite = action(KugouBackend.LITE)
        val resolved = resolveSongDownloadState(
            lite.song,
            state,
            requestedDownloadQualityFor(lite),
            requestedDownloadBackendFor(lite),
        ) { _, _ -> error("Standard HQ must not satisfy Lite Standard") }
        assertTrue(resolved is SongDownloadState.Available)
        val actions = songActionsFor(
            lite.copy(capabilities = lite.capabilities.copy(downloadState = resolved)),
            isFavorite = false,
        )
        assertTrue(actions.any { it.id == SongActionId.Download })
        assertFalse(actions.any { it.id == SongActionId.DeleteDownload })
    }

    @Test fun sameLiteSongAndQualityDeduplicatesWithoutBlockingStandardHq() {
        val lite = action(KugouBackend.LITE)
        val liteRequest = downloadRequestFor(
            lite.song,
            AudioQuality.Standard,
            KugouBackendProvenance.Known(KugouBackend.LITE),
        )!!
        val sameLaneChangedHash = DownloadRequestIdentity(
            liteRequest.songRef,
            AudioQuality.Standard,
            changed,
            backendProvenance = KugouBackendProvenance.Known(KugouBackend.LITE),
        )
        val standardHq = DownloadRequestIdentity(
            liteRequest.songRef,
            AudioQuality.HighQuality,
            changed,
            backendProvenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
        )
        var payload: String? = null
        val file = object : ManagedDownloadStateFile {
            override fun read() = payload
            override fun write(value: String) { payload = value }
        }
        val repo = AtomicFileManagedDownloadRepository(file)
        repo.putAttempt(
            ManagedDownloadAttempt(
                liteRequest.stableId,
                liteRequest,
                ManagedDownloadPresentationMetadata("R6", "Artist", null, null, 1000),
                "D:/r6.part",
                ManagedDownloadAttemptPhase.Paused,
                updatedAtEpochMillis = 1,
            ),
        )
        assertTrue(repo.hasBlockingIdentity(sameLaneChangedHash))
        assertFalse(repo.hasBlockingIdentity(standardHq))
    }
}
