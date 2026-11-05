package com.wenking.samoyedmusic.feature.account.write

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRepository
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceRequest
import com.wenking.samoyedmusic.core.remote.RemotePlaybackSourceResult
import com.wenking.samoyedmusic.core.remote.RemoteFavoriteWriteMetadata
import kotlinx.coroutines.CancellationException

/**
 * Eligibility is a read-only preflight, NOT permission to issue a Provider write.
 * Song/MixSongID and base hash must be backed by one qualified remote song row.
 * The actual V7 write remains gated on a complete tuple and fresh account reads.
 */
fun accountPlaylistSourceEvidenceEligible(song: Song): Boolean {
    val ref = RemoteCatalogRef.parseCanonicalId(song.id) ?: return false
    return ref.provider == RemoteCatalogProvider.Kugou &&
        ref.entityKind == RemoteCatalogEntityKind.Song &&
        ref.nativeId.toLongOrNull()?.let { it > 0L } == true &&
        song.title.isNotBlank() &&
        song.hash?.trim()?.matches(Regex("[0-9a-fA-F]{32}")) == true
}

/**
 * Performs an authenticated, read-only rendition/source resolution for an explicit Add
 * intent. It does not open or stream the returned URL, and it never performs a write.
 * The result is request-scoped and must be discarded on auth/session change.
 */
class AccountPlaylistSourceEvidenceResolver(
    private val sourceRepository: RemotePlaybackSourceRepository,
    private val metadataOnlyResolver: suspend (String) -> RemoteFavoriteWriteMetadata? = { null },
) {
    suspend fun resolve(song: Song): AccountWriteSong? {
        if (!accountPlaylistSourceEvidenceEligible(song)) return null
        val ref = RemoteCatalogRef.parseCanonicalId(song.id) ?: return null
        val hash = song.hash?.trim() ?: return null
        // Read-only privilege metadata can exist even if this song is not playable
        // by the current account. Never require a playback URL just to favorite it.
        val metadata = try {
            metadataOnlyResolver(hash)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (metadata != null && metadata.providerHash.equals(hash, ignoreCase = true)) {
            accountResolvedPlaybackWriteSongEvidence(song, metadata)?.let { return it }
        }
        val result = try {
            sourceRepository.resolve(
                RemotePlaybackSourceRequest(
                    catalogRef = ref,
                    fileHash = hash,
                    playbackAccess = song.playbackAccess,
                    requestedQuality = AudioQuality.Standard,
                    albumAudioId = song.providerAlbumAudioId,
                    albumId = song.providerAlbumId,
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        val source = (result as? RemotePlaybackSourceResult.Success)?.source ?: return null
        return try {
            accountResolvedPlaybackWriteSongEvidence(song, source.favoriteWriteMetadata)
        } finally {
            // A preflight never enters Media3. Retire any lease rather than retaining
            // ephemeral playback admission as background state.
            source.guard?.retire()
        }
    }
}
