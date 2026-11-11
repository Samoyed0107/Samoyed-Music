package com.wenking.samoyedmusic.feature.playlist.remote

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.*
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import com.wenking.samoyedmusic.feature.playlist.remote.LiteMembershipDiagnosticSink.Stage as stage

/** R13-proven public anonymous Membership; registered/private mode remains separate. */
internal class KugouLitePlaylistMembershipSource(
    private val currentContext: () -> LitePlaylistMembershipWireContext?,
    private val factory: KugouLitePlaylistMembershipRequestFactory = KugouLitePlaylistMembershipRequestFactory(),
    private val http: KugouHttpClient = KugouHttpClient(newKugouLitePlaylistDetailHttpClient()),
    private val parser: KugouPlaylistTracksResponseParser = KugouPlaylistTracksResponseParser(liteAnonymous = true),
    private val anonymousPublic: Boolean = false,
    private val diagnosticSink: LiteMembershipDiagnosticSink = LiteMembershipAttempt.productionSink,
) : LitePlaylistMembershipSource {
    override suspend fun load(target: LitePlaylistDetailTarget): RemoteDataResult<LitePlaylistMembership> =
        loadIncrementally(target, onPartial = {})

    override suspend fun loadIncrementally(
        target: LitePlaylistDetailTarget,
        onPartial: (LitePlaylistMembership) -> Unit,
    ): RemoteDataResult<LitePlaylistMembership> {
        val trace = coroutineContext[LiteMembershipAttempt] ?: LiteMembershipAttempt(sink = diagnosticSink)
        var pageNumber = 0
        fun emit(reason: LiteMembershipDiagnosticSink.Stage, begin: Int? = null,
                 size: Int? = null, total: Int? = null, raw: Int? = null, mapped: Int? = null,
                 code: Int? = null, httpStatus: Int? = null, providerStatus: Int? = null) =
            trace.emit(pageNumber, reason, begin, size, total, raw, mapped, code, httpStatus, providerStatus)
        fun rejected(reason: LiteMembershipDiagnosticSink.Stage): RemoteDataResult<LitePlaylistMembership> {
            emit(reason)
            emit(stage.SOURCE_UNAVAILABLE)
            return invalid()
        }
        val context = if (anonymousPublic) null
            else currentContext() ?: run {
                emit(stage.REQUEST_CONSTRUCTION)
                emit(stage.SOURCE_UNAVAILABLE)
                return failure("LITE_PLAYLIST_MEMBERSHIP_IDENTITY_UNAVAILABLE")
            }
        var beginIndex = 0
        var total: Int? = null
        val songs = ArrayList<Song>()
        val seen = HashSet<String>()
        while (true) {
            if (beginIndex > 10_000) return rejected(stage.INCOMPLETE_PAGE)
            val request = try {
                if (anonymousPublic) factory.createAnonymous(target, beginIndex)
                else factory.create(target, beginIndex, context!!)
            }
                catch (_: IllegalArgumentException) { return rejected(stage.REQUEST_CONSTRUCTION) }
            val response = when (val result = http.execute(request)) {
                is RemoteDataResult.Failure -> {
                    emit(stage.TRANSPORT_FAILURE)
                    emit(when (result.error) {
                        RemoteDataError.Network -> stage.TRANSPORT_NETWORK
                        RemoteDataError.Timeout -> stage.TRANSPORT_TIMEOUT
                        else -> stage.TRANSPORT_OTHER
                    })
                    emit(stage.SOURCE_UNAVAILABLE)
                    return result
                }
                is RemoteDataResult.Success -> result.value
            }
            emit(stage.HTTP_STATUS, begin = beginIndex, httpStatus = response.statusCode)
            if (response.statusCode !in 200..299)
                return RemoteDataResult.Failure(RemoteDataError.ProviderFailure(response.statusCode, null)).also {
                    emit(stage.SOURCE_UNAVAILABLE)
                }
            val parsed = try {
                parser.parse(response.body) { reason, code, raw, mapped, status ->
                    emit(reason, begin = beginIndex, raw = raw, mapped = mapped,
                        code = code, providerStatus = status)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: RuntimeException) {
                emit(stage.SOURCE_EXCEPTION, begin = beginIndex)
                throw error
            }
            val page = when (val result = parsed) {
                is RemoteDataResult.Failure -> {
                    emit(stage.SOURCE_UNAVAILABLE)
                    return result
                }
                is RemoteDataResult.Success -> result.value
            }
            emit(stage.PAGE_PARSED, page.beginIndex, page.pageSize, page.totalCount, page.rawRowCount, page.songs.size)
            if (page.beginIndex != beginIndex || page.pageSize != LITE_PLAYLIST_MEMBERSHIP_PAGE_SIZE)
                return rejected(stage.BEGIN_SIZE_MISMATCH)
            val count = total ?: page.totalCount.also { total = it }
            if (count > 10_100 || count != page.totalCount) return rejected(stage.TOTAL_DRIFT)
            if (page.songs.size > page.rawRowCount) return rejected(stage.RAW_MAPPED_MISMATCH)
            if (page.rawRowCount > count - beginIndex ||
                (count > beginIndex && page.rawRowCount == 0)) return rejected(stage.INCOMPLETE_PAGE)
            for (song in page.songs) {
                val id = RemoteCatalogRef.parseCanonicalId(song.id)
                if (id?.provider != RemoteCatalogProvider.Kugou ||
                    id.entityKind != RemoteCatalogEntityKind.Song) return rejected(stage.INVALID_SONG_ID)
                if (!seen.add(song.id)) return rejected(stage.DUPLICATE_SONG_ID)
                songs.add(song)
            }
            beginIndex += page.rawRowCount
            if (songs.isNotEmpty() || count == 0) {
                onPartial(
                    LitePlaylistMembership(
                        specialId = target.specialId,
                        total = count,
                        songs = songs.toList(),
                        pagesComplete = beginIndex == count,
                    ),
                )
            }
            if (beginIndex == count) break
            if (page.rawRowCount != LITE_PLAYLIST_MEMBERSHIP_PAGE_SIZE) return rejected(stage.INCOMPLETE_PAGE)
            pageNumber++
        }
        if (songs.isEmpty() && total != 0) return rejected(stage.NO_USABLE_IDENTITIES)
        emit(if (songs.isEmpty()) stage.VERIFIED_EMPTY else if (songs.size < (total ?: 0))
            stage.PARTIAL_ROWS_ACCEPTED else stage.SOURCE_ACCEPTED,
            total = total, raw = total, mapped = songs.size)
        return RemoteDataResult.Success(LitePlaylistMembership(target.specialId, total ?: 0, songs, pagesComplete = true))
    }
}

private fun failure(reason: String): RemoteDataResult.Failure =
    RemoteDataResult.Failure(RemoteDataError.Unknown(reason))
private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
