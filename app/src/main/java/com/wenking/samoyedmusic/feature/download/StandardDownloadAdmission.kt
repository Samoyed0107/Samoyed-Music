package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration

data class StandardDownloadAuthorityGeneration(
    val backend: KugouBackend,
    val sessionGeneration: SessionGeneration,
) {
    init {
        require(backend == KugouBackend.STANDARD) {
            "Standard Download authority must remain bound to the Standard backend."
        }
    }
}

sealed interface StandardDownloadQualityAdmission {
    data class Authorized(
        val resolvedQuality: AudioQuality,
        val exactFileSizeBytes: Long?,
        val authorityScope: DownloadSourceAuthorityScope = DownloadSourceAuthorityScope.PublicSource,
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

/** Operation-local verification scope. Implementations may reuse read-only authority evidence
 * only while this block, Song identity and operation generation remain current. */
internal interface StandardDownloadVerificationScope {
    suspend fun <T> withVerificationContext(
        song: Song,
        operationGeneration: Long,
        block: suspend () -> T,
    ): T
}

internal class DownloadSourceStandardAdmissionRepository(
    private val sourceRepository: DownloadSourceRepository,
) : StandardDownloadAdmissionRepository, StandardDownloadVerificationScope {
    override suspend fun <T> withVerificationContext(
        song: Song,
        operationGeneration: Long,
        block: suspend () -> T,
    ): T = (sourceRepository as? StandardDownloadVerificationScope)
        ?.withVerificationContext(song, operationGeneration, block)
        ?: block()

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
                        authorityScope = descriptor.authorityScope,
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
    authorityGeneration: StandardDownloadAuthorityGeneration? = null,
    isAuthorityCurrent: (StandardDownloadAuthorityGeneration) -> Boolean = { false },
    admit: suspend (Collection<Song>, AudioQuality) -> ManagedDownloadBatchResult,
): ManagedDownloadBatchResult {
    val selected = songs.distinctBy(Song::id)
    if (selected.isEmpty()) return ManagedDownloadBatchResult(0, 0, 0, 0, 0, 0)
    val verified = buildList {
        for (song in selected) {
            val admission = admissionRepository.verify(song, quality)
            if (admission is StandardDownloadQualityAdmission.Authorized) {
                add(song to admission)
            }
        }
    }
    val authorized = verified.mapNotNull { (song, admission) ->
        if (admission.authorityScope == DownloadSourceAuthorityScope.PublicSource ||
            authorityGeneration?.let(isAuthorityCurrent) == true
        ) song else null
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
