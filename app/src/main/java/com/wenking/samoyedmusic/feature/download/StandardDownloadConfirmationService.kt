package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/** This seam is used only by explicit Standard download confirmation, never picker verification. */
internal class StandardDownloadConfirmationService(
    private val admissionRepository: StandardDownloadAdmissionRepository,
    sourceRepository: DownloadSourceRepository,
    ledger: VipPreparationLedger,
    private val authority: () -> VipPreparationAuthority?,
    isCurrent: (VipPreparationAuthority) -> Boolean,
    private val targetFor: suspend (Song, AudioQuality) -> VipPreparationTarget?,
    private val port: StandardVipPreparationPort = UnsupportedVipPreparationPort,
    private val transferSources: PreparedStandardTransferSource? = null,
    private val enabledAtAssembly: Boolean = port.supported,
) {
    private val preparation = StandardVipDownloadPreparation(sourceRepository, port, ledger, isCurrent)

    suspend fun confirm(
        songs: Collection<Song>,
        quality: AudioQuality,
        authorityGeneration: StandardDownloadAuthorityGeneration? = null,
        isAuthorityCurrent: (StandardDownloadAuthorityGeneration) -> Boolean = { false },
        admit: suspend (Collection<Song>, AudioQuality) -> ManagedDownloadBatchResult,
    ): ManagedDownloadBatchResult {
        if (!enabledAtAssembly) return admitVerifiedStandardDownloads(songs, quality, admissionRepository,
            authorityGeneration, isAuthorityCurrent, admit)
        val selected = songs.distinctBy(Song::id)
        var total = ManagedDownloadBatchResult(selected.size, 0, 0, 0, 0, 0)
        // Capture once, before any suspension. A new account cannot take over the rest of a batch.
        val capturedAuthority = authority()
        val admitCaptured: suspend (Collection<Song>, AudioQuality) -> ManagedDownloadBatchResult = { selectedSongs, selectedQuality ->
            withContext(StandardTransferAuthorization(capturedAuthority)) { admit(selectedSongs, selectedQuality) }
        }
        for (song in selected) {
            var admitted: ManagedDownloadBatchResult? = null
            try {
                check(capturedAuthority == authority()) { "Standard Download session changed." }
                val existing = admissionRepository.verify(song, quality)
                check(capturedAuthority == authority()) { "Standard Download session changed." }
                if (existing is StandardDownloadQualityAdmission.Authorized) {
                    val request = downloadRequestFor(song, quality)
                    if (transferSources == null || (request != null &&
                            transferSources.authorizeExisting(request, capturedAuthority))) {
                        admitted = admitVerifiedStandardDownloads(listOf(song), quality,
                            StandardDownloadAdmissionRepository { _, _ -> existing },
                            authorityGeneration, isAuthorityCurrent, admitCaptured)
                    }
                } else {
                    val target = targetFor(song, quality)
                    if (capturedAuthority != null && target != null && capturedAuthority == authority()) {
                        preparation.confirm(VipDownloadIntent(target, capturedAuthority,
                            VipPreparationTrigger.ConfirmedDownload)) { source ->
                            if (transferSources == null || transferSources.authorizeConfirmed(source, capturedAuthority)) {
                                admitted = admitCaptured(listOf(song), quality)
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Metadata/ledger/source failures are not permission to transfer.
            }
            val result = admitted
            total = if (result == null) total.copy(admissionFailedCount = total.admissionFailedCount + 1)
            else total.copy(
                newlyAdmittedCount = total.newlyAdmittedCount + result.newlyAdmittedCount,
                alreadyDownloadedCount = total.alreadyDownloadedCount + result.alreadyDownloadedCount,
                alreadyManagedCount = total.alreadyManagedCount + result.alreadyManagedCount,
                notRequestableCount = total.notRequestableCount + result.notRequestableCount,
                admissionFailedCount = total.admissionFailedCount + result.admissionFailedCount,
                notReadyCount = total.notReadyCount + result.notReadyCount,
            )
        }
        return total
    }
}

/** Read-only Download privilege mapping; no identity hydration or rights operation is inferred. */
internal suspend fun resolveVipPreparationTarget(
    song: Song,
    quality: AudioQuality,
    capabilities: DownloadQualityCapabilityRepository,
    hydrate: suspend (DownloadRequestIdentity, Map<AudioQuality, String>, String?) -> Pair<String, String?>? =
        { _, _, _ -> null },
): VipPreparationTarget? {
    val request = downloadRequestFor(song, quality) ?: return null
    val query = DownloadCapabilityQuery.fromSong(song) ?: return null
    val result = capabilities.query(query) as? DownloadCapabilityResult.Success ?: return null
    // Ambiguous capability rows are not an authority to spend a preparation operation.
    val capability = result.capabilities.filter { it.quality == quality }.singleOrNull() ?: return null
    if (capability.access != DownloadAccess.VipRequired && capability.access != DownloadAccess.Free) return null
    val hash = capability.providerRenditionHash.trim().lowercase()
        .takeIf { it.matches(Regex("[0-9a-f]{32}")) } ?: return null
    // Search supplies MixSongID, not necessarily AlbumAudioID. Hydrate through the
    // existing authenticated read-only identity contract; never equate the two IDs.
    val knownAudio = song.providerAlbumAudioId?.takeIf { it.matches(Regex("[1-9][0-9]*")) }
    val knownAlbum = song.providerAlbumId?.takeIf { it.matches(Regex("[1-9][0-9]*")) }
    val hydrated = if (knownAudio == null) hydrate(
        request,
        result.capabilities.associate { it.quality to it.providerRenditionHash },
        knownAlbum,
    ) else null
    if (hydrated != null && knownAlbum != null && hydrated.second != knownAlbum) return null
    val albumAudioId = hydrated?.first?.takeIf { it.matches(Regex("[1-9][0-9]*")) }
        ?: knownAudio ?: return null
    return VipPreparationTarget(
        request, albumAudioId, hash,
        displayName = "${song.artist} - ${song.title}".takeIf { it.length in 1..256 &&
            it.none(Char::isISOControl) },
        albumId = hydrated?.second ?: knownAlbum,
    )
}
