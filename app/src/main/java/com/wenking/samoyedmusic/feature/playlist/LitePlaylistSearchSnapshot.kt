package com.wenking.samoyedmusic.feature.playlist

import com.wenking.samoyedmusic.core.model.PlaylistOrigin
import com.wenking.samoyedmusic.core.model.PlaylistSummary
import com.wenking.samoyedmusic.core.model.PlaylistWriteOwnership
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.data.remote.kugou.LitePlaylistDetailTarget
import com.wenking.samoyedmusic.feature.search.SearchPlaylistResult
import com.wenking.samoyedmusic.feature.account.write.LitePlaylistSourceIdentity

/**
 * Ephemeral evidence of the *clicked* qualified Lite Search4 row.
 * Never saved/restored independently of its originating search operation.
 */
data class LitePlaylistSearchSnapshot(
    val canonicalId: String,
    val nativeSpecialId: Int,
    val qualifiedRowKey: String,
    val operationQuery: String,
    val title: String,
    val description: String?,
    val creator: String?,
    val creatorId: String?,
    val artworkUrl: String?,
    val reportedSongCount: Int?,
    val reportedPlayCount: Long?,
    val sourceBackend: KugouBackend = KugouBackend.LITE,
    val sourceGlobalId: String? = null,
) {
    fun matches(canonicalId: String): Boolean {
        val target = LitePlaylistDetailTarget.fromSearchId(canonicalId)
        return sourceBackend == KugouBackend.LITE &&
            target != null && target.specialId == nativeSpecialId &&
            this.canonicalId == canonicalId && qualifiedRowKey.isNotBlank() &&
            operationQuery.isNotBlank() && title.isNotBlank() &&
            (reportedSongCount == null || reportedSongCount >= 0) &&
            (reportedPlayCount == null || reportedPlayCount >= 0)
    }

    /**
     * Search4 specialid is the public browse target, NOT proven to be the
     * creator's cloud-list listid. Use only the source gid copied from
     * this same selected row for a saved-collection mutation.
     * When gid/creator is missing, keep browsing available but fail closed
     * on write: never guess list_create_listid from specialid.
     */
    fun verifiedSaveSourceOrNull(): LitePlaylistSourceIdentity? {
        if (!matches(canonicalId)) return null
        return verifiedLitePlaylistSourceFromGid(creatorId, sourceGlobalId)
    }

    fun summary(): PlaylistDetail = PlaylistDetail(
        playlist = PlaylistSummary(
            id = canonicalId, title = title, songCount = reportedSongCount,
            description = description, origin = PlaylistOrigin.RemoteCatalog,
            writeOwnership = PlaylistWriteOwnership.ReadOnly,
        ),
        creator = creator, creatorId = creatorId, description = description,
        tags = emptyList(), tracks = emptyList(), downloadCapabilities = emptyList(),
        artworkUrl = artworkUrl, creatorVerified = false,
        sourceTrackCount = 0,
        searchReportedSongCount = reportedSongCount,
    )

    companion object {
        fun fromQualifiedClick(
            result: SearchPlaylistResult,
            qualifiedRowKey: String,
            operationQuery: String,
        ): LitePlaylistSearchSnapshot? {
            val target = LitePlaylistDetailTarget.fromSearchId(result.playlist.id) ?: return null
            val snapshot = LitePlaylistSearchSnapshot(
                canonicalId = result.playlist.id, nativeSpecialId = target.specialId,
                qualifiedRowKey = qualifiedRowKey, operationQuery = operationQuery,
                title = result.playlist.title, description = result.playlist.description,
                creator = result.creator, creatorId = result.creatorId,
                sourceGlobalId = result.sourceGlobalId,
                artworkUrl = result.artworkUrl?.takeIf { it.startsWith("https://") },
                reportedSongCount = result.playlist.songCount,
                reportedPlayCount = result.playCount,
            )
            return snapshot.takeIf { it.matches(result.playlist.id) }
        }
    }
}
