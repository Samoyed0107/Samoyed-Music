package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.BuildConfig
import java.util.UUID

/**
 * VIDEO-1 pre-playback request/session coordinator. Owns no HTTP client, media URL admission,
 * Player, or durable entitlement. The injected transport is responsible for genuine exchange
 * provenance; echoed request IDs are correlation checks, not Provider authentication.
 *
 * Synthetic requests remain test-only; accepted-real dispatch requires an independently current
 * Lite authority and transport. This owner never promotes one authority class into another.
 */
internal data class LiteVideoMvSelection(
    val mvId: LiteSearchMvId,
    val searchMkvHash: LiteSearchMvHash,
    val role: LiteVideoRenditionRole,
    val endpointProfile: LiteVideoEndpointProfile,
    val namespace: String,
    val namespaceEpoch: Long,
    val credentialSubject: String,
    val credentialEpoch: Long,
) {
    constructor(
        mvId: LiteSearchMvId,
        searchMkvHash: LiteSearchMvHash,
        role: LiteVideoRenditionRole,
        endpointProfile: String,
        namespace: String,
        namespaceEpoch: Long,
        credentialSubject: String,
        credentialEpoch: Long,
    ) : this(
        mvId,
        searchMkvHash,
        role,
        LiteVideoEndpointProfile.fromEvidenceId(endpointProfile),
        namespace,
        namespaceEpoch,
        credentialSubject,
        credentialEpoch,
    )

    init {
        require(mvId.backend == LiteVideoBackend.LITE && searchMkvHash.backend == LiteVideoBackend.LITE)
        require(searchMkvHash.value.matches(Regex("[a-fA-F0-9]{32}")))
        require(
            (endpointProfile == LiteVideoEndpointProfile.SYNTHETIC_OFFLINE_TEST &&
                mvId.provenance == LiteVideoLeafPolicy.SEARCH_ID_PROOF) ||
                (endpointProfile == LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND &&
                    mvId.provenance == LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF),
        ) {
            "Lite MV selection identity/profile authority mismatch"
        }
        require(namespace.isNotBlank() && credentialSubject.isNotBlank())
        require(namespaceEpoch >= 0 && credentialEpoch >= 0)
    }
}

internal enum class LiteVideoMvPhase { DETAIL, PRIVILEGE, SOURCE }

/** Every selection/retry gets a new generation even when the MV, hash and role are identical. */
internal class LiteVideoMvRequest internal constructor(
    val selection: LiteVideoMvSelection,
    val phase: LiteVideoMvPhase,
    val ownerIncarnation: String,
    val generation: Long,
    val attempt: Long,
    val exchangeId: String,
    val renditionHash: String?,
)

internal data class LiteVideoMvReply(
    val exchangeId: String,
    val body: String,
    val failure: RemoteDataError? = null,
    val sourceResponseProfile: LiteVideoSourceResponseProfile =
        LiteVideoSourceResponseProfile.R6_REGISTERED_SOURCE,
)

internal enum class LiteVideoSourceResponseProfile {
    R6_REGISTERED_SOURCE,
    ORIGINAL_LITE_529_ANONYMOUS_FOREGROUND,
}

internal fun interface LiteVideoMvTransport {
    fun dispatch(request: LiteVideoMvRequest, complete: (LiteVideoMvReply) -> Unit)
}

/** Injectable seam retained for deterministic tests and independently accepted policies. */
internal fun interface LiteVideoMvRightsPolicy {
    fun evaluate(evidence: LiteVideoProviderPrivilegeEvidence): LiteVideoMvRightsDecision
}

internal enum class LiteVideoMvRightsDecision {
    UNVERIFIED,
    DENIED,
    /** Synthetic/test seam. It may advance Source inspection but is never Provider playback authority. */
    ALLOWED_BY_ACCEPTED_POLICY,
    /** Positive foreground decision produced only by the reconstructed original Lite 5.2.9 consumer. */
    ALLOWED_BY_ORIGINAL_CLIENT_CONSUMER,
}

/** Privilege decision summary contains no Provider response, credential, or media URL. */
internal data class LiteVideoPrivilegeDiagnostic(
    val occurrence: String,
    val authorityKind: String,
    val parser: String,
    val providerErrorCode: Int?,
    val parseStage: LiteVideoPrivilegeParseStage? = null,
    val providerStatus: Int? = null,
    val consistency: String,
    val rights: String,
    val failure: String,
    val sourceAdmitted: Boolean,
) {
    /** Source compatibility for consumers of the previous diagnostic property. */
    val providerCode: Int? get() = providerErrorCode

    /** The historical Debug log contract still requires providerCode; retain both keys explicitly. */
    override fun toString(): String =
        "LiteVideoPrivilegeDiagnostic(occurrence=$occurrence, authorityKind=$authorityKind, " +
            "parser=$parser, providerErrorCode=$providerErrorCode, providerCode=$providerCode, " +
            "parseStage=$parseStage, providerStatus=$providerStatus, consistency=$consistency, " +
            "rights=$rights, failure=$failure, sourceAdmitted=$sourceAdmitted)"
}

internal fun interface LiteVideoPrivilegeDiagnosticSink {
    fun emit(event: LiteVideoPrivilegeDiagnostic)

    companion object {
        val Debug = LiteVideoPrivilegeDiagnosticSink { event ->
            if (BuildConfig.DEBUG) runCatching {
                android.util.Log.d("LiteMvPrivilege", event.toString())
            }
        }
    }
}

internal sealed interface LiteVideoMvOwnerState {
    data object Idle : LiteVideoMvOwnerState
    data class Pending(val request: LiteVideoMvRequest) : LiteVideoMvOwnerState
    data class Denied(val selection: LiteVideoMvSelection, val decision: LiteVideoMvRightsDecision) :
        LiteVideoMvOwnerState
    data class Failed(val selection: LiteVideoMvSelection, val reason: RemoteDataError) :
        LiteVideoMvOwnerState
    data class Candidate(
        val request: LiteVideoMvRequest,
        val evidence: LiteVideoProviderSourceCandidate,
        val rightsDecision: LiteVideoMvRightsDecision,
        val privilegeEvidence: LiteVideoProviderPrivilegeEvidence,
    ) : LiteVideoMvOwnerState
}

internal class LiteVideoMvSessionOwner(
    private val transport: LiteVideoMvTransport,
    private val rightsPolicy: LiteVideoMvRightsPolicy = LiteVideoOriginalForegroundRightsPolicy,
    private val diagnostics: LiteVideoPrivilegeDiagnosticSink = LiteVideoPrivilegeDiagnosticSink.Debug,
) {
    private val lock = Any()
    private val incarnation = UUID.randomUUID().toString()
    private var generation = 0L
    private var attempt = 0L
    private var disposed = false
    private var currentSelection: LiteVideoMvSelection? = null
    private var detailBody: String? = null
    private var acceptedPrivilege: LiteVideoProviderPrivilegeEvidence? = null
    private var acceptedRightsDecision: LiteVideoMvRightsDecision? = null
    private var current: LiteVideoMvOwnerState = LiteVideoMvOwnerState.Idle

    fun snapshot(): LiteVideoMvOwnerState = synchronized(lock) { current }

    /** Source-backed Detail evidence is exposed only while the exact Source occurrence is current.
     * No response body or media URL is made durable by this read-only projection.
     */
    fun detailForCurrentCandidate(): LiteVideoProviderDetailEvidence? = synchronized(lock) {
        val candidate = current as? LiteVideoMvOwnerState.Candidate ?: return@synchronized null
        val body = detailBody ?: return@synchronized null
        val selection = candidate.request.selection
        val parsed = LiteVideoRealDetailResponseParser().parse(
            body, selection.mvId, selection.searchMkvHash,
        )
        (parsed as? RemoteDataResult.Success)?.value
    }

    /** Never restore a previously saved candidate or outstanding lease as authority. */
    fun select(selection: LiteVideoMvSelection): LiteVideoMvRequest =
        synchronized(lock) { begin(selection) }.also(::send)

    fun retry(): LiteVideoMvRequest? =
        synchronized(lock) {
            if (disposed) null else currentSelection?.let(::begin)
        }.also { next -> next?.let(::send) }

    /** Called only while holding [lock]; retry must not race a new selection. */
    private fun begin(selection: LiteVideoMvSelection): LiteVideoMvRequest {
        check(!disposed) { "Session owner was disposed" }
        check(generation < Long.MAX_VALUE && attempt < Long.MAX_VALUE)
        generation++
        attempt++
        currentSelection = selection
        detailBody = null
        acceptedPrivilege = null
        acceptedRightsDecision = null
        return request(selection, LiteVideoMvPhase.DETAIL).also { next ->
            current = LiteVideoMvOwnerState.Pending(next)
        }
    }

    /** Includes explicit cancellation, backend switches, role changes and account/epoch invalidation. */
    fun invalidate() = synchronized(lock) {
        check(generation < Long.MAX_VALUE)
        generation++
        currentSelection = null
        detailBody = null
        acceptedPrivilege = null
        acceptedRightsDecision = null
        current = LiteVideoMvOwnerState.Idle
    }

    fun dispose() = synchronized(lock) {
        invalidate()
        disposed = true
    }

    private fun request(
        selection: LiteVideoMvSelection,
        phase: LiteVideoMvPhase,
        hash: String? = null,
    ) = LiteVideoMvRequest(
        selection = selection,
        phase = phase,
        ownerIncarnation = incarnation,
        generation = generation,
        attempt = attempt,
        exchangeId = UUID.randomUUID().toString(),
        renditionHash = hash,
    )

    private fun live(request: LiteVideoMvRequest): Boolean {
        val pending = current as? LiteVideoMvOwnerState.Pending ?: return false
        return !disposed &&
            request.ownerIncarnation == incarnation &&
            request.generation == generation &&
            request.attempt == attempt &&
            request.selection == currentSelection &&
            pending.request == request
    }

    private fun send(request: LiteVideoMvRequest) {
        // A synchronous fake callback may trigger the next stage recursively.
        // A stale dispatch is not issued after a concurrent selection/cancellation.
        if (!synchronized(lock) { live(request) }) return
        try {
            transport.dispatch(request) { reply -> receive(request, reply) }
        } catch (_: Exception) {
            synchronized(lock) {
                if (live(request)) fail(request.selection, RemoteDataError.Network)
            }
        }
    }

    private fun receive(request: LiteVideoMvRequest, reply: LiteVideoMvReply) {
        if (reply.exchangeId != request.exchangeId) return
        if (!synchronized(lock) { live(request) }) return
        if (reply.failure != null) {
            synchronized(lock) {
                if (live(request)) fail(request.selection, reply.failure)
            }
            return
        }

        when (request.phase) {
            LiteVideoMvPhase.DETAIL -> {
                val result = LiteVideoRealDetailResponseParser().parse(
                    reply.body, request.selection.mvId, request.selection.searchMkvHash,
                )
                val next = synchronized(lock) {
                    if (!live(request)) return@synchronized null
                    when (result) {
                        is RemoteDataResult.Failure -> {
                            fail(request.selection, result.error)
                            null
                        }
                        is RemoteDataResult.Success -> {
                            val rendition = result.value.rendition(request.selection.role)
                            if (rendition == null) {
                                fail(request.selection, RemoteDataError.InvalidResponse)
                                null
                            } else {
                                detailBody = reply.body
                                request(request.selection, LiteVideoMvPhase.PRIVILEGE, rendition.hash.value)
                                    .also { current = LiteVideoMvOwnerState.Pending(it) }
                            }
                        }
                    }
                }
                next?.let(::send)
            }
            LiteVideoMvPhase.PRIVILEGE -> {
                val acceptedDetail = synchronized(lock) { if (live(request)) detailBody else null }
                    ?: return
                var rejection = LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA
                var parseFailure: LiteVideoPrivilegeParseDiagnostic? = null
                val result = LiteVideoRealPrivilegeResponseParser().parse(
                    reply.body, acceptedDetail, request.selection.mvId,
                    request.selection.searchMkvHash, request.selection.role,
                    onRejection = { rejection = it },
                    onParseFailure = { parseFailure = it },
                )
                fun record(parser: String, consistency: String, rights: String,
                           failure: String, admitted: Boolean) {
                    val event = LiteVideoPrivilegeDiagnostic(
                        occurrence = "${request.ownerIncarnation.take(8)}:${request.generation}:${request.attempt}",
                        authorityKind = if (request.selection.endpointProfile ==
                            LiteVideoEndpointProfile.SYNTHETIC_OFFLINE_TEST) "SYNTHETIC_TEST" else
                            LiteVideoProductionAuthorityRegistry.current()
                                ?.takeIf { it.matches(request.selection) }
                                ?.deviceContext?.kind?.name ?: "UNVERIFIED",
                        parser = parser,
                        providerErrorCode = parseFailure?.providerErrorCode,
                        parseStage = if (parser == "FAILURE") parseFailure?.stage else null,
                        providerStatus = parseFailure?.providerStatus,
                        consistency = consistency,
                        rights = rights,
                        failure = failure,
                        sourceAdmitted = admitted,
                    )
                    runCatching { diagnostics.emit(event) }
                }
                val next = synchronized(lock) {
                    if (!live(request)) return@synchronized null
                    when (result) {
                        is RemoteDataResult.Failure -> {
                            if (request.phase == LiteVideoMvPhase.PRIVILEGE) {
                                val mismatch = rejection != LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA
                                val failure = when (rejection) {
                                    LiteVideoPrivilegeRejection.PARSE_OR_SCHEMA -> "PRIVILEGE_PARSE"
                                    LiteVideoPrivilegeRejection.RESOURCE_HASH_MISMATCH -> "PRIVILEGE_HASH_MISMATCH"
                                    LiteVideoPrivilegeRejection.MV_ID_MISMATCH -> "PRIVILEGE_MVID_MISMATCH"
                                    LiteVideoPrivilegeRejection.RENDITION_CONSISTENCY -> "PRIVILEGE_RENDITION_MISMATCH"
                                }
                                record("FAILURE", if (mismatch) "MISMATCH" else "NOT_EVALUATED", "UNVERIFIED", failure, false)
                            }
                            fail(request.selection, result.error)
                            null
                        }
                        is RemoteDataResult.Success -> {
                            if (!result.value.renditionHash.sameResource(request.renditionHash.orEmpty()) ||
                                result.value.mvId != request.selection.mvId.value ||
                                result.value.renditionHash.role != request.selection.role
                            ) {
                                record("SUCCESS", "MISMATCH", "UNVERIFIED", "PRIVILEGE_CONSISTENCY", false)
                                fail(request.selection, RemoteDataError.InvalidResponse)
                                null
                            } else {
                                val decision = try {
                                    rightsPolicy.evaluate(result.value)
                                } catch (_: Exception) {
                                    LiteVideoMvRightsDecision.UNVERIFIED
                                }
                                // A policy collaborator can synchronously reenter or cancel this owner.
                                if (!live(request)) return@synchronized null
                                val mayInspectSource =
                                    decision == LiteVideoMvRightsDecision.ALLOWED_BY_ACCEPTED_POLICY ||
                                        decision == LiteVideoMvRightsDecision.ALLOWED_BY_ORIGINAL_CLIENT_CONSUMER
                                if (!mayInspectSource) {
                                    record("SUCCESS", "MATCH", if (decision == LiteVideoMvRightsDecision.DENIED) "DENIED" else "UNVERIFIED", "RIGHTS_NOT_ALLOWED", false)
                                    current = LiteVideoMvOwnerState.Denied(request.selection, decision)
                                    null
                                } else {
                                    record("SUCCESS", "MATCH", "ALLOWED", "NONE", true)
                                    acceptedPrivilege = result.value
                                    acceptedRightsDecision = decision
                                    request(request.selection, LiteVideoMvPhase.SOURCE, request.renditionHash)
                                        .also { current = LiteVideoMvOwnerState.Pending(it) }
                                }
                            }
                        }
                    }
                }
                next?.let(::send)
            }
            LiteVideoMvPhase.SOURCE -> {
                val accepted = synchronized(lock) {
                    if (!live(request)) null else {
                        val detail = detailBody
                        val privilege = acceptedPrivilege
                        val decision = acceptedRightsDecision
                        if (detail == null || privilege == null || decision == null) null
                        else Triple(detail, privilege, decision)
                    }
                } ?: return
                val result = LiteVideoRealSourceResponseParser().parse(
                    reply.body, accepted.first, request.selection.mvId,
                    request.selection.searchMkvHash, request.selection.role,
                    reply.sourceResponseProfile, accepted.second,
                )
                synchronized(lock) {
                    if (!live(request)) return@synchronized
                    when (result) {
                        is RemoteDataResult.Failure -> fail(request.selection, result.error)
                        is RemoteDataResult.Success -> {
                            val evidence = result.value
                            if (!evidence.renditionHash.sameResource(request.renditionHash.orEmpty()) ||
                                evidence.renditionHash.role != request.selection.role ||
                                evidence.renditionHash.qualifiedMvId != request.selection.mvId.value
                            ) {
                                fail(request.selection, RemoteDataError.InvalidResponse)
                            } else {
                                current = LiteVideoMvOwnerState.Candidate(
                                    request = request,
                                    evidence = evidence,
                                    rightsDecision = accepted.third,
                                    privilegeEvidence = accepted.second,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun fail(selection: LiteVideoMvSelection, reason: RemoteDataError) {
        current = LiteVideoMvOwnerState.Failed(selection, reason)
    }
}
