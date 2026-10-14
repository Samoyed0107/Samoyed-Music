package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.search.remote.KugouLiteVideoSearchRemoteDataSource
import com.wenking.samoyedmusic.feature.video.LiteVideoSearch2DispatchAdmission
import com.wenking.samoyedmusic.feature.video.LiteVideoForegroundNavigationHandoffRegistry
import com.wenking.samoyedmusic.feature.video.LiteVideoSearch2IntegrationState
import com.wenking.samoyedmusic.feature.video.LiteVideoSearch2OwnerIntegration
import com.wenking.samoyedmusic.feature.video.VideoRelationRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchVideo1ProductionIntegrationTest {
    private class RecordingTransport : LiteVideoMvTransport {
        val sent = mutableListOf<LiteVideoMvRequest>()
        override fun dispatch(request: LiteVideoMvRequest, complete: (LiteVideoMvReply) -> Unit) {
            sent += request
        }
    }

    @Test
    fun realSearch2StateOwnerOwnsFailClosedCandidatePathWithoutInventingRendition() {
        val transport = RecordingTransport()
        val integration = LiteVideoSearch2OwnerIntegration(transport)
        val owner = productionOwner(integration)
        val preference = KugouBackendPreferenceState(KugouBackend.LITE, 7L)

        owner.updateLiteVideo1Authority(preference)
        owner.ensureSubmittedOperation(SearchSubmittedOperation("周杰伦", KugouBackend.LITE, 7L))

        val content = owner.state as SearchVideoRemoteState.Content
        val routed = requireNotNull(content.routedResults)
        assertEquals(KugouBackend.LITE, routed.routeBinding.actualBackend)
        val integrationState = integration.snapshot() as LiteVideoSearch2IntegrationState.AwaitingRenditionRole
        assertEquals(
            routed.videos.map { it.qualifiedRowKey },
            integrationState.candidates.map { it.qualifiedRowKey },
        )
        val candidate = integrationState.candidates.first()
        assertEquals("117613", candidate.mvId.value)
        assertEquals("3B1F32C55F9774501794213C09168A18", candidate.searchMkvHash.value)
        assertEquals("anonymous-lite", integrationState.epochContext.namespace)
        assertEquals("anonymous", integrationState.epochContext.credentialSubject)
        assertTrue(integrationState.epochContext.namespaceEpoch > 0L)
        assertEquals(integrationState.epochContext.namespaceEpoch, integrationState.epochContext.credentialEpoch)
        assertTrue(transport.sent.isEmpty())
        assertEquals(LiteVideoMvOwnerState.Idle, integration.ownerSnapshot())
    }

    @Test
    fun currentBackendAuthorityRetiresCandidatesAndRecompositionCannotReactivateThem() {
        val transport = RecordingTransport()
        val integration = LiteVideoSearch2OwnerIntegration(transport)
        val owner = productionOwner(integration)
        val lite = SearchSubmittedOperation("周杰伦", KugouBackend.LITE, 1L)

        owner.updateLiteVideo1Authority(KugouBackendPreferenceState(KugouBackend.LITE, 1L))
        owner.ensureSubmittedOperation(lite)
        assertTrue(integration.snapshot() is LiteVideoSearch2IntegrationState.AwaitingRenditionRole)

        // Even an anomalous same-revision backend change is current authority, not stale Lite.
        owner.updateLiteVideo1Authority(KugouBackendPreferenceState(KugouBackend.STANDARD, 1L))
        assertEquals(LiteVideoSearch2IntegrationState.Idle, integration.snapshot())

        owner.ensureSubmittedOperation(lite)
        assertEquals(LiteVideoSearch2IntegrationState.Idle, integration.snapshot())
        assertTrue(transport.sent.isEmpty())

        owner.updateLiteVideo1Authority(KugouBackendPreferenceState(KugouBackend.LITE, 3L))
        owner.ensureSubmittedOperation(SearchSubmittedOperation("周杰伦", KugouBackend.LITE, 3L))
        assertTrue(integration.snapshot() is LiteVideoSearch2IntegrationState.AwaitingRenditionRole)
        assertTrue(transport.sent.isEmpty())
    }

    @Test
    fun explicitFutureRoleBoundaryMintsOccurrencesInsideLifecycleOwnerOnlyAfterSelection() {
        val transport = RecordingTransport()
        val integration = LiteVideoSearch2OwnerIntegration(
            transport = transport,
            dispatchAdmission = LiteVideoSearch2DispatchAdmission { true },
        )
        val owner = productionOwner(integration)
        owner.updateLiteVideo1Authority(KugouBackendPreferenceState(KugouBackend.LITE, 1L))
        owner.ensureSubmittedOperation(SearchSubmittedOperation("周杰伦", KugouBackend.LITE, 1L))
        val awaiting = integration.snapshot() as LiteVideoSearch2IntegrationState.AwaitingRenditionRole
        assertTrue(transport.sent.isEmpty())

        val opened = integration.openCandidate(awaiting.candidates.first(), LiteVideoRenditionRole.Mp4Sd)
            as LiteVideoSearch2IntegrationState.OwnerActive
        assertEquals(1L, opened.binding.occurrence.selectionOccurrence)
        assertEquals(1L, opened.binding.occurrence.navigationOccurrence)
        assertEquals(LiteVideoRenditionRole.Mp4Sd, opened.binding.selection.role)
        assertEquals(1, transport.sent.size)
    }

    @Test
    fun registeredLiteAuthorityEpochFlowsFromSearchOwnerIntoRealDispatchBinding() {
        val authority = LiteVideoRealPlaybackAuthority(
            deviceContext = LiteVideoDeviceContext(
                backend = LiteVideoBackend.LITE,
                kind = LiteVideoContextKind.REGISTERED_LITE_529,
                endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
                mid = "12345678901234567890123456789012",
                dfid = "R6_REGISTERED_DFID_000000000001",
            ),
            namespace = "samoyed-lite-r6",
            namespaceEpoch = 12L,
            credentialSubject = "registered-lite",
            credentialEpoch = 34L,
        )
        val provider = LiteVideoRealPlaybackAuthorityProvider { authority }
        val transport = RecordingTransport()
        val integration = LiteVideoSearch2OwnerIntegration(
            transport = transport,
            dispatchAdmission = LiteVideoSearch2DispatchAdmission.currentReal(provider),
            realAuthorityProvider = provider,
        )
        val owner = productionOwner(integration, provider)
        val preference = KugouBackendPreferenceState(KugouBackend.LITE, 9L)

        owner.updateLiteVideo1Authority(preference)
        owner.ensureSubmittedOperation(SearchSubmittedOperation("周杰伦", KugouBackend.LITE, 9L))

        val awaiting = integration.snapshot() as LiteVideoSearch2IntegrationState.AwaitingRenditionRole
        assertEquals(authority.namespace, awaiting.epochContext.namespace)
        assertEquals(authority.namespaceEpoch, awaiting.epochContext.namespaceEpoch)
        assertEquals(authority.credentialSubject, awaiting.epochContext.credentialSubject)
        assertEquals(authority.credentialEpoch, awaiting.epochContext.credentialEpoch)

        val opened = integration.openCandidate(
            awaiting.candidates.first(),
            LiteVideoRenditionRole.Mp4Sd,
        ) as LiteVideoSearch2IntegrationState.OwnerActive
        assertTrue(authority.matches(opened.binding.selection))
        assertEquals(LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            opened.binding.selection.endpointProfile)
        assertEquals(1, transport.sent.size)
    }

    @Test
    fun productionRowSelectionPublishesOneShotLiteForegroundHandoffOnlyWithCurrentRealAuthority() {
        LiteVideoForegroundNavigationHandoffRegistry.clear()
        val authority = LiteVideoRealPlaybackAuthority(
            deviceContext = LiteVideoDeviceContext(
                backend = LiteVideoBackend.LITE,
                kind = LiteVideoContextKind.REGISTERED_LITE_529,
                endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
                mid = "12345678901234567890123456789012",
                dfid = "R6_REGISTERED_DFID_000000000001",
            ),
            namespace = "samoyed-lite-r6",
            namespaceEpoch = 12L,
            credentialSubject = "registered-lite",
            credentialEpoch = 34L,
        )
        val provider = LiteVideoRealPlaybackAuthorityProvider { authority }
        val transport = RecordingTransport()
        val integration = LiteVideoSearch2OwnerIntegration(
            transport = transport,
            dispatchAdmission = LiteVideoSearch2DispatchAdmission.currentReal(provider),
            realAuthorityProvider = provider,
        )
        val owner = productionOwner(integration, provider)
        owner.updateLiteVideo1Authority(KugouBackendPreferenceState(KugouBackend.LITE, 9L))
        owner.ensureSubmittedOperation(SearchSubmittedOperation("周杰伦", KugouBackend.LITE, 9L))
        val result = (owner.state as SearchVideoRemoteState.Content).results.videos.first()

        assertTrue(owner.prepareLiteVideo1ForegroundNavigation(result))
        assertEquals(1, transport.sent.size)
        assertEquals(LiteVideoMvPhase.DETAIL, transport.sent.single().phase)

        val handoff = LiteVideoForegroundNavigationHandoffRegistry.consume(result.video.remoteRef)
        assertNotNull(handoff)
        requireNotNull(handoff)
        assertEquals(result.video, handoff.video)
        assertEquals(result.searchMvHash, handoff.provisionalRendition.providerHash)
        assertNotNull(handoff.sourceRepository {})
        assertNull(LiteVideoForegroundNavigationHandoffRegistry.consume(result.video.remoteRef))
        // No new Search2 request: the saved result list must re-arm on a fresh click.
        assertTrue(owner.prepareLiteVideo1ForegroundNavigation(result))
        assertEquals(2, transport.sent.size)
        assertNotEquals(transport.sent[0].generation, transport.sent[1].generation)
        assertNotNull(LiteVideoForegroundNavigationHandoffRegistry.consume(result.video.remoteRef))
        val another = (owner.state as SearchVideoRemoteState.Content).results.videos
            .firstOrNull { it.video.id != result.video.id }
        if (another != null) {
            assertTrue(owner.prepareLiteVideo1ForegroundNavigation(another))
            assertEquals(3, transport.sent.size)
            assertNotNull(LiteVideoForegroundNavigationHandoffRegistry.consume(another.video.remoteRef))
        }
        LiteVideoForegroundNavigationHandoffRegistry.clear()
    }

    @Test
    fun missingRealAuthorityCannotPublishLiteForegroundHandoff() {
        LiteVideoForegroundNavigationHandoffRegistry.clear()
        val transport = RecordingTransport()
        val integration = LiteVideoSearch2OwnerIntegration(transport)
        val owner = productionOwner(integration)
        owner.updateLiteVideo1Authority(KugouBackendPreferenceState(KugouBackend.LITE, 7L))
        owner.ensureSubmittedOperation(SearchSubmittedOperation("周杰伦", KugouBackend.LITE, 7L))
        val result = (owner.state as SearchVideoRemoteState.Content).results.videos.first()

        assertTrue(!owner.prepareLiteVideo1ForegroundNavigation(result))
        assertTrue(transport.sent.isEmpty())
        assertNull(LiteVideoForegroundNavigationHandoffRegistry.consume(result.video.remoteRef))
    }

    @Test
    fun viewModelLifecycleDisposesOwnedIntegrationAndRecreationStartsWithFreshOwner() {
        val oldIntegration = LiteVideoSearch2OwnerIntegration(RecordingTransport())
        val oldOwner = productionOwner(oldIntegration)
        oldOwner.updateLiteVideo1Authority(KugouBackendPreferenceState(KugouBackend.LITE, 1L))
        oldOwner.ensureSubmittedOperation(SearchSubmittedOperation("周杰伦", KugouBackend.LITE, 1L))

        val onCleared = SearchVideoStateOwner::class.java.getDeclaredMethod("onCleared")
        onCleared.isAccessible = true
        onCleared.invoke(oldOwner)
        assertEquals(LiteVideoSearch2IntegrationState.Disposed, oldIntegration.snapshot())

        val recreatedIntegration = LiteVideoSearch2OwnerIntegration(RecordingTransport())
        val recreated = productionOwner(recreatedIntegration)
        recreated.updateLiteVideo1Authority(KugouBackendPreferenceState(KugouBackend.LITE, 1L))
        assertEquals(LiteVideoSearch2IntegrationState.Idle, recreatedIntegration.snapshot())
    }

    @Test
    fun savedLiteCannotOverrideLiveStandardOnEqualRevisionCategoryReentry() {
        val transport = RecordingTransport()
        val integration = LiteVideoSearch2OwnerIntegration(transport)
        val owner = productionOwner(integration)
        val savedLite = SearchSubmittedOperation("周杰伦", KugouBackend.LITE, 7L)
        owner.updateLiteVideo1Authority(KugouBackendPreferenceState(KugouBackend.LITE, 7L))
        owner.ensureSubmittedOperation(savedLite)
        assertTrue(integration.snapshot() is LiteVideoSearch2IntegrationState.AwaitingRenditionRole)
        owner.acceptSubmittedOperation(null)
        assertEquals(LiteVideoSearch2IntegrationState.Idle, integration.snapshot())
        owner.updateLiteVideo1Authority(KugouBackendPreferenceState(KugouBackend.STANDARD, 7L))
        owner.ensureSubmittedOperation(savedLite)
        assertEquals(LiteVideoSearch2IntegrationState.Idle, integration.snapshot())
        owner.ensureSubmittedOperation(savedLite)
        assertEquals(LiteVideoSearch2IntegrationState.Idle, integration.snapshot())
        assertTrue(transport.sent.isEmpty())
        owner.updateLiteVideo1Authority(KugouBackendPreferenceState(KugouBackend.LITE, 7L))
        owner.acceptSubmittedOperation(null)
        owner.ensureSubmittedOperation(savedLite)
        assertTrue(integration.snapshot() is LiteVideoSearch2IntegrationState.AwaitingRenditionRole)
        assertTrue(transport.sent.isEmpty())
    }

    @Test
    fun submittedOperationBootstrapsWithoutLivePreference() {
        val transport = RecordingTransport()
        val integration = LiteVideoSearch2OwnerIntegration(transport)
        val owner = productionOwner(integration)
        owner.ensureSubmittedOperation(SearchSubmittedOperation("周杰伦", KugouBackend.LITE, 7L))
        assertTrue(integration.snapshot() is LiteVideoSearch2IntegrationState.AwaitingRenditionRole)
        assertTrue(transport.sent.isEmpty())
    }

    @Test
    fun lateOldSearch2ReplyCannotRepublishLiteAfterLiveStandardCategoryReentry() {
        val firstReplyGate = CompletableDeferred<Unit>()
        var calls = 0
        val repo = KugouLiteVideoSearchRemoteDataSource(
            requestFactory = KugouLiteVideoSearchRequestFactory(
                KugouAnonymousContext(mid = "123456789012345678901234567890123456789"),
            ) { 1_760_000_000L },
            executeRequest = { request ->
                assertEquals("/v1/search/mv", request.url.encodedPath)
                calls++
                if (calls == 1) firstReplyGate.await()
                RemoteDataResult.Success(KugouHttpResponse(200, fixture("lite_video_search_first_page_sample.json")))
            },
        )
        val integration = LiteVideoSearch2OwnerIntegration(RecordingTransport())
        val owner = SearchVideoStateOwner(
            repository = repo,
            videoRelationRepository = VideoRelationRepository {
                error("Old Search2 response must not enrich Standard relations")
            },
            requestScope = CoroutineScope(Dispatchers.Unconfined),
            liteVideo1Integration = integration,
        )
        val savedLite = SearchSubmittedOperation("周杰伦", KugouBackend.LITE, 7L)
        owner.updateLiteVideo1Authority(KugouBackendPreferenceState(KugouBackend.LITE, 7L))
        owner.ensureSubmittedOperation(savedLite)
        assertEquals(1, calls)
        owner.acceptSubmittedOperation(null)
        owner.updateLiteVideo1Authority(KugouBackendPreferenceState(KugouBackend.STANDARD, 7L))
        owner.ensureSubmittedOperation(savedLite)
        assertEquals(2, calls)
        assertEquals(LiteVideoSearch2IntegrationState.Idle, integration.snapshot())
        firstReplyGate.complete(Unit)
        assertEquals(LiteVideoSearch2IntegrationState.Idle, integration.snapshot())
        owner.ensureSubmittedOperation(savedLite)
        assertEquals(2, calls)
    }

    private fun productionOwner(
        integration: LiteVideoSearch2OwnerIntegration,
        authorityProvider: LiteVideoRealPlaybackAuthorityProvider =
            LiteVideoRealPlaybackAuthorityProvider { null },
    ): SearchVideoStateOwner {
        val repo = KugouLiteVideoSearchRemoteDataSource(
            requestFactory = KugouLiteVideoSearchRequestFactory(
                KugouAnonymousContext(mid = "123456789012345678901234567890123456789"),
            ) { 1_760_000_000L },
            executeRequest = { request ->
                assertEquals("/v1/search/mv", request.url.encodedPath)
                RemoteDataResult.Success(
                    KugouHttpResponse(200, fixture("lite_video_search_first_page_sample.json")),
                )
            },
        )
        return SearchVideoStateOwner(
            repository = repo,
            videoRelationRepository = VideoRelationRepository {
                error("Lite Search2 production integration must not request Standard relation enrichment")
            },
            requestScope = CoroutineScope(Dispatchers.Unconfined),
            liteVideo1Integration = integration,
            liteVideoRealAuthorityProvider = authorityProvider,
        )
    }

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource(name)).readText()
}
