package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumDetail
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumSongMember
import com.wenking.samoyedmusic.playback.*

/** Native Album tracks enter the shared queue without manufacturing a canonical Mix Song. */
internal fun liteAlbumPlaybackQueue(detail: LiteAlbumDetail, members: List<LiteAlbumSongMember>): List<PlaybackQueueEntry> =
    members.map { member ->
        val key = "lite-album:${detail.albumId.value}:${member.nativeAudioId}:${member.nativeAlbumAudioId}"
        PlaybackQueueEntry(
            song = null,
            source = PlaybackQueueSource.ProviderNativeRemote,
            sourceContext = PlaybackSourceContext.KugouProviderNativeResolution(
                member.nativeAlbumAudioId.toString(), member.nativeAudioId.toString(),
                detail.albumId.value.toString(), member.hashes.hash128 ?: member.hashes.main, key,
            ),
            remoteBinding = KugouRemoteBinding(
                KugouBackendProvenance.Known(KugouBackend.LITE),
                KugouNativeIdentity(KugouNativeIdentityRole.ALBUM_AUDIO_ID, member.nativeAlbumAudioId.toString()),
            ),
            presentation = PlaybackPresentation(
                title = member.title, artist = member.artist.orEmpty(), album = detail.name,
                artworkUrl = liteAlbumArtworkUrl(detail),
                durationMs = member.durationMs, playbackAccess = PlaybackAccess.Unresolved, artworkSeed = key,
            ),
        )
    }

/** The already identity-checked enclosing album supplies optional display metadata only. */
internal fun liteAlbumArtworkUrl(detail: LiteAlbumDetail): String? =
    com.wenking.samoyedmusic.feature.entitydetail.remote.normalizeKugouArtistArtwork(detail.sizableCover)
        ?: com.wenking.samoyedmusic.feature.entitydetail.remote.normalizeKugouArtistArtwork(detail.cover)
