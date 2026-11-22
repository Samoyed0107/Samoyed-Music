package com.wenking.samoyedmusic.feature.account.library.presentation

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistCreatorIdentity
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackProviderWriteMetadata

class AccountPlaylistPresentation private constructor(
    val routeRef: AccountPlaylistRouteRef,
    val membership: AccountPlaylistMembership,
    val summary: PlaylistSummary,
) {
    val artworkUrl: String? get() = summary.artworkUrl
    val creator: AccountPlaylistCreatorIdentity? get() = membership.creator

    companion object {
        fun from(accountIdentity: AccountIdentity, membership: AccountPlaylistMembership): AccountPlaylistPresentation {
            val routeRef = AccountPlaylistRouteRef(accountIdentity, membership.providerListId)
            return AccountPlaylistPresentation(
                routeRef = routeRef,
                membership = membership,
                summary = PlaylistSummary(
                    id = routeRef.segment,
                    title = membership.title,
                    songCount = membership.trackCount,
                    description = membership.description,
                    origin = PlaylistOrigin.PersonalLibrary,
                    writeOwnership = membership.relationship.toWriteOwnership(),
                    artworkUrl = com.wenking.samoyedmusic.data.remote.kugou.normalizeKugouImageUrl(membership.artworkUrl),
                ),
            )
        }
    }
}

data class AccountPlaylistTrackPresentation(
    val membership: AccountPlaylistTrackMembership,
    val song: Song?,
    val providerWriteMetadata: AccountPlaylistTrackProviderWriteMetadata? = null,
) {
    init {
        require(song == null || song.id == membership.canonicalSong.canonicalId())
        require(providerWriteMetadata == null || song != null)
    }
}

internal fun AccountPlaylistRelationship.toWriteOwnership(): PlaylistWriteOwnership = when (this) {
    AccountPlaylistRelationship.Owned -> PlaylistWriteOwnership.OwnedWritable
    AccountPlaylistRelationship.Saved -> PlaylistWriteOwnership.ReadOnly
    AccountPlaylistRelationship.Unknown -> PlaylistWriteOwnership.Unknown
}
