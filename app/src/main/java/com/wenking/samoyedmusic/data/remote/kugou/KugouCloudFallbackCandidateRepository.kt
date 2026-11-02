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
            is CloudReadResult.Failure -> {
                return when (read.failure) {
                    CloudReadFailure.Stale,
                    CloudReadFailure.SessionExpired,
                    -> CloudFallbackCandidateResult.Stale
                    else -> CloudFallbackCandidateResult.Unavailable(read.failure)
                }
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
        val result = if (qualified.isEmpty()) {
            CloudFallbackCandidateResult.NoMatch
        } else {
            val bestStrength = qualified.maxOf(Qualified::strength)
            val best = qualified.filter { it.strength == bestStrength }
            if (best.size != 1) {
                CloudFallbackCandidateResult.Ambiguous
            } else {
                CloudFallbackCandidateResult.Matched(best.single().source)
            }
        }
        return result
    }

    private data class Qualified(
        val strength: Int,
        val source: PlaybackSourceContext.PrivateMusicCloudResolution,
    )

    private data class RemoteEvidence(
        val albumAudioId: String?,
        val audioId: String?,
        val standardHash: String?,
        val title: String?,
        val artist: String?,
        val album: String?,
        val durationMs: Long?,
    ) {
        fun matchStrength(item: CloudProviderItem): Int? {
            val candidateAlbumAudioId = item.albumAudioId.normalizedOpaque()
            val candidateAudioId = item.audioId.normalizedOpaque()
            val candidateStandardHash = item.providerStandardHash.normalizedHash()

            if (albumAudioId != null && candidateAlbumAudioId != null && albumAudioId != candidateAlbumAudioId) return null
            if (audioId != null && candidateAudioId != null && audioId != candidateAudioId) return null

            return when {
                albumAudioId != null && albumAudioId == candidateAlbumAudioId -> 30
                audioId != null && audioId == candidateAudioId -> 20
                standardHash != null && standardHash == candidateStandardHash -> 10
                matchesUniqueMetadataTier(item) -> 5
                else -> null
            }
        }

        private fun matchesUniqueMetadataTier(item: CloudProviderItem): Boolean {
            val remoteTitle = title.normalizedMetadata() ?: return false
            val remoteArtist = artist.normalizedMetadata() ?: return false
            val remoteDurationMs = durationMs?.takeIf { it > 0L } ?: return false
            val candidateDurationMs = item.providerDurationMs?.takeIf { it > 0L } ?: return false
            if (kotlin.math.abs(remoteDurationMs - candidateDurationMs) > METADATA_DURATION_TOLERANCE_MS) return false

            val titleMatches = sequenceOf(
                item.providerTitle,
                item.canonicalSong?.title,
                item.fileName,
            ).mapNotNull(String?::normalizedMetadata)
                .any { it.contains(remoteTitle) }
            if (!titleMatches) return false

            val artistMatches = sequenceOf(
                item.providerArtist,
                item.canonicalSong?.artist,
                item.fileName,
            ).mapNotNull(String?::normalizedMetadata)
                .any { it.contains(remoteArtist) }
            if (!artistMatches) return false

            val remoteAlbum = album.normalizedMetadata()
            val candidateAlbum = (item.providerAlbum ?: item.canonicalSong?.album).normalizedMetadata()
            if (remoteAlbum != null && candidateAlbum != null && remoteAlbum != candidateAlbum) return false
            return true
        }

        companion object {
            private const val METADATA_DURATION_TOLERANCE_MS = 2_000L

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
                val song = entry.song
                return RemoteEvidence(
                    albumAudioId = albumAudioId,
                    audioId = audioId,
                    standardHash = standardHash,
                    title = song?.title,
                    artist = song?.artist,
                    album = song?.album,
                    durationMs = song?.durationMs,
                )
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

private fun String?.normalizedMetadata(): String? =
    this
        ?.lowercase()
        ?.replace(Regex("[\\s\\p{P}\\p{S}]+"), "")
        ?.takeIf(String::isNotEmpty)
