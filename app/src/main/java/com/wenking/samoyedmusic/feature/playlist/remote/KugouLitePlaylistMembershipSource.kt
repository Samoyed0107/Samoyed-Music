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
    ): RemoteDataResult<LitePlaylistMembership> =
        loadFrom(target, initial = null, onPartial = onPartial)

    override suspend fun resumeIncrementally(
        target: LitePlaylistDetailTarget,
        partial: LitePlaylistMembership,
        onPartial: (LitePlaylistMembership) -> Unit,
    ): RemoteDataResult<LitePlaylistMembership> =
        loadFrom(target, initial = partial, onPartial = onPartial)

    private suspend fun loadFrom(
        target: LitePlaylistDetailTarget,
        initial: LitePlaylistMembership?,
        onPartial: (LitePlaylistMembership) -> Unit,
    ): RemoteDataResult<LitePlaylistMembership> {
        val trace = coroutineContext[LiteMembershipAttempt] ?: LiteMembershipAttempt(sink = diagnosticSink)
        var pageNumber = initial?.rawRowsLoaded?.div(LITE_PLAYLIST_MEMBERSHIP_PAGE_SIZE) ?: 0
        fun emit(reason: LiteMembershipDiagnosticSink.Stage, begin: Int? = null,
                 size: Int? = null, total: Int? = null, raw: Int? = null, mapped: Int? = null,
                 code: Int? = null, httpStatus: Int? = null, providerStatus: Int? = null) =
            trace.emit(pageNumber, reason, begin, size, total, raw, mapped, code, httpStatus, providerStatus)
        fun rejected(reason: LiteMembershipDiagnosticSink.Stage): RemoteDataResult<LitePlaylistMembership> {
            emit(reason)
            emit(stage.SOURCE_UNAVAILABLE)
            return if (reason == stage.TOTAL_DRIFT) {
                failure("LITE_PLAYLIST_TOTAL_DRIFT")
            } else {
                invalid()
            }
        }
        val context = if (anonymousPublic) null
            else currentContext() ?: run {
                emit(stage.REQUEST_CONSTRUCTION)
                emit(stage.SOURCE_UNAVAILABLE)
                return failure("LITE_PLAYLIST_MEMBERSHIP_IDENTITY_UNAVAILABLE")
            }

        if (initial != null && (
                initial.specialId != target.specialId ||
                    initial.pagesComplete ||
                    initial.rawRowsLoaded <= 0 ||
                    initial.rawRowsLoaded % LITE_PLAYLIST_MEMBERSHIP_PAGE_SIZE != 0 ||
                    initial.rawRowsLoaded >= initial.total ||
                    initial.songs.size > initial.rawRowsLoaded
                )
        ) return rejected(stage.INCOMPLETE_PAGE)

        var beginIndex = initial?.rawRowsLoaded ?: 0
        var total: Int? = initial?.total
        val songs = ArrayList(initial?.songs.orEmpty())
        val seen = initial?.songs.orEmpty().mapTo(HashSet(), Song::id)
        val pageFingerprints = initial?.pageFingerprints?.toMutableSet() ?: hashSetOf()
        while (true) {
            if (beginIndex > 10_000) return rejected(stage.INCOMPLETE_PAGE)
            val request = try {
                if (anonymousPublic) factory.createAnonymous(target, beginIndex)
                else factory.create(target, beginIndex, context!!)
            } catch (_: IllegalArgumentException) {
                return rejected(stage.REQUEST_CONSTRUCTION)
            }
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
            if (response.statusCode !in 200..299) {
                return RemoteDataResult.Failure(
                    RemoteDataError.ProviderFailure(response.statusCode, null),
                ).also { emit(stage.SOURCE_UNAVAILABLE) }
            }
            val parsed = try {
                parser.parse(response.body) { reason, code, raw, mapped, status ->
                    emit(
                        reason,
                        begin = beginIndex,
                        raw = raw,
                        mapped = mapped,
                        code = code,
                        providerStatus = status,
                    )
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
            emit(
                stage.PAGE_PARSED,
                page.beginIndex,
                page.pageSize,
                page.totalCount,
                page.rawRowCount,
                page.songs.size,
            )
            if (page.beginIndex != beginIndex || page.pageSize != LITE_PLAYLIST_MEMBERSHIP_PAGE_SIZE) {
                return rejected(stage.BEGIN_SIZE_MISMATCH)
            }
            if (page.totalCount > 10_100) return rejected(stage.TOTAL_DRIFT)
            val count = when (val previous = total) {
                null -> page.totalCount.also { total = it }
                page.totalCount -> previous
                else -> {
                    val safeGrowth =
                        page.totalCount > previous &&
                            page.totalCount >= beginIndex + page.rawRowCount
                    if (!safeGrowth) return rejected(stage.TOTAL_DRIFT)
                    page.totalCount.also { total = it }
                }
            }
            if (page.songs.size > page.rawRowCount) return rejected(stage.RAW_MAPPED_MISMATCH)
            if (page.rawRowCount > count - beginIndex ||
                (count > beginIndex && page.rawRowCount == 0)
            ) return rejected(stage.INCOMPLETE_PAGE)
            val nextBeginIndex = beginIndex + page.rawRowCount
            if (
                nextBeginIndex < count &&
                page.rawRowCount != LITE_PLAYLIST_MEMBERSHIP_PAGE_SIZE
            ) {
                return rejected(stage.INCOMPLETE_PAGE)
            }
            if (!pageFingerprints.add(page.rawPageFingerprint)) {
                return rejected(stage.INCOMPLETE_PAGE)
            }
            for (song in page.songs) {
                val id = RemoteCatalogRef.parseCanonicalId(song.id)
                if (id?.provider != RemoteCatalogProvider.Kugou ||
                    id.entityKind != RemoteCatalogEntityKind.Song
                ) return rejected(stage.INVALID_SONG_ID)
                if (!seen.add(song.id)) return rejected(stage.DUPLICATE_SONG_ID)
                songs.add(song)
            }
            beginIndex = nextBeginIndex
            onPartial(
                LitePlaylistMembership(
                    specialId = target.specialId,
                    total = count,
                    songs = songs.toList(),
                    pagesComplete = beginIndex == count,
                    rawRowsLoaded = beginIndex,
                    pageFingerprints = pageFingerprints.toSet(),
                ),
            )
            if (beginIndex == count) break
            pageNumber++
        }
        emit(
            if (songs.isEmpty() && total != 0) stage.NO_USABLE_IDENTITIES
            else if (songs.isEmpty()) stage.VERIFIED_EMPTY
            else if (songs.size < (total ?: 0)) stage.PARTIAL_ROWS_ACCEPTED
            else stage.SOURCE_ACCEPTED,
            total = total,
            raw = beginIndex,
            mapped = songs.size,
        )
        return RemoteDataResult.Success(
            LitePlaylistMembership(
                target.specialId,
                total ?: 0,
                songs,
                pagesComplete = true,
                rawRowsLoaded = beginIndex,
                pageFingerprints = pageFingerprints.toSet(),
            ),
        )
    }
}

private fun failure(reason: String): RemoteDataResult.Failure =
    RemoteDataResult.Failure(RemoteDataError.Unknown(reason))
private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
