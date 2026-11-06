package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import java.util.concurrent.ConcurrentHashMap
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Immutable expectation inherited by admission children and one managed operation.
 * The mutable request-keyed permit alone can never substitute a later account/session. */
internal class StandardTransferAuthorization(
    val authority: VipPreparationAuthority?,
    val partialDescriptor: DownloadPartialDescriptor? = null,
) :
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<StandardTransferAuthorization>
}

internal enum class DownloadResumeRejection {
    AccountUnavailable, UnprovenTaskAccount, AccountMismatch, SessionChanged,
    AccessDenied, AuthorizationUnresolved, SourceUnavailable, RenditionChanged, PartialMismatch,
    ExplicitResumeRequired,
}

internal fun DownloadSourceFailure.resumeRejection(): DownloadResumeRejection = when (this) {
    is DownloadSourceFailure.AccessRestricted -> when (access) {
        DownloadAccess.AuthRequired -> DownloadResumeRejection.AccountUnavailable
        DownloadAccess.Unresolved -> DownloadResumeRejection.AuthorizationUnresolved
        else -> DownloadResumeRejection.AccessDenied
    }
    is DownloadSourceFailure.InvalidSource -> DownloadResumeRejection.RenditionChanged
    DownloadSourceFailure.InvalidResponse -> DownloadResumeRejection.AuthorizationUnresolved
    else -> DownloadResumeRejection.SourceUnavailable
}

/** Read-only transfer guard, installed for the entire lifetime of a supported preparation assembly. */
internal class PreparedStandardTransferSource(
    private val sources: DownloadSourceRepository,
    private val capabilities: DownloadQualityCapabilityRepository,
    private val authority: () -> VipPreparationAuthority?,
) : DownloadSourceRepository {
    private data class Permit(val fingerprint: String, val authority: VipPreparationAuthority)
    private val permits = ConcurrentHashMap<String, Permit>()

    fun authorizedAccountNamespace(request: DownloadRequestIdentity): String? =
        permits[request.stableId]?.authority?.takeIf { it == authority() }?.accountNamespace

    /** Called only inside an explicit managed Resume/Retry job. No preparation port exists here. */
    suspend fun reauthorizeResume(attempt: ManagedDownloadAttempt, partial: File): DownloadResumeRejection? {
        val request = attempt.requestIdentity
        if (request.backendProvenance != KugouBackendProvenance.Known(KugouBackend.STANDARD)) return null
        permits.remove(request.stableId)
        val captured = authority() ?: return DownloadResumeRejection.AccountUnavailable
        val owner = attempt.accountNamespace ?: return DownloadResumeRejection.UnprovenTaskAccount
        if (owner != captured.accountNamespace) return DownloadResumeRejection.AccountMismatch
        val resolved = validatedResolution(request)
        currentCoroutineContext().ensureActive()
        if (captured != authority()) return DownloadResumeRejection.SessionChanged
        if (resolved is DownloadSourceResult.Failure) return resolved.failure.resumeRejection()
        val source = (resolved as DownloadSourceResult.Success).descriptor
        if (source.expectedFileSize == null || source.expectedFileSize <= 0 ||
            attempt.resolvedQuality?.let { it != source.resolvedQuality } == true ||
            attempt.providerRenditionHash?.let { !it.equals(source.providerRenditionHash, true) } == true ||
            attempt.containerFamily?.let { it != source.containerFamily } == true ||
            attempt.extension?.let { !it.equals(source.extension, true) } == true ||
            attempt.expectedFileSize?.let { it != source.expectedFileSize } == true ||
            attempt.partialDescriptor?.let { !it.isCompatibleWith(source) } == true
        ) return DownloadResumeRejection.RenditionChanged
        val compatible = try {
            val length = if (partial.exists()) partial.length() else 0L
            val checkpoint = attempt.partialDescriptor
            length <= source.expectedFileSize &&
                (checkpoint == null && length == 0L || checkpoint != null && checkpoint.bytesStored == length)
        } catch (_: Exception) { false }
        if (!compatible) return DownloadResumeRejection.PartialMismatch
        return if (authorizeConfirmed(source, captured)) null else DownloadResumeRejection.SessionChanged
    }

    override suspend fun resolve(request: DownloadRequestIdentity): DownloadSourceResult {
        if (request.backendProvenance != KugouBackendProvenance.Known(KugouBackend.STANDARD)) {
            return sources.resolve(request)
        }
        val expected = currentCoroutineContext()[StandardTransferAuthorization]
        if (expected != null && (expected.authority == null || expected.authority != authority())) return rejected()
        val resolved = validatedResolution(request)
        if (resolved !is DownloadSourceResult.Success) return resolved
        val source = resolved.descriptor
        // Another confirmation may replace the request-keyed permit in this same session.
        // The managed operation's persisted partial must still reject that new rendition.
        if (expected?.partialDescriptor?.isCompatibleWith(source) == false) return rejected()
        val permit = permits[request.stableId]
        if (expected != null && permit?.authority != expected.authority) return rejected()
        if (permit != null) {
            if (permit.authority != authority() || permit.fingerprint != fingerprint(source)) {
                return rejected()
            }
        } else if (source.authorityScope == DownloadSourceAuthorityScope.CurrentAccountSession) {
            // Permits are ephemeral: process recovery requires explicit confirmation, never a spend retry.
            return rejected()
        }
        return resolved
    }

    suspend fun authorizeExisting(request: DownloadRequestIdentity, expected: VipPreparationAuthority?): Boolean {
        return verifyAndAuthorizeExisting(request, expected) is DownloadSourceResult.Success
    }

    suspend fun verifyAndAuthorizeExisting(
        request: DownloadRequestIdentity,
        expected: VipPreparationAuthority?,
        song: com.wenking.samoyedmusic.core.model.Song? = null,
        operationGeneration: Long = 0L,
    ): DownloadSourceResult {
        val verify: suspend () -> DownloadSourceResult = { validatedResolution(request) }
        val resolved = if (song != null && sources is StandardDownloadVerificationScope) {
            sources.withVerificationContext(song, operationGeneration, verify)
        } else {
            verify()
        }
        if (resolved !is DownloadSourceResult.Success) return resolved
        val source = resolved.descriptor
        if (source.authorityScope == DownloadSourceAuthorityScope.PublicSource) {
            permits.remove(request.stableId)
            return resolved
        }
        if (expected == null || !authorizeConfirmed(source, expected)) return rejected()
        return resolved
    }

    fun authorizeConfirmed(source: DownloadSourceDescriptor, expected: VipPreparationAuthority): Boolean {
        if (authority() != expected || !source.matchesExact(source.requestIdentity, source.providerRenditionHash)) {
            return false
        }
        permits[source.requestIdentity.stableId] = Permit(fingerprint(source), expected)
        return true
    }

    private suspend fun validatedResolution(request: DownloadRequestIdentity): DownloadSourceResult = try {
        currentCoroutineContext().ensureActive()
        val captured = authority()
        val query = DownloadCapabilityQuery(request.songRef, request.providerContentKey)
        val available = capabilities.query(query)
        if (available is DownloadCapabilityResult.Failure) {
            DownloadSourceResult.Failure(if (available.error == RemoteDataError.AuthRequired)
                DownloadSourceFailure.AccessRestricted(DownloadAccess.AuthRequired)
            else DownloadSourceFailure.Transport(available.error))
        } else {
            val capability = (available as DownloadCapabilityResult.Success).capabilities
                .filter { it.quality == request.requestedQuality }.singleOrNull()
            if (capability == null || !capability.providerRenditionHash.matches(Regex("[0-9a-fA-F]{32}")) ||
                capability.quality != request.requestedQuality) DownloadSourceResult.Failure(DownloadSourceFailure.InvalidResponse)
            else if (capability.access != DownloadAccess.Free && capability.access != DownloadAccess.VipRequired &&
                    capability.access != DownloadAccess.AuthRequired &&
                    capability.access != DownloadAccess.ExactSourceCandidate &&
                    capability.access != DownloadAccess.Unresolved) DownloadSourceResult.Failure(
                DownloadSourceFailure.AccessRestricted(capability.access))
            else when (val result = sources.resolve(request)) {
                is DownloadSourceResult.Failure -> result
                is DownloadSourceResult.Success -> {
                    currentCoroutineContext().ensureActive()
                    val source = result.descriptor
                    if (!source.matchesExact(request, capability.providerRenditionHash) ||
                        (source.authorityScope == DownloadSourceAuthorityScope.CurrentAccountSession &&
                            (captured == null || captured != authority()))
                    ) rejected() else result
                }
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) { rejected() }

    private fun fingerprint(source: DownloadSourceDescriptor): String = preparationDigest(
        source.requestIdentity.stableId, source.resolvedQuality.name,
        source.providerRenditionHash.lowercase(), source.containerFamily.name, source.extension.lowercase(),
        source.expectedFileSize?.toString() ?: "unknown", source.authorityScope.name,
    )

    private fun rejected() = DownloadSourceResult.Failure(DownloadSourceFailure.InvalidSource(
        "The confirmed Download rendition or current session must be revalidated before transfer."))
}
