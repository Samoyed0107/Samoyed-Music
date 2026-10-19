package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException

/** Read-only transfer guard, installed for the entire lifetime of a supported preparation assembly. */
internal class PreparedStandardTransferSource(
    private val sources: DownloadSourceRepository,
    private val capabilities: DownloadQualityCapabilityRepository,
    private val authority: () -> VipPreparationAuthority?,
) : DownloadSourceRepository {
    private data class Permit(val fingerprint: String, val authority: VipPreparationAuthority)
    private val permits = ConcurrentHashMap<String, Permit>()

    override suspend fun resolve(request: DownloadRequestIdentity): DownloadSourceResult {
        if (request.backendProvenance != KugouBackendProvenance.Known(KugouBackend.STANDARD)) {
            return sources.resolve(request)
        }
        val resolved = validatedResolution(request)
        if (resolved !is DownloadSourceResult.Success) return resolved
        val source = resolved.descriptor
        val permit = permits[request.stableId]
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
        val resolved = validatedResolution(request) as? DownloadSourceResult.Success ?: return false
        val source = resolved.descriptor
        if (source.authorityScope == DownloadSourceAuthorityScope.PublicSource) {
            permits.remove(request.stableId)
            return true
        }
        return expected != null && authorizeConfirmed(source, expected)
    }

    fun authorizeConfirmed(source: DownloadSourceDescriptor, expected: VipPreparationAuthority): Boolean {
        if (authority() != expected || !source.matchesExact(source.requestIdentity, source.providerRenditionHash)) {
            return false
        }
        permits[source.requestIdentity.stableId] = Permit(fingerprint(source), expected)
        return true
    }

    private suspend fun validatedResolution(request: DownloadRequestIdentity): DownloadSourceResult = try {
        val captured = authority()
        val query = DownloadCapabilityQuery(request.songRef, request.providerContentKey)
        val available = capabilities.query(query) as? DownloadCapabilityResult.Success
        val capability = available?.capabilities?.filter { it.quality == request.requestedQuality }?.singleOrNull()
        if (capability == null || !capability.providerRenditionHash.matches(Regex("[0-9a-fA-F]{32}")) ||
            (capability.access != DownloadAccess.Free && capability.access != DownloadAccess.VipRequired &&
                capability.access != DownloadAccess.AuthRequired)) rejected()
        else when (val result = sources.resolve(request)) {
            is DownloadSourceResult.Failure -> result
            is DownloadSourceResult.Success -> {
                val source = result.descriptor
                if (!source.matchesExact(request, capability.providerRenditionHash) ||
                    (source.authorityScope == DownloadSourceAuthorityScope.CurrentAccountSession &&
                        (captured == null || captured != authority()))
                ) rejected() else result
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
