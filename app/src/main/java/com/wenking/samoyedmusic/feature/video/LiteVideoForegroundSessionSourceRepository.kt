package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoBackend
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoEndpointProfile
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMediaAdmission
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMediaAdmissionContext
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvOwnerState
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvSelection
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoMvSessionOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Marker for repositories that exclusively produce a current, admitted Lite foreground lease.
 * Never substitute a generic KugouVideoSourceRequestFactory for this contract.
 */
internal interface LiteForegroundVideoSourceRepository : VideoSourceRepository {
    fun revalidateCurrentAuthority(): Boolean
    fun isCurrentAuthority(): Boolean = revalidateCurrentAuthority()
}

internal data class LiteVideoCurrentSessionAuthority(
    val backend: LiteVideoBackend,
    val endpointProfile: LiteVideoEndpointProfile,
    val namespace: String,
    val namespaceEpoch: Long,
    val credentialSubject: String,
    val credentialEpoch: Long,
) {
    constructor(
        backend: LiteVideoBackend,
        endpointProfile: String,
        namespace: String,
        namespaceEpoch: Long,
        credentialSubject: String,
        credentialEpoch: Long,
    ) : this(
        backend,
        LiteVideoEndpointProfile.fromEvidenceId(endpointProfile),
        namespace,
        namespaceEpoch,
        credentialSubject,
        credentialEpoch,
    )
}

/**
 * Production-component composition for a current Lite foreground MV selection.
 *
 * The caller must supply a genuinely admitted Lite Owner/transport and a LIVE authority supplier.
 * This class does not grant an OFFLINE_ONLY selection permission to use a Provider endpoint.
 * There is deliberately no SharedDefault or generic URL fallback.
 */
internal class LiteVideoForegroundSessionSourceRepository(
    private val liteOwner: LiteVideoMvSessionOwner,
    private val selection: LiteVideoMvSelection,
    private val authority: () -> LiteVideoCurrentSessionAuthority?,
    private val cancelPreparedPlayback: () -> Unit,
    private val sourceWaitMs: Long = 12_000L,
) : LiteForegroundVideoSourceRepository {
    private var adapter: LiteVideoForegroundSharedSourceAdapter? = null

    @Volatile
    var terminal: String? = null
        private set

    private fun currentContext(candidate: LiteVideoMvOwnerState.Candidate): LiteVideoMediaAdmissionContext? {
        val session = authority() ?: return null
        return LiteVideoMediaAdmissionContext(
            request = candidate.request,
            currentOwnerState = liteOwner.snapshot(),
            currentBackend = session.backend,
            endpointProfile = session.endpointProfile,
            namespace = session.namespace,
            namespaceEpoch = session.namespaceEpoch,
            credentialSubject = session.credentialSubject,
            credentialEpoch = session.credentialEpoch,
        )
    }

    override fun revalidateCurrentAuthority(): Boolean =
        adapter?.revalidateCurrentAuthority() == true

    override fun isCurrentAuthority(): Boolean =
        adapter?.isCurrentAuthority() == true

    override suspend fun resolve(rendition: VideoRendition): VideoSourceResolutionResult {
        // Do not dispatch if a wrong MV/identity or stale/mismatched epoch was supplied.
        val live = authority() ?: return reject("LITE_AUTHORITY_REJECTED")
        if (live.backend != LiteVideoBackend.LITE ||
            live.endpointProfile != selection.endpointProfile ||
            live.namespace != selection.namespace || live.namespaceEpoch != selection.namespaceEpoch ||
            live.credentialSubject != selection.credentialSubject ||
            live.credentialEpoch != selection.credentialEpoch ||
            rendition.videoRef.nativeId != selection.mvId.value
        ) return reject("LITE_AUTHORITY_REJECTED")

        try {
            val existingSelection = when (val current = liteOwner.snapshot()) {
                is LiteVideoMvOwnerState.Pending -> current.request.selection
                is LiteVideoMvOwnerState.Candidate -> current.request.selection
                is LiteVideoMvOwnerState.Denied -> current.selection
                is LiteVideoMvOwnerState.Failed -> current.selection
                LiteVideoMvOwnerState.Idle -> null
            }
            if (existingSelection != selection) {
                liteOwner.select(selection)
            }
            var ownerTerminal: String? = null
            var ownerFailure: VideoSourceResolutionFailure? = null
            val candidate = withTimeoutOrNull(sourceWaitMs) {
                while (true) {
                    when (val state = liteOwner.snapshot()) {
                        is LiteVideoMvOwnerState.Candidate -> return@withTimeoutOrNull state
                        is LiteVideoMvOwnerState.Denied -> {
                            ownerTerminal = "LITE_OWNER_RIGHTS_DENIED"
                            ownerFailure = VideoSourceResolutionFailure.SourceUnavailable(null, "Rights denied")
                            return@withTimeoutOrNull null
                        }
                        is LiteVideoMvOwnerState.Failed -> {
                            ownerTerminal = "LITE_OWNER_ERROR"
                            ownerFailure = when (state.reason) {
                                RemoteDataError.AuthRequired,
                                RemoteDataError.AccessDenied,
                                RemoteDataError.NotFound,
                                RemoteDataError.Timeout,
                                RemoteDataError.RateLimited,
                                RemoteDataError.Network,
                                is RemoteDataError.ProviderFailure,
                                -> VideoSourceResolutionFailure.Transport(state.reason)
                                RemoteDataError.InvalidResponse,
                                is RemoteDataError.Unknown,
                                -> VideoSourceResolutionFailure.InvalidResponse
                            }
                            return@withTimeoutOrNull null
                        }
                        LiteVideoMvOwnerState.Idle -> {
                            ownerTerminal = "LITE_OWNER_IDLE"
                            ownerFailure = VideoSourceResolutionFailure.InvalidResponse
                            return@withTimeoutOrNull null
                        }
                        is LiteVideoMvOwnerState.Pending -> delay(15L)
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                null
            } ?: return reject(
                ownerTerminal ?: "LITE_SOURCE_OR_RIGHTS_REJECTED",
                ownerFailure ?: VideoSourceResolutionFailure.Transport(RemoteDataError.Timeout),
            )
            val detail = liteOwner.detailForCurrentCandidate()
                ?: return reject("LITE_DETAIL_NOT_CURRENT")
            val context = currentContext(candidate)
                ?: return reject("LITE_AUTHORITY_REJECTED")
            val admitted = LiteVideoMediaAdmission.inspect(
                context, candidate.evidence, detail, candidate.privilegeEvidence,
            )
            val lease = admitted.lease ?: return reject(
                "LITE_ADMISSION_${admitted.rejection ?: "UNKNOWN"}",
            )
            val providerRendition = detail.rendition(selection.role)
                ?: return reject("LITE_DETAIL_RENDITION_NOT_CURRENT")
            val authoritativeRendition = rendition.copy(
                codecFamily = "AVC_H264",
                providerTier = "sd",
                width = providerRendition.width,
                height = providerRendition.height,
                bitrate = providerRendition.bitrate,
                filesize = candidate.evidence.fileSizeBytes,
                providerHash = candidate.evidence.renditionHash.value,
                containerFamily = "mp4",
            )
            val nextAdapter = LiteVideoForegroundSharedSourceAdapter(
                lease = lease,
                currentContext = { currentContext(candidate) },
                cancelPreparedPlayback = cancelPreparedPlayback,
            )
            val source = nextAdapter.currentResolvedSource(
                videoRef = authoritativeRendition.videoRef,
                rendition = authoritativeRendition,
                expectedFileSize = candidate.evidence.fileSizeBytes,
                containerFamily = "mp4",
            ) ?: return reject("LITE_ADAPTER_REJECTED")
            if (source.remoteTransportPolicy != VideoRemoteTransportPolicy.LiteZeroRedirectNoCredentials ||
                !nextAdapter.revalidateCurrentAuthority()
            ) return reject("LITE_LEASE_NOT_CURRENT")
            adapter = nextAdapter
            terminal = null
            return VideoSourceResolutionResult.Success(source)
        } catch (cancelled: CancellationException) {
            liteOwner.invalidate()
            throw cancelled
        } catch (_: Exception) {
            return reject("LITE_COMPOSITION_EXCEPTION")
        }
    }

    private fun reject(
        reason: String,
        failure: VideoSourceResolutionFailure = VideoSourceResolutionFailure.InvalidResponse,
    ): VideoSourceResolutionResult.Failure {
        terminal = reason
        return VideoSourceResolutionResult.Failure(failure)
    }
}
