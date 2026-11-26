package com.wenking.samoyedmusic.feature.account.library.presentation

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.playlist.PlaylistDetail
import com.wenking.samoyedmusic.feature.playlist.RemotePlaylistRepository
import com.wenking.samoyedmusic.playback.AudioPlaybackCollectionContext
import com.wenking.samoyedmusic.playback.AudioPlaybackPlaylistContext

sealed interface AccountPlaylistHydrationResult {
    data class Hydrated(
        val presentation: AccountPlaylistPresentation,
        val detail: PlaylistDetail,
    ) : AccountPlaylistHydrationResult

    data object NotHydratableFromCanonicalPlaylist : AccountPlaylistHydrationResult
    data object IdentityMismatch : AccountPlaylistHydrationResult
    data class Failure(val error: RemoteDataError) : AccountPlaylistHydrationResult
}

class AccountPlaylistHydrator(private val remoteRepository: RemotePlaylistRepository) {
    suspend fun hydrate(presentation: AccountPlaylistPresentation): AccountPlaylistHydrationResult {
        val membership = presentation.membership
        val canonical = membership.canonicalPlaylist
            ?: return AccountPlaylistHydrationResult.NotHydratableFromCanonicalPlaylist
        if (canonical.entityKind != RemoteCatalogEntityKind.Playlist) return AccountPlaylistHydrationResult.IdentityMismatch
        val canonicalId = canonical.canonicalId()
        val remoteDetail = when (val result = remoteRepository.loadPlaylist(canonicalId)) {
            is RemoteDataResult.Failure -> return AccountPlaylistHydrationResult.Failure(result.error)
            is RemoteDataResult.Success -> result.value
        }
        if (remoteDetail.id != canonicalId) return AccountPlaylistHydrationResult.IdentityMismatch

        val accountDetail = remoteDetail.copy(
            playlist = remoteDetail.playlist.copy(
                id = canonicalId,
                title = membership.title,
                songCount = membership.trackCount ?: remoteDetail.playlist.songCount,
                description = membership.description,
                origin = PlaylistOrigin.PersonalLibrary,
                writeOwnership = presentation.summary.writeOwnership,
            ),
            creator = membership.creator?.displayName ?: remoteDetail.creator,
            description = membership.description,
            artworkUrl = com.wenking.samoyedmusic.data.remote.kugou.normalizeKugouImageUrl(membership.artworkUrl)
                ?: com.wenking.samoyedmusic.data.remote.kugou.normalizeKugouImageUrl(remoteDetail.artworkUrl),
            creatorId = membership.creator?.providerUserId ?: remoteDetail.creatorId,
            sourceTrackCount = membership.trackCount ?: remoteDetail.sourceTrackCount,
        )
        return AccountPlaylistHydrationResult.Hydrated(presentation, accountDetail)
    }
}

/** Provider-only routes cannot supply a canonical collection context. */
fun AccountPlaylistHydrationResult.playbackCollectionContextOrNull(): AudioPlaybackCollectionContext? {
    val hydrated = this as? AccountPlaylistHydrationResult.Hydrated ?: return null
    val canonical = hydrated.presentation.membership.canonicalPlaylist ?: return null
    if (canonical.entityKind != RemoteCatalogEntityKind.Playlist || hydrated.detail.id != canonical.canonicalId()) return null
    return AudioPlaybackCollectionContext(
        playlist = AudioPlaybackPlaylistContext(
            playlistRef = canonical,
            title = hydrated.detail.title,
            creator = hydrated.detail.creator,
            songCount = hydrated.detail.sourceTrackCount,
            artworkUrl = hydrated.detail.artworkUrl,
        ),
    )
}
