package com.wenking.samoyedmusic.feature.entitydetail

import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumDetail
import com.wenking.samoyedmusic.data.remote.kugou.LiteAlbumSongMember
import com.wenking.samoyedmusic.feature.download.LiteAlbumDownloadCandidate
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPresentationMetadata
import com.wenking.samoyedmusic.feature.download.ProviderNativeAlbumDownloadIdentity

internal fun liteAlbumDownloadCandidate(detail: LiteAlbumDetail, member: LiteAlbumSongMember): LiteAlbumDownloadCandidate? {
    // hash_128 is a tier hint, main is only a candidate. Neither grants Standard download authority.
    val hash = (member.hashes.hash128 ?: member.hashes.main).trim()
    if (!hash.matches(Regex("[0-9a-fA-F]{32}"))) return null
    return LiteAlbumDownloadCandidate(
        ProviderNativeAlbumDownloadIdentity(detail.albumId.value, member.nativeAlbumAudioId, member.nativeAudioId),
        hash,
        ManagedDownloadPresentationMetadata(
            member.title, member.artist?.takeIf(String::isNotBlank) ?: "未知艺人", detail.name, liteAlbumArtworkUrl(detail), member.durationMs,
        ),
    )
}
