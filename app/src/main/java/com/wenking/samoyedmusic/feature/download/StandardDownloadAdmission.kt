package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.Song

sealed interface StandardDownloadQualityAdmission {
    data class Authorized(
        val resolvedQuality: AudioQuality,
        val exactFileSizeBytes: Long?,
    ) : StandardDownloadQualityAdmission

    data class Restricted(val access: DownloadAccess) : StandardDownloadQualityAdmission
    data class Fallback(val resolvedQuality: AudioQuality) : StandardDownloadQualityAdmission
    data object NotAdvertised : StandardDownloadQualityAdmission
    data object SourceMissing : StandardDownloadQualityAdmission
    data object Unresolved : StandardDownloadQualityAdmission
}

fun interface StandardDownloadAdmissionRepository {
    suspend fun verify(song: Song, quality: AudioQuality): StandardDownloadQualityAdmission
}

internal class DownloadSourceStandardAdmissionRepository(
    private val sourceRepository: DownloadSourceRepository,
) : StandardDownloadAdmissionRepository {
    override suspend fun verify(song: Song, quality: AudioQuality): StandardDownloadQualityAdmission {
        val request = downloadRequestFor(song, quality)
            ?: return StandardDownloadQualityAdmission.Unresolved
        return when (val result = sourceRepository.resolve(request)) {
            is DownloadSourceResult.Failure -> when (val failure = result.failure) {
                is DownloadSourceFailure.AccessRestricted ->
                    StandardDownloadQualityAdmission.Restricted(failure.access)
                DownloadSourceFailure.SourceMissing -> StandardDownloadQualityAdmission.SourceMissing
                else -> StandardDownloadQualityAdmission.Unresolved
            }
            is DownloadSourceResult.Success -> {
                val descriptor = result.descriptor
                if (descriptor.resolvedQuality != quality) {
                    StandardDownloadQualityAdmission.Fallback(descriptor.resolvedQuality)
                } else {
                    StandardDownloadQualityAdmission.Authorized(
                        resolvedQuality = descriptor.resolvedQuality,
                        exactFileSizeBytes = descriptor.expectedFileSize,
                    )
                }
            }
        }
    }
}

internal suspend fun admitVerifiedStandardDownloads(
    songs: Collection<Song>,
    quality: AudioQuality,
    admissionRepository: StandardDownloadAdmissionRepository,
    admit: suspend (Collection<Song>, AudioQuality) -> ManagedDownloadBatchResult,
): ManagedDownloadBatchResult {
    val selected = songs.distinctBy(Song::id)
    if (selected.isEmpty()) return ManagedDownloadBatchResult(0, 0, 0, 0, 0, 0)
    val authorized = buildList {
        for (song in selected) {
            if (admissionRepository.verify(song, quality) is StandardDownloadQualityAdmission.Authorized) {
                add(song)
            }
        }
    }
    val rejectedCount = selected.size - authorized.size
    if (authorized.isEmpty()) {
        return ManagedDownloadBatchResult(
            requestedCount = selected.size,
            newlyAdmittedCount = 0,
            alreadyDownloadedCount = 0,
            alreadyManagedCount = 0,
            notRequestableCount = 0,
            admissionFailedCount = rejectedCount,
        )
    }
    val managed = admit(authorized, quality)
    return managed.copy(
        requestedCount = selected.size,
        admissionFailedCount = managed.admissionFailedCount + rejectedCount,
    )
}
