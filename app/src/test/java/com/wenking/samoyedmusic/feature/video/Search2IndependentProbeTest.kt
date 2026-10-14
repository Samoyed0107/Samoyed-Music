package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.search.*
import com.wenking.samoyedmusic.feature.search.remote.KugouLiteVideoSearchRemoteDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test

/** Retained R1 independent 26-control adversarial suite, promoted to tracked R2 regression. */
class Search2IndependentProbeTest {
    private fun fixture(name: String) = requireNotNull(javaClass.classLoader!!.getResource(name)).readText()
    private val detail get() = fixture("kugou/lite-mv/detail_real_sanitized.json")
    private val privilege get() = fixture("kugou/lite-mv/privilege_real_sanitized.json")

    private fun realRow(): RoutedSearchVideoResult {
        var requests = 0
        val repo = KugouLiteVideoSearchRemoteDataSource(
            requestFactory = KugouLiteVideoSearchRequestFactory(
                KugouAnonymousContext(mid = "123456789012345678901234567890123456789"),
            ) { 1_760_000_000L },
            executeRequest = { request ->
                requests++
                assertEquals("/v1/search/mv", request.url.encodedPath)
                RemoteDataResult.Success(KugouHttpResponse(200, fixture("lite_video_search_first_page_sample.json")))
            },
        )
        val search = SearchVideoStateOwner(
            repository = repo,
            videoRelationRepository = VideoRelationRepository { error("Lite must not enrich Standard song relations") },
            requestScope = CoroutineScope(Dispatchers.Unconfined),
        )
        search.ensureSubmittedOperation(SearchSubmittedOperation("周杰伦", KugouBackend.LITE, 1L))
        assertEquals(1, requests)
        return (search.state as SearchVideoRemoteState.Content).routedResults!!.videos.first()
    }

    private fun binding(n: Long = 1L, row: RoutedSearchVideoResult = realRow(), epoch: Long = 0L) =
        requireNotNull(row.liteVideo1OwnerBindingOrNull(
            LiteVideoRenditionRole.Mp4Sd,
            LiteVideoSearch2EpochContext.anonymous(epoch),
            LiteVideoSearch2Occurrence(n, n),
        ))

    private class Fake : LiteVideoMvTransport {
        data class Sent(val request: LiteVideoMvRequest, val callback: (LiteVideoMvReply) -> Unit) {
            fun reply(body: String, exchange: String = request.exchangeId) = callback(LiteVideoMvReply(exchange, body))
        }
        val sent = mutableListOf<Sent>()
        var hook: ((Sent) -> Unit)? = null
        override fun dispatch(request: LiteVideoMvRequest, complete: (LiteVideoMvReply) -> Unit) {
            val s = Sent(request, complete)
            sent += s
            hook?.invoke(s)
        }
    }
    private fun admitted(fake: Fake, policy: LiteVideoMvRightsPolicy = LiteVideoMvRightsPolicy { LiteVideoMvRightsDecision.UNVERIFIED }) =
        LiteVideoSearch2OwnerIntegration(fake, policy, LiteVideoSearch2DispatchAdmission { true })

    @Test fun realSearch2ProductionPipelinePreservesTypedIdentity() {
        val row = realRow()
        val b = binding(row = row)
        assertEquals("117613", b.selection.mvId.value)
        assertEquals("3B1F32C55F9774501794213C09168A18", b.selection.searchMkvHash.value)
        assertEquals(KugouBackend.LITE, b.selectedBackend)
        assertEquals(row.qualifiedRowKey, b.qualifiedRowKey)
        assertEquals(LiteVideoLeafPolicy.OFFLINE_ONLY, b.selection.endpointProfile)
        assertEquals(LiteVideoRenditionRole.Mp4Sd, b.selection.role)
        assertEquals(1L, b.occurrence.selectionOccurrence)
    }
    @Test fun mismatchedBackendRowRejected() {
        val row = realRow()
        assertEquals(SearchVideo1ActionMode.INVALID, row.copy(remoteBinding = row.remoteBinding.copy(
            provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
        )).searchVideo1ActionMode())
    }
    @Test fun wrongNativeRoleRejected() {
        val row = realRow()
        assertEquals(SearchVideo1ActionMode.INVALID, row.copy(remoteBinding = row.remoteBinding.copy(
            nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.AUDIO_ID, "117613"),
        )).searchVideo1ActionMode())
    }
    @Test fun malformedAndAbsentHashRejected() {
        val row = realRow()
        for (hash in listOf(null, "", "g".repeat(32), "a".repeat(31))) {
            assertEquals(SearchVideo1ActionMode.INVALID, row.copy(result = row.result.copy(searchMvHash = hash)).searchVideo1ActionMode())
        }
    }
    @Test fun unsupportedSearchProfileRejected() {
        val row = realRow()
        val wrong = row.routeBinding.profileId.copy(contractRevision = "unsupported-independent-revision")
        assertEquals(SearchVideo1ActionMode.INVALID, row.copy(routeBinding = row.routeBinding.copy(profileId = wrong)).searchVideo1ActionMode())
    }
    @Test fun staleQualifiedRowIdentityMustBeRejected() {
        val row = realRow().copy(qualifiedRowKey = "Kugou|STANDARD|Videos|VIDEO_ID|117614|SEARCH_VIDEOS|stale")
        assertNull("stale qualified row key must not become an Owner binding", row.liteVideo1OwnerBindingOrNull(
            LiteVideoRenditionRole.Mp4Sd, LiteVideoSearch2EpochContext.anonymous(0L), LiteVideoSearch2Occurrence(1L, 1L),
        ))
    }
    @Test fun wrongCapabilityMustBeRejected() {
        val row = realRow()
        assertEquals(SearchVideo1ActionMode.INVALID, row.copy(routeBinding = row.routeBinding.copy(
            capability = KugouCapability.SEARCH_SONGS,
        )).searchVideo1ActionMode())
    }
    @Test fun malformedNativeIdCannotBuildBinding() {
        val row = realRow()
        val bad = row.copy(
            result = row.result.copy(video = row.result.video.copy(remoteRef = row.result.video.remoteRef.copy(nativeId = "001"))),
            remoteBinding = row.remoteBinding.copy(nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.VIDEO_ID, "001")),
        )
        assertNull(bad.liteVideo1OwnerBindingOrNull(LiteVideoRenditionRole.Mp4Sd,
            LiteVideoSearch2EpochContext.anonymous(0L), LiteVideoSearch2Occurrence(1L, 1L)))
    }
    @Test fun recompositionDuplicateIsNoOp() {
        val f = Fake(); val r = admitted(f); val b = binding()
        r.open(b); val old = r.ownerSnapshot(); repeat(3) { r.open(b.copy()) }
        assertEquals(1, f.sent.size); assertEquals(old, r.ownerSnapshot())
    }
    @Test fun sameMvNewOccurrenceCreatesFreshRequest() {
        val f = Fake(); val r = admitted(f); val b = binding()
        r.open(b); r.open(b.copy(occurrence = LiteVideoSearch2Occurrence(2L, 2L)))
        assertEquals(2, f.sent.size)
        assertNotEquals(f.sent[0].request.exchangeId, f.sent[1].request.exchangeId)
        assertNotEquals(f.sent[0].request.generation, f.sent[1].request.generation)
    }
    @Test fun aToBToAAndDelayedOldReplyAreFenced() {
        val f = Fake(); val r = admitted(f); val a = binding()
        val b = a.copy(qualifiedRowKey = a.qualifiedRowKey.replace("117613", "117614"),
            occurrence = LiteVideoSearch2Occurrence(2L, 2L),
            selection = a.selection.copy(mvId = a.selection.mvId.copy(value = "117614")))
        val a2 = a.copy(occurrence = LiteVideoSearch2Occurrence(3L, 3L))
        r.open(a); r.open(b); r.open(a2); f.sent[0].reply(detail); r.open(a)
        assertEquals(3, f.sent.size)
        assertSame(f.sent[2].request, (r.ownerSnapshot() as LiteVideoMvOwnerState.Pending).request)
    }
    @Test fun repeatedRetryOccurrenceCannotRedispatch() {
        val f = Fake(); val r = admitted(f); r.open(binding())
        r.retry(1L); r.retry(1L); r.retry(2L); r.retry(1L)
        assertEquals(3, f.sent.size)
        assertEquals(3, f.sent.map { it.request.exchangeId }.distinct().size)
    }
    @Test fun eachOccurrenceDimensionRejectsStaleDelivery() {
        val f = Fake(); val r = admitted(f); val b = binding(5L); r.open(b)
        for (occ in listOf(LiteVideoSearch2Occurrence(4L, 6L), LiteVideoSearch2Occurrence(6L, 4L))) r.open(b.copy(occurrence = occ))
        assertEquals(1, f.sent.size)
    }
    @Test fun backendSwitchInvalidatesDelayedReply() {
        val f = Fake(); val r = admitted(f); r.open(binding()); r.onBackendChanged(KugouBackend.STANDARD)
        f.sent[0].reply(detail)
        assertEquals(LiteVideoSearch2IntegrationState.Idle, r.snapshot()); assertEquals(LiteVideoMvOwnerState.Idle, r.ownerSnapshot())
    }
    @Test fun allFourEpochFieldsRetirePendingOwner() {
        val contexts = listOf(
            LiteVideoSearch2EpochContext("other", 0, "anonymous", 0),
            LiteVideoSearch2EpochContext("anonymous-lite", 1, "anonymous", 0),
            LiteVideoSearch2EpochContext("anonymous-lite", 0, "other", 0),
            LiteVideoSearch2EpochContext("anonymous-lite", 0, "anonymous", 1),
        )
        for (ctx in contexts) {
            val f = Fake(); val r = admitted(f); r.open(binding()); r.onEpochChanged(ctx); f.sent[0].reply(detail)
            assertEquals(LiteVideoMvOwnerState.Idle, r.ownerSnapshot())
            assertEquals(LiteVideoSearch2IntegrationState.Idle, r.snapshot())
        }
    }
    @Test fun disposalAndRecreationFenceOldCallbacks() {
        val f = Fake(); val old = admitted(f); val b = binding(); old.open(b); old.dispose()
        val fresh = Fake(); val recreated = admitted(fresh); recreated.open(b)
        f.sent[0].reply(detail)
        assertEquals(1, fresh.sent.size); assertEquals(LiteVideoMvOwnerState.Idle, old.ownerSnapshot())
        assertNotEquals(f.sent[0].request.ownerIncarnation, fresh.sent[0].request.ownerIncarnation)
        assertThrows(IllegalStateException::class.java) { old.open(binding(2L)) }
    }
    @Test fun wrongAndStaleExchangeCannotAdvance() {
        val f = Fake(); val r = admitted(f); r.open(binding()); f.sent[0].reply(detail, "wrong-exchange")
        assertEquals(1, f.sent.size); r.retry(1L)
        f.sent[0].reply(detail); f.sent[1].reply(detail, f.sent[0].request.exchangeId)
        assertEquals(2, f.sent.size)
    }
    @Test fun synchronousDefaultRightsNeverRequestSource() {
        val f = Fake(); val r = admitted(f)
        f.hook = { s -> s.reply(if (s.request.phase == LiteVideoMvPhase.DETAIL) detail else privilege) }
        r.open(binding())
        assertEquals(listOf(LiteVideoMvPhase.DETAIL, LiteVideoMvPhase.PRIVILEGE), f.sent.map { it.request.phase })
        assertTrue(r.ownerSnapshot() is LiteVideoMvOwnerState.Denied)
    }
    @Test fun productionDefaultNeverDispatchesEvenAcrossLifecycleEvents() {
        val f = Fake(); val r = LiteVideoSearch2OwnerIntegration(f); val b = binding()
        r.open(b); r.retry(1L); r.onEpochChanged(LiteVideoSearch2EpochContext.anonymous(2L))
        r.open(b.copy(occurrence = LiteVideoSearch2Occurrence(2L, 2L))); r.onBackendChanged(KugouBackend.STANDARD); r.dispose()
        assertTrue(f.sent.isEmpty()); assertEquals(LiteVideoMvOwnerState.Idle, r.ownerSnapshot())
    }
    @Test fun reentrantTransportInvalidationMustRemainIdle() {
        val f = Fake(); val r = admitted(f); f.hook = { r.invalidate() }; r.open(binding())
        assertEquals(LiteVideoMvOwnerState.Idle, r.ownerSnapshot())
        assertEquals("open must not resurrect OwnerActive after invalidate", LiteVideoSearch2IntegrationState.Idle, r.snapshot())
    }
    @Test fun reentrantTransportDisposalMustRemainDisposed() {
        val f = Fake(); val r = admitted(f); f.hook = { r.dispose() }; r.open(binding())
        assertEquals(LiteVideoMvOwnerState.Idle, r.ownerSnapshot())
        assertEquals("open must not overwrite Disposed", LiteVideoSearch2IntegrationState.Disposed, r.snapshot())
    }
    @Test fun reentrantTransportReplacementMustKeepNewBinding() {
        val f = Fake(); val r = admitted(f); val b = binding(2L)
        f.hook = { if (f.sent.size == 1) r.open(b) }; r.open(binding())
        val outer = r.snapshot() as LiteVideoSearch2IntegrationState.OwnerActive
        val inner = r.ownerSnapshot() as LiteVideoMvOwnerState.Pending
        assertEquals(b, outer.binding); assertSame(inner.request, outer.request)
    }
    @Test fun synchronousPolicyInvalidationMustRemainIdle() {
        val f = Fake(); lateinit var r: LiteVideoSearch2OwnerIntegration
        r = admitted(f, LiteVideoMvRightsPolicy { r.invalidate(); LiteVideoMvRightsDecision.ALLOWED_BY_ACCEPTED_POLICY })
        f.hook = { s -> s.reply(if (s.request.phase == LiteVideoMvPhase.DETAIL) detail else privilege) }
        r.open(binding())
        assertEquals(2, f.sent.size); assertEquals(LiteVideoMvOwnerState.Idle, r.ownerSnapshot())
        assertEquals(LiteVideoSearch2IntegrationState.Idle, r.snapshot())
    }
    @Test fun reentrantAdmissionInvalidationMustPreventDispatch() {
        val f = Fake(); lateinit var r: LiteVideoSearch2OwnerIntegration
        r = LiteVideoSearch2OwnerIntegration(f, dispatchAdmission = LiteVideoSearch2DispatchAdmission { r.invalidate(); true })
        r.open(binding())
        assertTrue("admission invalidated binding before select, but DETAIL still dispatched", f.sent.isEmpty())
        assertEquals(LiteVideoSearch2IntegrationState.Idle, r.snapshot())
    }
    @Test fun staleEpochWithFreshOccurrenceMustBeRejected() {
        val f = Fake(); val r = admitted(f); val old = binding()
        r.open(old); r.onEpochChanged(LiteVideoSearch2EpochContext.anonymous(99L))
        r.open(old.copy(occurrence = LiteVideoSearch2Occurrence(2L, 2L)))
        assertEquals("new counters must not authorize retired epoch zero", 1, f.sent.size)
        assertEquals(LiteVideoMvOwnerState.Idle, r.ownerSnapshot())
    }
    @Test fun staleLiteBindingAfterBackendSwitchMustBeRejected() {
        val f = Fake(); val r = admitted(f); val old = binding()
        r.open(old); r.onBackendChanged(KugouBackend.STANDARD)
        r.open(old.copy(occurrence = LiteVideoSearch2Occurrence(2L, 2L)))
        assertEquals("new counters must not reactivate Lite under Standard", 1, f.sent.size)
    }
}
