package com.wenking.samoyedmusic.data.remote.kugou

import java.net.URI
import java.util.Locale

/**
 * Session-scoped inputs for the final foreground Source admission boundary.
 *
 * A successful Source response alone remains insufficient: the current Owner occurrence, original
 * foreground rights decision and evidence-scoped transport authority must all still match.
 */
internal data class LiteVideoMediaAdmissionContext(
    val request: LiteVideoMvRequest,
    val currentOwnerState: LiteVideoMvOwnerState,
    val currentBackend: LiteVideoBackend,
    val endpointProfile: LiteVideoEndpointProfile,
    val namespace: String,
    val namespaceEpoch: Long,
    val credentialSubject: String,
    val credentialEpoch: Long,
) {
    constructor(
        request: LiteVideoMvRequest,
        currentOwnerState: LiteVideoMvOwnerState,
        currentBackend: LiteVideoBackend,
        endpointProfile: String,
        namespace: String,
        namespaceEpoch: Long,
        credentialSubject: String,
        credentialEpoch: Long,
    ) : this(
        request,
        currentOwnerState,
        currentBackend,
        LiteVideoEndpointProfile.fromEvidenceId(endpointProfile),
        namespace,
        namespaceEpoch,
        credentialSubject,
        credentialEpoch,
    )
}

internal enum class LiteVideoMediaRejection {
    STALE_OPERATION,
    WRONG_PROFILE,
    RIGHTS_UNVERIFIED,
    RIGHTS_DENIED,
    HASH_OR_ROLE_MISMATCH,
    MEDIA_METADATA_MISMATCH,
    UNSAFE_URL,
    TRANSPORT_AUTHORITY_UNKNOWN,
}

internal enum class LiteVideoSourceTransportDecision {
    ACCEPTED_EVIDENCED_HTTP,
    HTTPS_AUTHORITY_UNKNOWN,
    REJECTED,
    REDIRECT_REJECTED,
}

/**
 * Narrow transport authority reconstructed from retained Lite MV media evidence.
 *
 * This is deliberately stricter than the shared generic Video HTTP policy: cleartext is accepted
 * only for the two exact observed CDN authorities, the observed profile is an mp4 path without
 * user-info/query/fragment, and redirects are not admitted by this evidence.
 */
internal object LiteVideoSourceTransportPolicy {
    private val evidencedCleartextHosts = setOf(
        "fsmvandroid.tx.kugou.com",
        "fsmvandroid.kugou.com",
        "fsmvpc.tx.kugou.com",
        "fsmvpc.kugou.com",
    )

    fun classify(uri: URI, redirectCount: Int = 0): LiteVideoSourceTransportDecision {
        if (redirectCount != 0) return LiteVideoSourceTransportDecision.REDIRECT_REJECTED
        if (!uri.isAbsolute || uri.isOpaque || uri.rawUserInfo != null || uri.rawFragment != null ||
            uri.rawQuery != null
        ) return LiteVideoSourceTransportDecision.REJECTED
        val host = uri.host?.lowercase(Locale.ROOT)?.takeIf(String::isNotBlank)
            ?: return LiteVideoSourceTransportDecision.REJECTED
        val path = uri.path.orEmpty()
        if (!path.lowercase(Locale.ROOT).endsWith(".mp4")) {
            return LiteVideoSourceTransportDecision.REJECTED
        }
        return when (uri.scheme?.lowercase(Locale.ROOT)) {
            "http" -> {
                if (uri.port !in listOf(-1, 80) || host !in evidencedCleartextHosts) {
                    LiteVideoSourceTransportDecision.REJECTED
                } else {
                    LiteVideoSourceTransportDecision.ACCEPTED_EVIDENCED_HTTP
                }
            }
            "https" -> {
                if (uri.port !in listOf(-1, 443) || host == "localhost" ||
                    host.endsWith(".localhost") || host.endsWith(".local") ||
                    host.endsWith(".internal") || host.contains(':') ||
                    host.matches(Regex("[0-9.]+"))
                ) {
                    LiteVideoSourceTransportDecision.REJECTED
                } else {
                    // Structurally safe TLS is not the same as accepted Lite MV CDN authority.
                    LiteVideoSourceTransportDecision.HTTPS_AUTHORITY_UNKNOWN
                }
            }
            else -> LiteVideoSourceTransportDecision.REJECTED
        }
    }
}

/**
 * Ephemeral foreground lease for exactly the current Owner occurrence.
 *
 * No Provider URL is made durable here. A future playback occurrence must resolve Source again.
 * The retained evidence does not establish a wall-clock TTL, so age alone is not treated as expiry.
 */
internal class LiteVideoForegroundMediaLease internal constructor(
    private val request: LiteVideoMvRequest,
    private val source: LiteVideoProviderSourceCandidate,
    val originalRights: LiteVideoOriginalForegroundEvaluation,
) {
    private val urls: List<LiteVideoProviderSourceUri> = listOfNotNull(source.primary) + source.backups
    val forwardedRequestHeaders: Map<String, String> = emptyMap()
    val acceptedRedirectCount: Int = 0

    fun isCurrent(context: LiteVideoMediaAdmissionContext?): Boolean {
        if (context == null) return false
        val state = context.currentOwnerState as? LiteVideoMvOwnerState.Candidate ?: return false
        val selection = request.selection
        return context.request === request &&
            state.request === request &&
            state.evidence === source &&
            state.rightsDecision == LiteVideoMvRightsDecision.ALLOWED_BY_ORIGINAL_CLIENT_CONSUMER &&
            context.currentBackend == LiteVideoBackend.LITE &&
            context.endpointProfile == selection.endpointProfile &&
            context.namespace == selection.namespace &&
            context.namespaceEpoch == selection.namespaceEpoch &&
            context.credentialSubject == selection.credentialSubject &&
            context.credentialEpoch == selection.credentialEpoch
    }

    /** Provider URLs are usable only while this exact Owner occurrence remains current. */
    fun currentUrls(context: LiteVideoMediaAdmissionContext?): List<LiteVideoProviderSourceUri> =
        if (isCurrent(context)) urls else emptyList()
}

internal data class LiteVideoMediaAdmissionResult(
    val rejection: LiteVideoMediaRejection? = null,
    val candidateCount: Int = 0,
    val lease: LiteVideoForegroundMediaLease? = null,
) {
    val playable: Boolean get() = rejection == null && lease != null
}

internal object LiteVideoMediaAdmission {
    fun inspect(
        context: LiteVideoMediaAdmissionContext,
        candidate: LiteVideoProviderSourceCandidate,
        detail: LiteVideoProviderDetailEvidence,
        privilege: LiteVideoProviderPrivilegeEvidence?,
    ): LiteVideoMediaAdmissionResult {
        val request = context.request
        val selection = request.selection
        val state = context.currentOwnerState as? LiteVideoMvOwnerState.Candidate
            ?: return reject(LiteVideoMediaRejection.STALE_OPERATION)
        if (state.request !== request || state.evidence !== candidate ||
            request.phase != LiteVideoMvPhase.SOURCE ||
            context.currentBackend != LiteVideoBackend.LITE ||
            context.namespace != selection.namespace ||
            context.namespaceEpoch != selection.namespaceEpoch ||
            context.credentialSubject != selection.credentialSubject ||
            context.credentialEpoch != selection.credentialEpoch
        ) return reject(LiteVideoMediaRejection.STALE_OPERATION)

        if (context.endpointProfile != selection.endpointProfile ||
            selection.endpointProfile != LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND
        ) return reject(LiteVideoMediaRejection.WRONG_PROFILE)

        val rendition = detail.rendition(selection.role)
            ?: return reject(LiteVideoMediaRejection.HASH_OR_ROLE_MISMATCH)
        if (detail.mvId != selection.mvId.value ||
            rendition.hash.qualifiedMvId != selection.mvId.value ||
            !rendition.hash.sameResource(candidate.renditionHash.value) ||
            candidate.renditionHash.role != selection.role ||
            candidate.renditionHash.qualifiedMvId != selection.mvId.value ||
            !rendition.hash.sameResource(request.renditionHash.orEmpty())
        ) return reject(LiteVideoMediaRejection.HASH_OR_ROLE_MISMATCH)

        if (candidate.fileSizeBytes <= 0L ||
            (rendition.fileSizeBytes != null && rendition.fileSizeBytes != candidate.fileSizeBytes) ||
            (privilege?.infoFileSizeBytes != null &&
                privilege.infoFileSizeBytes != candidate.fileSizeBytes)
        ) return reject(LiteVideoMediaRejection.MEDIA_METADATA_MISMATCH)

        val acceptedPrivilege = state.privilegeEvidence
        if (privilege == null || privilege != acceptedPrivilege ||
            state.rightsDecision != LiteVideoMvRightsDecision.ALLOWED_BY_ORIGINAL_CLIENT_CONSUMER
        ) return reject(LiteVideoMediaRejection.RIGHTS_UNVERIFIED)
        if (acceptedPrivilege.mvId != selection.mvId.value ||
            acceptedPrivilege.renditionHash.qualifiedMvId != selection.mvId.value ||
            acceptedPrivilege.renditionHash.role != selection.role ||
            !acceptedPrivilege.renditionHash.sameResource(candidate.renditionHash.value)
        ) return reject(LiteVideoMediaRejection.RIGHTS_UNVERIFIED)
        when (candidate.kind) {
            LiteVideoSourceCandidateKind.ProviderSourceCandidate ->
                if (candidate.rawProviderPrivilege != acceptedPrivilege.privilege) {
                    return reject(LiteVideoMediaRejection.RIGHTS_UNVERIFIED)
                }
            LiteVideoSourceCandidateKind.OriginalLite529AnonymousForeground ->
                if (candidate.rawProviderPrivilege != null) {
                    return reject(LiteVideoMediaRejection.RIGHTS_UNVERIFIED)
                }
        }

        val rights = LiteVideoOriginalForegroundRightsConsumer.evaluate(acceptedPrivilege)
        when (rights.outcome) {
            LiteVideoOriginalForegroundOutcome.ALLOWED -> Unit
            LiteVideoOriginalForegroundOutcome.NO_COPYRIGHT,
            LiteVideoOriginalForegroundOutcome.FEE_OR_VIP_REQUIRED ->
                return reject(LiteVideoMediaRejection.RIGHTS_DENIED)
            LiteVideoOriginalForegroundOutcome.UNRESOLVED ->
                return reject(LiteVideoMediaRejection.RIGHTS_UNVERIFIED)
        }

        val urls = listOfNotNull(candidate.primary) + candidate.backups
        if (urls.isEmpty() || urls.map { it.uri }.toSet().size != urls.size) {
            return reject(LiteVideoMediaRejection.UNSAFE_URL)
        }
        val transport = urls.map { LiteVideoSourceTransportPolicy.classify(it.uri) }
        if (transport.any {
                it == LiteVideoSourceTransportDecision.REJECTED ||
                    it == LiteVideoSourceTransportDecision.REDIRECT_REJECTED
            }
        ) return reject(LiteVideoMediaRejection.UNSAFE_URL, urls.size)
        if (transport.any { it == LiteVideoSourceTransportDecision.HTTPS_AUTHORITY_UNKNOWN }) {
            return reject(LiteVideoMediaRejection.TRANSPORT_AUTHORITY_UNKNOWN, urls.size)
        }

        val lease = LiteVideoForegroundMediaLease(request, candidate, rights)
        return LiteVideoMediaAdmissionResult(
            candidateCount = urls.size,
            lease = lease,
        )
    }

    private fun reject(reason: LiteVideoMediaRejection, count: Int = 0) =
        LiteVideoMediaAdmissionResult(reason, count)
}
