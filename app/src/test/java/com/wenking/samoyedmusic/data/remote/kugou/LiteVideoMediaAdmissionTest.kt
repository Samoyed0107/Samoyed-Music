package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.video.LiteVideoForegroundSharedSourceAdapter
import com.wenking.samoyedmusic.feature.video.VideoRemoteTransportPolicy
import com.wenking.samoyedmusic.feature.video.VideoTransportPolicy
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteVideoMediaAdmissionTest {
    private val detailBody = fixture("detail_real_sanitized.json")
    private val privilegeBody = fixture("privilege_real_sanitized.json")
    private val sourceBody = fixture("source_real_sanitized.json")
    private val mvId = LiteSearchMvId.fromNumber(
        117613, LiteVideoBackend.LITE, LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF,
    )
    private val syntheticMvId = LiteSearchMvId.fromNumber(
        117613, LiteVideoBackend.LITE, LiteVideoLeafPolicy.SEARCH_ID_PROOF,
    )
    private val searchHash =
        LiteSearchMvHash(LiteVideoBackend.LITE, "3B1F32C55F9774501794213C09168A18")

    private class FakeTransport : LiteVideoMvTransport {
        val sends = mutableListOf<Pair<LiteVideoMvRequest, (LiteVideoMvReply) -> Unit>>()
        override fun dispatch(request: LiteVideoMvRequest, complete: (LiteVideoMvReply) -> Unit) {
            sends += request to complete
        }
        fun respond(index: Int, body: String) {
            val (request, callback) = sends[index]
            callback(LiteVideoMvReply(request.exchangeId, body))
        }
    }

    private data class FixtureCandidate(
        val owner: LiteVideoMvSessionOwner,
        val candidate: LiteVideoMvOwnerState.Candidate,
    )

    private fun selection(synthetic: Boolean = false) = LiteVideoMvSelection(
        mvId = if (synthetic) syntheticMvId else mvId,
        searchMkvHash = searchHash,
        role = LiteVideoRenditionRole.Mp4Sd,
        endpointProfile = if (synthetic) {
            LiteVideoEndpointProfile.SYNTHETIC_OFFLINE_TEST
        } else {
            LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND
        },
        namespace = "anonymous-lite",
        namespaceEpoch = 0,
        credentialSubject = "anonymous",
        credentialEpoch = 0,
    )

    private fun candidate(
        policy: LiteVideoMvRightsPolicy? = null,
        synthetic: Boolean = false,
    ): FixtureCandidate {
        val t = FakeTransport()
        val owner = if (policy == null) LiteVideoMvSessionOwner(t) else LiteVideoMvSessionOwner(t, policy)
        owner.select(selection(synthetic))
        t.respond(0, detailBody)
        t.respond(1, privilegeBody)
        t.respond(2, sourceBody)
        return FixtureCandidate(owner, owner.snapshot() as LiteVideoMvOwnerState.Candidate)
    }

    private fun detail() = (LiteVideoRealDetailResponseParser().parse(detailBody, mvId, searchHash)
        as RemoteDataResult.Success).value

    @Test
    fun retainedRealRowProducesCurrentForegroundLeaseOnExactEvidencedHttpCdns() {
        val fixture = candidate()
        val candidate = fixture.candidate
        val context = context(candidate)

        val result = LiteVideoMediaAdmission.inspect(
            context, candidate.evidence, detail(), candidate.privilegeEvidence,
        )

        assertTrue(result.playable)
        assertNull(result.rejection)
        assertEquals(2, result.candidateCount)
        assertNotNull(result.lease)
        val lease = requireNotNull(result.lease)
        assertTrue(lease.isCurrent(context))
        assertEquals(LiteVideoOriginalForegroundOutcome.ALLOWED, lease.originalRights.outcome)
        assertEquals(true, lease.originalRights.isFree)
        assertEquals(
            listOf("fsmvpc.tx.kugou.com", "fsmvpc.kugou.com"),
            lease.currentUrls(context).map { it.host },
        )
        assertTrue(lease.forwardedRequestHeaders.isEmpty())
        assertEquals(0, lease.acceptedRedirectCount)
        assertEquals(1, candidate.privilegeEvidence.prohibitPlayStopscreen)
    }

    @Test
    fun syntheticPermitCanReachSourceInspectionButCannotBecomeProviderPlaybackAuthority() {
        val fixture = candidate(
            policy = LiteVideoMvRightsPolicy {
                LiteVideoMvRightsDecision.ALLOWED_BY_ACCEPTED_POLICY
            },
            synthetic = true,
        )
        val candidate = fixture.candidate
        assertEquals(LiteVideoMvRightsDecision.ALLOWED_BY_ACCEPTED_POLICY, candidate.rightsDecision)

        val result = LiteVideoMediaAdmission.inspect(
            context(candidate), candidate.evidence, detail(), candidate.privilegeEvidence,
        )

        assertFalse(result.playable)
        assertEquals(LiteVideoMediaRejection.WRONG_PROFILE, result.rejection)
    }

    @Test
    fun ownerExchangeBackendAndEpochReplacementInvalidateAdmissionAndOldLease() {
        val fixture = candidate()
        val candidate = fixture.candidate
        val originalContext = context(candidate)
        val admitted = LiteVideoMediaAdmission.inspect(
            originalContext, candidate.evidence, detail(), candidate.privilegeEvidence,
        )
        val lease = requireNotNull(admitted.lease)

        fixture.owner.invalidate()
        val staleContext = originalContext.copy(currentOwnerState = fixture.owner.snapshot())
        assertEquals(
            LiteVideoMediaRejection.STALE_OPERATION,
            LiteVideoMediaAdmission.inspect(
                staleContext, candidate.evidence, detail(), candidate.privilegeEvidence,
            ).rejection,
        )
        assertFalse(lease.isCurrent(staleContext))
        assertTrue(lease.currentUrls(staleContext).isEmpty())

        assertEquals(
            LiteVideoMediaRejection.STALE_OPERATION,
            LiteVideoMediaAdmission.inspect(
                originalContext.copy(credentialEpoch = 1),
                candidate.evidence, detail(), candidate.privilegeEvidence,
            ).rejection,
        )
        assertEquals(
            LiteVideoMediaRejection.STALE_OPERATION,
            LiteVideoMediaAdmission.inspect(
                originalContext.copy(namespaceEpoch = 1),
                candidate.evidence, detail(), candidate.privilegeEvidence,
            ).rejection,
        )
        assertEquals(
            LiteVideoMediaRejection.STALE_OPERATION,
            LiteVideoMediaAdmission.inspect(
                originalContext.copy(currentBackend = LiteVideoBackend.STANDARD),
                candidate.evidence, detail(), candidate.privilegeEvidence,
            ).rejection,
        )
    }

    @Test
    fun wrongMvIdHashRoleAndMetadataRemainFailClosed() {
        val fixture = candidate()
        val candidate = fixture.candidate
        val detail = detail()

        fun inspect(mutated: LiteVideoProviderSourceCandidate): LiteVideoMediaRejection? =
            LiteVideoMediaAdmission.inspect(
                context(candidate).copy(currentOwnerState = candidate.copy(evidence = mutated)),
                mutated, detail, candidate.privilegeEvidence,
            ).rejection

        val wrongMvId = candidate.evidence.copy(
            renditionHash = candidate.evidence.renditionHash.copy(qualifiedMvId = "117614"),
        )
        assertEquals(LiteVideoMediaRejection.HASH_OR_ROLE_MISMATCH, inspect(wrongMvId))

        val wrongHash = candidate.evidence.copy(
            renditionHash = candidate.evidence.renditionHash.copy(
                value = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
            ),
        )
        assertEquals(LiteVideoMediaRejection.HASH_OR_ROLE_MISMATCH, inspect(wrongHash))

        val wrongRole = candidate.evidence.copy(
            renditionHash = candidate.evidence.renditionHash.copy(role = LiteVideoRenditionRole.Mp4Hd),
        )
        assertEquals(LiteVideoMediaRejection.HASH_OR_ROLE_MISMATCH, inspect(wrongRole))

        val wrongSize = candidate.evidence.copy(fileSizeBytes = requireNotNull(candidate.evidence.fileSizeBytes) + 1)
        assertEquals(LiteVideoMediaRejection.MEDIA_METADATA_MISMATCH, inspect(wrongSize))
    }

    @Test
    fun trustedHttpsIsAcceptedAndForeignAuthoritiesRemainRejected() {
        val fixture = candidate()
        val candidate = fixture.candidate
        val detail = detail()

        fun inspect(mutated: LiteVideoProviderSourceCandidate): LiteVideoMediaRejection? =
            LiteVideoMediaAdmission.inspect(
                context(candidate).copy(currentOwnerState = candidate.copy(evidence = mutated)),
                mutated, detail, candidate.privilegeEvidence,
            ).rejection

        val unrelatedHttp = candidate.evidence.copy(
            primary = LiteVideoProviderSourceUri(URI("http://example.com/a.mp4")),
            backups = emptyList(),
        )
        assertEquals(LiteVideoMediaRejection.UNSAFE_URL, inspect(unrelatedHttp))

        val unknownHttps = candidate.evidence.copy(
            primary = LiteVideoProviderSourceUri(URI("https://cdn.example-provider.test/a.mp4")),
            backups = emptyList(),
        )
        assertEquals(LiteVideoMediaRejection.UNSAFE_URL, inspect(unknownHttps))

        assertEquals(
            LiteVideoSourceTransportDecision.ACCEPTED_EVIDENCED_HTTP,
            LiteVideoSourceTransportPolicy.classify(URI("http://fsmvpc.tx.kugou.com/a.mp4")),
        )
        assertEquals(
            LiteVideoSourceTransportDecision.ACCEPTED_EVIDENCED_HTTP,
            LiteVideoSourceTransportPolicy.classify(URI("http://fsmvpc.kugou.com/a.mp4")),
        )
        assertEquals(
            LiteVideoSourceTransportDecision.ACCEPTED_EVIDENCED_HTTP,
            LiteVideoSourceTransportPolicy.classify(URI("http://fsmvandroid.tx.kugou.com/a.mp4")),
        )
        assertEquals(
            LiteVideoSourceTransportDecision.ACCEPTED_EVIDENCED_HTTP,
            LiteVideoSourceTransportPolicy.classify(URI("http://fsmvandroid.kugou.com/a.mp4")),
        )
        for (hop in 1..3) {
            assertEquals(
                LiteVideoSourceTransportDecision.ACCEPTED_EVIDENCED_HTTP,
                LiteVideoSourceTransportPolicy.classify(
                    URI("http://fsmvpc.tx.kugou.com/a.mp4"),
                    redirectCount = hop,
                ),
            )
        }
        assertEquals(
            LiteVideoSourceTransportDecision.REDIRECT_REJECTED,
            LiteVideoSourceTransportPolicy.classify(
                URI("http://fsmvpc.tx.kugou.com/a.mp4"),
                redirectCount = 4,
            ),
        )
    }

    @Test
    fun currentLeaseAdapterUsesLiveEpochAndPermanentlyCancelsPreparedPlaybackOnInvalidation() {
        val fixture = candidate()
        val candidate = fixture.candidate
        var liveContext = context(candidate)
        val lease = requireNotNull(
            LiteVideoMediaAdmission.inspect(
                liveContext,
                candidate.evidence,
                detail(),
                candidate.privilegeEvidence,
            ).lease,
        )
        val cancellations = AtomicInteger()
        val videoRef = RemoteCatalogRef(
            RemoteCatalogProvider.Kugou,
            RemoteCatalogEntityKind.Video,
            "117613",
        )
        val rendition = VideoRendition(
            videoRef = videoRef,
            providerFamily = RemoteCatalogProvider.Kugou,
            codecFamily = "AVC_H264",
            providerTier = "sd",
            width = 640,
            height = 360,
            bitrate = null,
            filesize = candidate.evidence.fileSizeBytes,
            providerHash = candidate.evidence.renditionHash.value,
            containerFamily = "mp4",
        )
        val adapter = LiteVideoForegroundSharedSourceAdapter(
            lease = lease,
            currentContext = { liveContext },
            cancelPreparedPlayback = { cancellations.incrementAndGet() },
        )

        val source = requireNotNull(
            adapter.currentResolvedSource(
                videoRef = videoRef,
                rendition = rendition,
                expectedFileSize = candidate.evidence.fileSizeBytes,
                containerFamily = "mp4",
            ),
        )
        assertEquals(
            VideoRemoteTransportPolicy.LiteZeroRedirectNoCredentials,
            source.remoteTransportPolicy,
        )
        assertEquals(
            listOf("fsmvpc.tx.kugou.com", "fsmvpc.kugou.com"),
            VideoTransportPolicy.approvedUrls(source).map { URI(it).host },
        )
        assertEquals(0, cancellations.get())

        liveContext = liveContext.copy(credentialEpoch = liveContext.credentialEpoch + 1)
        assertFalse(adapter.revalidateCurrentAuthority())
        assertEquals(1, cancellations.get())

        // Replaying the formerly valid immutable snapshot cannot revive an invalidated adapter.
        liveContext = context(candidate)
        assertNull(
            adapter.currentResolvedSource(
                videoRef = videoRef,
                rendition = rendition,
                expectedFileSize = candidate.evidence.fileSizeBytes,
                containerFamily = "mp4",
            ),
        )
        assertEquals(1, cancellations.get())
    }

    @Test
    fun wrongProfileRemainsRejected() {
        val fixture = candidate()
        val candidate = fixture.candidate
        assertEquals(
            LiteVideoMediaRejection.WRONG_PROFILE,
            LiteVideoMediaAdmission.inspect(
                context(candidate).copy(
                    endpointProfile = LiteVideoEndpointProfile.SYNTHETIC_OFFLINE_TEST,
                ),
                candidate.evidence, detail(), candidate.privilegeEvidence,
            ).rejection,
        )
    }


    @Test
    fun trustedTlsSignedPathSurvivesAdmissionAndFinalTransportWithUnsafeBackupFiltered() {
        val candidate = candidate().candidate
        val signed = "https://fsmvpc.tx.kugou.com/media%2Fstream?signature=a%2Bb&expires=123"
        val evidence = candidate.evidence.copy(
            primary = LiteVideoProviderSourceUri(URI(signed)),
            backups = listOf(LiteVideoProviderSourceUri(URI("https://127.0.0.1/private"))),
        )
        val updated = candidate.copy(evidence = evidence)
        val live = context(updated)
        val result = LiteVideoMediaAdmission.inspect(live, evidence, detail(), updated.privilegeEvidence)
        assertTrue(result.playable)
        assertEquals(listOf(signed), result.lease!!.currentUrls(live).map { it.uri.toASCIIString() })
        val source = com.wenking.samoyedmusic.feature.video.ResolvedVideoSource(
            videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "117613"),
            rendition = VideoRendition(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "117613"), RemoteCatalogProvider.Kugou),
            primaryUrl = signed, backupUrls = listOf("https://127.0.0.1/private"),
            expectedFileSize = evidence.fileSizeBytes, containerFamily = "mp4",
            remoteTransportPolicy = VideoRemoteTransportPolicy.LiteZeroRedirectNoCredentials,
        )
        assertEquals(listOf(signed), VideoTransportPolicy.approvedUrls(source))
        for (unsafe in listOf("https://foreign.invalid/a", "https://localhost/a", "https://192.168.0.1/a", "file:///tmp/a", "https://user@fsmvpc.kugou.com/a", "https://fsmvpc.kugou.com:444/a")) {
            assertEquals(LiteVideoSourceTransportDecision.REJECTED, LiteVideoSourceTransportPolicy.classify(URI(unsafe)))
        }
    }

    private fun context(candidate: LiteVideoMvOwnerState.Candidate) =
        LiteVideoMediaAdmissionContext(
            request = candidate.request,
            currentOwnerState = candidate,
            currentBackend = LiteVideoBackend.LITE,
            endpointProfile = candidate.request.selection.endpointProfile,
            namespace = candidate.request.selection.namespace,
            namespaceEpoch = candidate.request.selection.namespaceEpoch,
            credentialSubject = candidate.request.selection.credentialSubject,
            credentialEpoch = candidate.request.selection.credentialEpoch,
        )

    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader?.getResource("kugou/lite-mv/$name")).readText()
}
