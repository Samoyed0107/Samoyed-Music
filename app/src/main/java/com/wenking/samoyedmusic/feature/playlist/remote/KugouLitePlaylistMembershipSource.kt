package com.wenking.samoyedmusic.feature.playlist.remote

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.*

/** R13-proven public anonymous Membership; registered/private mode remains separate. */
internal class KugouLitePlaylistMembershipSource(
    private val currentContext: () -> LitePlaylistMembershipWireContext?,
    private val factory: KugouLitePlaylistMembershipRequestFactory = KugouLitePlaylistMembershipRequestFactory(),
    private val http: KugouHttpClient = KugouHttpClient(newKugouLitePlaylistDetailHttpClient()),
    private val parser: KugouPlaylistTracksResponseParser = KugouPlaylistTracksResponseParser(liteAnonymous = true),
    private val anonymousPublic: Boolean = false,
) : LitePlaylistMembershipSource {
    override suspend fun load(target: LitePlaylistDetailTarget): RemoteDataResult<LitePlaylistMembership> {
        val context = if (anonymousPublic) null
            else currentContext() ?: return failure("LITE_PLAYLIST_MEMBERSHIP_IDENTITY_UNAVAILABLE")
        var beginIndex = 0
        var total: Int? = null
        val songs = ArrayList<Song>()
        val seen = HashSet<String>()
        while (true) {
            if (beginIndex > 10_000) return invalid()
            val request = try {
                if (anonymousPublic) factory.createAnonymous(target, beginIndex)
                else factory.create(target, beginIndex, context!!)
            }
                catch (_: IllegalArgumentException) { return invalid() }
            val response = when (val result = http.execute(request)) {
                is RemoteDataResult.Failure -> return result
                is RemoteDataResult.Success -> result.value
            }
            if (response.statusCode !in 200..299)
                return RemoteDataResult.Failure(RemoteDataError.ProviderFailure(response.statusCode, null))
            val page = when (val result = parser.parse(response.body)) {
                is RemoteDataResult.Failure -> return result
                is RemoteDataResult.Success -> result.value
            }
            if (page.beginIndex != beginIndex || page.pageSize != LITE_PLAYLIST_MEMBERSHIP_PAGE_SIZE)
                return invalid()
            val count = total ?: page.totalCount.also { total = it }
            if (count > 10_100 || count != page.totalCount ||
                page.rawRowCount != page.songs.size || page.rawRowCount > count - beginIndex ||
                (count > beginIndex && page.rawRowCount == 0)) return invalid()
            for (song in page.songs) {
                val id = RemoteCatalogRef.parseCanonicalId(song.id)
                if (id?.provider != RemoteCatalogProvider.Kugou ||
                    id.entityKind != RemoteCatalogEntityKind.Song || !seen.add(song.id))
                    return invalid()
                songs.add(song)
            }
            beginIndex += page.rawRowCount
            if (beginIndex == count) break
            if (page.rawRowCount != LITE_PLAYLIST_MEMBERSHIP_PAGE_SIZE) return invalid()
        }
        return RemoteDataResult.Success(LitePlaylistMembership(target.specialId, total ?: 0, songs))
    }
}

private fun failure(reason: String): RemoteDataResult.Failure =
    RemoteDataResult.Failure(RemoteDataError.Unknown(reason))
private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
