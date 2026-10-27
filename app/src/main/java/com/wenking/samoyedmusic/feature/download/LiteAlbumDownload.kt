package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext

/** Album hash is a candidate until download privilege explicitly advertises the same Standard hash. */
data class LiteAlbumDownloadCandidate(
    val identity: ProviderNativeAlbumDownloadIdentity,
    val candidateHash: String,
    val presentation: ManagedDownloadPresentationMetadata,
) {
    init { require(candidateHash.trim().matches(Regex("[0-9a-fA-F]{32}"))) }
}

/**
 * Typed provider-native Download handoff shared by native Album and Public Rank. No canonical
 * Song/MixSongID is fabricated; all IDs/hash come from the qualified queue occurrence.
 */
fun providerNativeDownloadCandidate(entry: PlaybackQueueEntry): LiteAlbumDownloadCandidate? {
    if (entry.source != PlaybackQueueSource.ProviderNativeRemote || entry.song != null) return null
    // Never turn a Standard (or unknown legacy) playback occurrence into Lite asset authority.
    if (entry.remoteBinding?.provenance != KugouBackendProvenance.Known(KugouBackend.LITE)) return null
    val context = entry.sourceContext as? PlaybackSourceContext.KugouProviderNativeResolution ?: return null
    val albumAudioId = context.providerAlbumAudioId.toLongOrNull()?.takeIf { it > 0L } ?: return null
    val audioId = context.providerAudioId?.toLongOrNull()?.takeIf { it > 0L }
    val albumId = context.providerAlbumId?.toLongOrNull()?.takeIf { it > 0L }
    val baseHash = context.providerHash.trim().takeIf { it.matches(Regex("[0-9a-fA-F]{32}")) } ?: return null
    return LiteAlbumDownloadCandidate(
        identity = ProviderNativeAlbumDownloadIdentity(albumId, albumAudioId, audioId),
        candidateHash = baseHash,
        presentation = ManagedDownloadPresentationMetadata(
            title = entry.presentation.title,
            artist = entry.presentation.artist,
            album = entry.presentation.album,
            artworkUrl = null,
            durationMs = entry.presentation.durationMs,
        ),
    )
}

sealed interface LiteAlbumDownloadCheck {
    data class Verified(val request: DownloadRequestIdentity, val access: DownloadAccess) : LiteAlbumDownloadCheck
    data class Failure(val detail: String) : LiteAlbumDownloadCheck
}

suspend fun checkLiteAlbumStandardDownload(
    candidate: LiteAlbumDownloadCandidate,
    repository: DownloadQualityCapabilityRepository,
): LiteAlbumDownloadCheck {
    val query = DownloadCapabilityQuery(null, candidate.candidateHash, candidate.identity)
    return when (val result = repository.query(query)) {
        is DownloadCapabilityResult.Failure -> LiteAlbumDownloadCheck.Failure("下载权限查询失败")
        is DownloadCapabilityResult.Success -> {
            val standards = result.capabilities.filter { it.quality == AudioQuality.Standard }
            val standard = standards.singleOrNull()
            if (standard == null || !standard.providerRenditionHash.equals(query.providerContentHash, true)) {
                LiteAlbumDownloadCheck.Failure("标准音质资源尚未验证")
            } else {
                LiteAlbumDownloadCheck.Verified(
                    DownloadRequestIdentity(null, AudioQuality.Standard, standard.providerRenditionHash, candidate.identity),
                    standard.access,
                )
            }
        }
    }
}

data class LiteAlbumDownloadBatchResult(
    val managed: ManagedDownloadBatchResult,
    val vipRequiredCount: Int,
    val authRequiredCount: Int,
    val unavailableCount: Int,
)

/**
 * Shared provider-native action admission boundary used by Album, Public Rank, Listening Rank and
 * Player More after the shared quality picker has produced an explicit quality.
 */
suspend fun ProductionDownloadLibrary.admitProviderNativeDownloads(
    candidates: Collection<LiteAlbumDownloadCandidate>,
    quality: AudioQuality,
): LiteAlbumDownloadBatchResult = admitLiteAlbumDownloads(candidates, quality)

/** Shared controller admission; unsupported native authentication never reaches Standard authority. */
internal suspend fun admitLiteAlbumStandardDownloads(
    candidates: Collection<LiteAlbumDownloadCandidate>,
    repository: DownloadQualityCapabilityRepository,
    admit: suspend (DownloadRequestIdentity, ManagedDownloadPresentationMetadata) -> ManagedDownloadAdmissionOutcome,
): LiteAlbumDownloadBatchResult {
    val selected = candidates.distinctBy { it.identity.stableKey }
    val outcomes = mutableListOf<ManagedDownloadAdmissionOutcome>()
    var vip = 0
    var auth = 0
    var unavailable = 0
    var failed = 0
    for (candidate in selected) {
        when (val check = checkLiteAlbumStandardDownload(candidate, repository)) {
            is LiteAlbumDownloadCheck.Failure -> failed++
            is LiteAlbumDownloadCheck.Verified -> when (check.access) {
                DownloadAccess.Free -> outcomes += admit(check.request, candidate.presentation)
                DownloadAccess.VipRequired -> vip++
                DownloadAccess.AuthRequired -> auth++
                is DownloadAccess.Unavailable, DownloadAccess.Unresolved,
                DownloadAccess.ExactSourceCandidate -> unavailable++
            }
        }
    }
    return LiteAlbumDownloadBatchResult(
        ManagedDownloadBatchResult(
            requestedCount = selected.size,
            newlyAdmittedCount = outcomes.count { it == ManagedDownloadAdmissionOutcome.Admitted },
            alreadyDownloadedCount = outcomes.count { it == ManagedDownloadAdmissionOutcome.AlreadyDownloaded },
            alreadyManagedCount = outcomes.count { it == ManagedDownloadAdmissionOutcome.AlreadyManaged },
            notRequestableCount = vip + auth + unavailable + outcomes.count { it == ManagedDownloadAdmissionOutcome.NotRequestable },
            admissionFailedCount = failed + outcomes.count { it is ManagedDownloadAdmissionOutcome.Failed },
            notReadyCount = outcomes.count { it == ManagedDownloadAdmissionOutcome.NotReady },
        ), vip, auth, unavailable,
    )
}
