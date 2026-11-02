package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadFailure
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadRepository
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadResult
import com.wenking.samoyedmusic.playback.CloudFallbackCandidateRepository
import com.wenking.samoyedmusic.playback.CloudFallbackCandidateResult
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import com.wenking.samoyedmusic.playback.toCloudPlaybackQueueEntryOrNull

internal class KugouCloudFallbackCandidateRepository(
    private val readRepository: CloudReadRepository,
) : CloudFallbackCandidateRepository {
    override suspend fun find(
        context: AuthenticatedRequestContext,
        entry: PlaybackQueueEntry,
    ): CloudFallbackCandidateResult {
        if (context.sessionNamespace != context.sessionGeneration.namespace) {
            return CloudFallbackCandidateResult.Stale
        }
        val backend = entry.remoteBinding?.provenance?.backendOrNull
            ?: return CloudFallbackCandidateResult.NoMatch
        if (context.sessionNamespace != backend.namespace) return CloudFallbackCandidateResult.NoMatch
        if (entry.source != PlaybackQueueSource.RemoteCatalog && entry.source != PlaybackQueueSource.ProviderNativeRemote) {
            return CloudFallbackCandidateResult.NoMatch
        }

        val snapshot = when (val read = readRepository.load(context)) {
            is CloudReadResult.Success -> read.snapshot
            is CloudReadResult.Failure -> return when (read.failure) {
                CloudReadFailure.Stale,
                CloudReadFailure.SessionExpired,
                -> CloudFallbackCandidateResult.Stale
                else -> CloudFallbackCandidateResult.Unavailable(read.failure)
            }
        }
        if (
            snapshot.accountIdentity != context.accountIdentity ||
            snapshot.sessionGeneration != context.sessionGeneration
        ) {
            return CloudFallbackCandidateResult.Stale
        }

        val evidence = RemoteEvidence.from(entry)
        val qualified = snapshot.orderedItems.mapNotNull { item ->
            if (
                item.membershipId.accountIdentity != context.accountIdentity ||
                item.membershipId.sessionNamespace != context.sessionNamespace
            ) {
                return@mapNotNull null
            }
            val strength = evidence.matchStrength(item) ?: return@mapNotNull null
            val source = item.toCloudPlaybackQueueEntryOrNull()?.sourceContext
                as? PlaybackSourceContext.PrivateMusicCloudResolution
                ?: return@mapNotNull null
            Qualified(strength, source)
        }
        if (qualified.isEmpty()) return CloudFallbackCandidateResult.NoMatch
        val bestStrength = qualified.maxOf(Qualified::strength)
        val best = qualified.filter { it.strength == bestStrength }
        if (best.size != 1) return CloudFallbackCandidateResult.Ambiguous
        return CloudFallbackCandidateResult.Matched(best.single().source)
    }

    private data class Qualified(
        val strength: Int,
        val source: PlaybackSourceContext.PrivateMusicCloudResolution,
    )

    private data class RemoteEvidence(
        val albumAudioId: String?,
        val audioId: String?,
        val standardHash: String?,
    ) {
        fun matchStrength(item: CloudProviderItem): Int? {
            val candidateAlbumAudioId = item.albumAudioId.normalizedOpaque()
            val candidateAudioId = item.audioId.normalizedOpaque()
            val candidateStandardHash = item.providerStandardHash.normalizedHash()

            if (albumAudioId != null && candidateAlbumAudioId != null && albumAudioId != candidateAlbumAudioId) return null
            if (audioId != null && candidateAudioId != null && audioId != candidateAudioId) return null
            if (standardHash != null && candidateStandardHash != null && standardHash != candidateStandardHash) return null

            return when {
                albumAudioId != null && albumAudioId == candidateAlbumAudioId -> 3
                audioId != null && audioId == candidateAudioId -> 2
                standardHash != null && standardHash == candidateStandardHash -> 1
                else -> null
            }
        }

        companion object {
            fun from(entry: PlaybackQueueEntry): RemoteEvidence {
                val providerNative = entry.sourceContext as? PlaybackSourceContext.KugouProviderNativeResolution
                val binding = entry.remoteBinding?.nativeIdentity
                val albumAudioId = providerNative?.providerAlbumAudioId.normalizedOpaque()
                    ?: entry.song?.providerAlbumAudioId.normalizedOpaque()
                    ?: binding?.takeIf { it.role == KugouNativeIdentityRole.ALBUM_AUDIO_ID }?.value.normalizedOpaque()
                val audioId = providerNative?.providerAudioId.normalizedOpaque()
                    ?: entry.song?.providerAudioId.normalizedOpaque()
                    ?: binding?.takeIf { it.role == KugouNativeIdentityRole.AUDIO_ID }?.value.normalizedOpaque()
                val standardHash = if (entry.source == PlaybackQueueSource.RemoteCatalog) {
                    entry.song?.hash.normalizedHash()
                } else {
                    null
                }
                return RemoteEvidence(albumAudioId, audioId, standardHash)
            }
        }
    }
}

private val KugouBackend.namespace: KugouSessionNamespace
    get() = when (this) {
        KugouBackend.STANDARD -> KugouSessionNamespace.STANDARD
        KugouBackend.LITE -> KugouSessionNamespace.LITE
    }

private fun String?.normalizedOpaque(): String? = this?.trim()?.takeIf(String::isNotEmpty)

private fun String?.normalizedHash(): String? =
    this?.trim()?.takeIf { it.matches(Regex("[0-9a-fA-F]{32}")) }?.lowercase()
