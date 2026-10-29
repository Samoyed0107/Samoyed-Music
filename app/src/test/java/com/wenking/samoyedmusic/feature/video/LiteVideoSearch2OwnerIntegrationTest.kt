package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.KugouCapability
import com.wenking.samoyedmusic.data.remote.kugou.KugouOperationRouteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouRequestProfiles
import com.wenking.samoyedmusic.data.remote.kugou.KugouRoutingPolicy
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoLeafPolicy
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvOwnerState
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvPhase
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvReply
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvRequest
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvRightsDecision
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvRightsPolicy
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvTransport
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoRenditionRole
import com.wenking.samoyedmusic.feature.search.LiteVideoSearch2EpochContext
import com.wenking.samoyedmusic.feature.search.LiteVideoSearch2Occurrence
import com.wenking.samoyedmusic.feature.search.RoutedSearchVideoResult
import com.wenking.samoyedmusic.feature.search.SearchVideo1ActionMode
import com.wenking.samoyedmusic.feature.search.SearchVideoResult
import com.wenking.samoyedmusic.feature.search.SearchVideoResults
import com.wenking.samoyedmusic.feature.search.liteVideo1OwnerBindingOrNull
import com.wenking.samoyedmusic.feature.search.liteVideo1RouteCandidateOrNull
import com.wenking.samoyedmusic.feature.search.qualifySearchVideoResults
import com.wenking.samoyedmusic.feature.search.searchVideo1ActionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteVideoSearch2OwnerIntegrationTest {
    private val mkv = "3B1F32C55F9774501794213C09168A18"
    private val detail = fixture("detail_real_sanitized.json")
    private val privilege = fixture("privilege_real_sanitized.json")

    private class FakeTransport : LiteVideoMvTransport {
        data class Sent(
            val request: LiteVideoMvRequest,
            val callback: (LiteVideoMvReply) -> Unit,
        ) {
            fun deliver(body: String) = callback(LiteVideoMvReply(request.exchangeId, body))
        }

        val sent = mutableListOf<Sent>()
        var onDispatch: ((Sent) -> Unit)? = null

        override fun dispatch(request: LiteVideoMvRequest, complete: (LiteVideoMvReply) -> Unit) {
            val dispatch = Sent(request, complete)
            sent += dispatch
            onDispatch?.invoke(dispatch)
        }
    }

    @Test
    fun liteSearch2BindingKeepsNativeMvIdHashProfilesEpochsAndOccurrences() {
        val row = routed(KugouBackend.LITE)
        assertEquals(SearchVideo1ActionMode.LITE_REAL_VIDEO_CANDIDATE, row.searchVideo1ActionMode())

        val binding = requireNotNull(
            row.liteVideo1OwnerBindingOrNull(
                role = LiteVideoRenditionRole.Mp4Sd,
                epochContext = LiteVideoSearch2EpochContext.anonymous(namespaceEpoch = 7L, credentialEpoch = 9L),
                occurrence = LiteVideoSearch2Occurrence(selectionOccurrence = 11L, navigationOccurrence = 13L),
            ),
        )

        assertEquals(KugouBackend.LITE, binding.selectedBackend)
        assertEquals("117613", binding.selection.mvId.value)
        assertEquals(mkv, binding.selection.searchMkvHash.value)
        assertEquals(LiteVideoRenditionRole.Mp4Sd, binding.selection.role)
        assertEquals(
            com.wenking.samoyedmusic.data.remote.kugou.LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            binding.selection.endpointProfile,
        )
        assertEquals("anonymous-lite", binding.selection.namespace)
        assertEquals(7L, binding.selection.namespaceEpoch)
        assertEquals("anonymous", binding.selection.credentialSubject)
        assertEquals(9L, binding.selection.credentialEpoch)
        assertEquals(11L, binding.occurrence.selectionOccurrence)
        assertEquals(13L, binding.occurrence.navigationOccurrence)
        assertEquals(KugouBackend.LITE, binding.searchProfileId.backend)
        assertTrue(binding.qualifiedRowKey.contains("|LITE|Videos|VIDEO_ID|117613|SEARCH_VIDEOS|"))
    }

    @Test
    fun standardRowKeepsExistingCanonicalSharedVideoDestination() {
        val row = routed(KugouBackend.STANDARD)
        assertEquals(SearchVideo1ActionMode.STANDARD_SHARED_VIDEO, row.searchVideo1ActionMode())
        assertNull(
            row.liteVideo1OwnerBindingOrNull(
                LiteVideoRenditionRole.Mp4Sd,
                LiteVideoSearch2EpochContext.anonymous(0L),
                LiteVideoSearch2Occurrence(1L, 1L),
            ),
        )
        assertEquals(
            "video/remote/" + row.result.video.id,
            AppDestination.RemoteVideoGraph.routeFor(row.result.video.id),
        )
    }

    @Test
    fun productionOfflineOnlyAdmissionNeverInvokesTransportOrExposesOwnerRequest() {
        val transport = FakeTransport()
        val runtime = LiteVideoSearch2OwnerIntegration(transport)
        val binding = binding(routed(KugouBackend.LITE), selection = 1L, navigation = 1L)

        assertTrue(runtime.open(binding) is LiteVideoSearch2IntegrationState.Unavailable)
        assertTrue(transport.sent.isEmpty())
        assertEquals(LiteVideoMvOwnerState.Idle, runtime.ownerSnapshot())

        assertTrue(runtime.retry(1L) is LiteVideoSearch2IntegrationState.Unavailable)
        assertTrue(transport.sent.isEmpty())
    }

    @Test
    fun repeatedSelectionRetryAndDuplicateOccurrenceHaveExactFreshnessSemantics() {
        val transport = FakeTransport()
        val runtime = admittedRuntime(transport)
        val row = routed(KugouBackend.LITE)
        val first = binding(row, selection = 1L, navigation = 1L)

        val firstRequest = (runtime.open(first) as LiteVideoSearch2IntegrationState.OwnerActive).request
        runtime.open(first)
        assertEquals(1, transport.sent.size)

        val second = binding(row, selection = 2L, navigation = 2L)
        val secondRequest = (runtime.open(second) as LiteVideoSearch2IntegrationState.OwnerActive).request
        assertEquals(2, transport.sent.size)
        assertNotEquals(firstRequest.generation, secondRequest.generation)
        assertNotEquals(firstRequest.exchangeId, secondRequest.exchangeId)

        val retry = (runtime.retry(1L) as LiteVideoSearch2IntegrationState.OwnerActive).request
        assertEquals(3, transport.sent.size)
        runtime.retry(1L)
        assertEquals(3, transport.sent.size)
        assertNotEquals(secondRequest.generation, retry.generation)
        assertNotEquals(secondRequest.attempt, retry.attempt)
    }

    @Test
    fun aToBToAStaleCallbackBackendEpochAndDisposalCannotCrossAuthority() {
        val transport = FakeTransport()
        val runtime = admittedRuntime(transport)
        val a1 = binding(routed(KugouBackend.LITE, "117613"), 1L, 1L)
        val b = binding(routed(KugouBackend.LITE, "117614"), 2L, 2L)
        val a2 = binding(routed(KugouBackend.LITE, "117613"), 3L, 3L)

        runtime.open(a1)
        runtime.open(b)
        runtime.open(a2)
        assertEquals(3, transport.sent.size)
        runtime.open(a1) // stale navigation occurrence must not re-open the first A
        assertEquals(3, transport.sent.size)
        transport.sent[0].deliver(detail)
        assertEquals(3, transport.sent.size)
        assertEquals(
            "117613",
            (runtime.ownerSnapshot() as LiteVideoMvOwnerState.Pending).request.selection.mvId.value,
        )

        runtime.onBackendChanged(KugouBackend.STANDARD)
        assertEquals(LiteVideoSearch2IntegrationState.Idle, runtime.snapshot())
        transport.sent[2].deliver(detail)
        assertEquals(LiteVideoMvOwnerState.Idle, runtime.ownerSnapshot())

        runtime.open(binding(routed(KugouBackend.LITE), 4L, 4L))
        runtime.onEpochChanged(LiteVideoSearch2EpochContext.anonymous(namespaceEpoch = 99L))
        assertEquals(LiteVideoSearch2IntegrationState.Idle, runtime.snapshot())

        runtime.open(binding(routed(KugouBackend.LITE), 5L, 5L))
        runtime.dispose()
        assertEquals(LiteVideoSearch2IntegrationState.Disposed, runtime.snapshot())
        assertEquals(LiteVideoMvOwnerState.Idle, runtime.ownerSnapshot())
        assertThrows(IllegalStateException::class.java) {
            runtime.open(binding(routed(KugouBackend.LITE), 6L, 6L))
        }
    }

    @Test
    fun defaultOriginalRightsRequestsSourceExplicitUnverifiedBlocksAndRecreatedOwnerRejectsOldCallbacks() {
        val oldTransport = FakeTransport()
        val oldRuntime = admittedRuntime(oldTransport)
        val binding = binding(routed(KugouBackend.LITE), 1L, 1L)
        oldRuntime.open(binding)
        oldTransport.sent[0].deliver(detail)
        assertEquals(LiteVideoMvPhase.PRIVILEGE, oldTransport.sent[1].request.phase)
        oldTransport.sent[1].deliver(privilege)
        assertEquals(3, oldTransport.sent.size)
        assertEquals(LiteVideoMvPhase.SOURCE, oldTransport.sent[2].request.phase)
        assertTrue(oldRuntime.ownerSnapshot() is LiteVideoMvOwnerState.Pending)

        val deniedTransport = FakeTransport()
        val explicitlyUnverified = admittedRuntime(
            deniedTransport,
            LiteVideoMvRightsPolicy { LiteVideoMvRightsDecision.UNVERIFIED },
        )
        explicitlyUnverified.open(binding)
        deniedTransport.sent[0].deliver(detail)
        deniedTransport.sent[1].deliver(privilege)
        assertEquals(2, deniedTransport.sent.size)
        assertEquals(
            LiteVideoMvRightsDecision.UNVERIFIED,
            (explicitlyUnverified.ownerSnapshot() as LiteVideoMvOwnerState.Denied).decision,
        )

        val stale = oldTransport.sent[0]
        oldRuntime.dispose()
        val newTransport = FakeTransport()
        val recreated = admittedRuntime(newTransport)
        recreated.open(binding.copy(occurrence = LiteVideoSearch2Occurrence(2L, 2L)))
        stale.deliver(detail)
        assertEquals(1, newTransport.sent.size)
        assertTrue(recreated.ownerSnapshot() is LiteVideoMvOwnerState.Pending)
    }

    @Test
    fun authorityChangesWhileIdleRejectStaleAndAcceptGenuinelyCurrentBinding() {
        val transport = FakeTransport()
        val runtime = admittedRuntime(transport)
        val row = routed(KugouBackend.LITE)
        val stale = binding(row, 1L, 1L)

        runtime.onBackendChanged(KugouBackend.STANDARD)
        runtime.onEpochChanged(LiteVideoSearch2EpochContext.anonymous(9L))
        assertEquals(LiteVideoSearch2IntegrationState.Idle, runtime.open(stale))
        assertTrue(transport.sent.isEmpty())

        runtime.onBackendChanged(KugouBackend.LITE)
        assertEquals(
            LiteVideoSearch2IntegrationState.Idle,
            runtime.open(stale.copy(occurrence = LiteVideoSearch2Occurrence(2L, 2L))),
        )
        assertTrue(transport.sent.isEmpty())

        runtime.onEpochChanged(LiteVideoSearch2EpochContext.anonymous(10L))
        val fresh = requireNotNull(
            row.liteVideo1OwnerBindingOrNull(
                LiteVideoRenditionRole.Mp4Sd,
                LiteVideoSearch2EpochContext.anonymous(10L),
                LiteVideoSearch2Occurrence(2L, 2L),
            ),
        )
        assertTrue(runtime.open(fresh) is LiteVideoSearch2IntegrationState.OwnerActive)
        assertEquals(1, transport.sent.size)
    }

    @Test
    fun paginationRefreshPreservesActiveOwnerAndAllowsNewCandidateSelection() {
        val epoch = LiteVideoSearch2EpochContext.anonymous(0L)
        val activeTransport = FakeTransport()
        val active = admittedRuntime(activeTransport)
        val a = routed(KugouBackend.LITE, "117613")
        val b = routed(KugouBackend.LITE, "117614")
        val c = routed(KugouBackend.LITE, "117615")
        val opened = active.open(binding(a, 1L, 1L))
        assertTrue(opened is LiteVideoSearch2IntegrationState.OwnerActive)

        active.updateAvailableCandidatesWithoutRetiringActiveSession(
            KugouBackend.LITE, epoch, listOfNotNull(
                a.liteVideo1RouteCandidateOrNull(),
                b.liteVideo1RouteCandidateOrNull(),
            ),
        )
        active.updateAvailableCandidatesWithoutRetiringActiveSession(
            KugouBackend.LITE, epoch, listOfNotNull(
                a.liteVideo1RouteCandidateOrNull(),
                b.liteVideo1RouteCandidateOrNull(),
                c.liteVideo1RouteCandidateOrNull(),
            ),
        )
        assertTrue(active.snapshot() is LiteVideoSearch2IntegrationState.OwnerActive)
        assertTrue(active.ownerSnapshot() is LiteVideoMvOwnerState.Pending)
        assertEquals(1, activeTransport.sent.size)

        val idleTransport = FakeTransport()
        val idle = admittedRuntime(idleTransport)
        idle.onBackendChanged(KugouBackend.LITE)
        idle.onEpochChanged(epoch)
        idle.observeSearch2Candidates(
            KugouBackend.LITE, epoch, listOfNotNull(a.liteVideo1RouteCandidateOrNull()),
        )
        val refreshed = idle.updateAvailableCandidatesWithoutRetiringActiveSession(
            KugouBackend.LITE, epoch, listOfNotNull(
                a.liteVideo1RouteCandidateOrNull(),
                b.liteVideo1RouteCandidateOrNull(),
            ),
        ) as LiteVideoSearch2IntegrationState.AwaitingRenditionRole
        assertEquals(2, refreshed.candidates.size)
        assertTrue(
            idle.openCandidate(requireNotNull(b.liteVideo1RouteCandidateOrNull()), LiteVideoRenditionRole.Mp4Sd)
                is LiteVideoSearch2IntegrationState.OwnerActive,
        )
        assertEquals(1, idleTransport.sent.size)
    }

    @Test
    fun staleRetryAfterAuthorityChangeCannotDispatch() {
        val transport = FakeTransport()
        val runtime = admittedRuntime(transport)
        runtime.open(binding(routed(KugouBackend.LITE), 1L, 1L))
        assertEquals(1, transport.sent.size)

        runtime.onEpochChanged(LiteVideoSearch2EpochContext.anonymous(99L))
        assertEquals(LiteVideoSearch2IntegrationState.Idle, runtime.retry(1L))
        assertEquals(1, transport.sent.size)
        assertEquals(LiteVideoMvOwnerState.Idle, runtime.ownerSnapshot())
    }

    @Test
    fun reentrantRetryInvalidationCannotPublishObsoleteOwnerActive() {
        val transport = FakeTransport()
        val runtime = admittedRuntime(transport)
        runtime.open(binding(routed(KugouBackend.LITE), 1L, 1L))
        transport.onDispatch = { if (transport.sent.size == 2) runtime.invalidate() }

        assertEquals(LiteVideoSearch2IntegrationState.Idle, runtime.retry(1L))
        assertEquals(2, transport.sent.size)
        assertEquals(LiteVideoMvOwnerState.Idle, runtime.ownerSnapshot())
    }

    private fun admittedRuntime(
        transport: FakeTransport,
        rightsPolicy: LiteVideoMvRightsPolicy? = null,
    ) = LiteVideoSearch2OwnerIntegration(
        transport = transport,
        rightsPolicy = rightsPolicy ?: com.wenking.samoyedmusic.data.remote.kugou.LiteVideoOriginalForegroundRightsPolicy,
        dispatchAdmission = LiteVideoSearch2DispatchAdmission { true },
    )

    private fun binding(
        row: RoutedSearchVideoResult,
        selection: Long,
        navigation: Long,
    ) = requireNotNull(
        row.liteVideo1OwnerBindingOrNull(
            role = LiteVideoRenditionRole.Mp4Sd,
            epochContext = LiteVideoSearch2EpochContext.anonymous(0L),
            occurrence = LiteVideoSearch2Occurrence(selection, navigation),
        ),
    )

    private fun routed(
        backend: KugouBackend,
        mvId: String = "117613",
    ): RoutedSearchVideoResult {
        val routeBinding = KugouOperationRouteBinding(
            capability = KugouCapability.SEARCH_VIDEOS,
            requestedBackend = backend,
            actualBackend = backend,
            profileId = when (backend) {
                KugouBackend.LITE -> KugouRequestProfiles.ACCEPTED_LITE_SEARCH_VIDEOS_3116_11440.id
                KugouBackend.STANDARD -> KugouRequestProfiles.STANDARD_SEARCH_VIDEOS_1005_20489.id
            },
            routingPolicy = KugouRoutingPolicy.PreferenceBasedNewOperation,
        )
        val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, mvId)
        return qualifySearchVideoResults(
            SearchVideoResults(
                totalCount = 1,
                videos = listOf(
                    SearchVideoResult(
                        video = Video(ref, "MV " + mvId, 1_000L),
                        searchMvHash = if (backend == KugouBackend.LITE) mkv else null,
                    ),
                ),
            ),
            routeBinding,
        ).videos.single()
    }

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("kugou/lite-mv/" + name)).readText()
}
