package com.wenking.samoyedmusic.feature.entitydetail

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

sealed interface RemoteArtistState {
    val canonicalArtistId: String?

    data object Idle : RemoteArtistState {
        override val canonicalArtistId: String? = null
    }

    data class Loading(override val canonicalArtistId: String) : RemoteArtistState

    data class Content(
        override val canonicalArtistId: String,
        val artist: ArtistDetail,
        val songTotal: Int,
        val songRawLoaded: Int,
        val songsHasMore: Boolean,
        val songNextPage: Int,
        val songsLoadingMore: Boolean = false,
        val songLoadMoreError: RemoteDataError? = null,
        val albumTotal: Int,
        val albumRawLoaded: Int,
        val albumsHasMore: Boolean,
        val albumNextPage: Int,
        val albumsLoadingMore: Boolean = false,
        val albumLoadMoreError: RemoteDataError? = null,
    ) : RemoteArtistState

    data class Empty(override val canonicalArtistId: String) : RemoteArtistState

    data class Error(
        override val canonicalArtistId: String,
        val error: RemoteDataError,
    ) : RemoteArtistState
}

sealed interface ArtistPlayAllStatus {
    data object Idle : ArtistPlayAllStatus
    data object Preparing : ArtistPlayAllStatus
    data class Error(val error: RemoteDataError) : ArtistPlayAllStatus
}

data class ArtistPlayAllReady(
    val token: Long,
    val canonicalArtistId: String,
    val songs: List<Song>,
)

@Stable
class RemoteArtistStateOwner(
    private val repository: RemoteArtistRepository = defaultRemoteArtistRepository(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val generation = AtomicLong(0L)
    private val readyToken = AtomicLong(0L)
    private val playAllAttempt = AtomicLong(0L)
    private val acceptedSongPageFingerprints = linkedSetOf<String>()
    private val acceptedAlbumPageFingerprints = linkedSetOf<String>()
    private var playAllJob: Job? = null

    var state: RemoteArtistState by mutableStateOf(RemoteArtistState.Idle)
        private set

    var playAllStatus: ArtistPlayAllStatus by mutableStateOf(ArtistPlayAllStatus.Idle)
        private set

    var playAllReady: ArtistPlayAllReady? by mutableStateOf(null)
        private set

    fun ensureArtist(canonicalArtistId: String) {
        if (state.canonicalArtistId == canonicalArtistId) return
        startInitialRequest(canonicalArtistId)
    }

    fun retry(canonicalArtistId: String) {
        val current = state
        if (current !is RemoteArtistState.Error || current.canonicalArtistId != canonicalArtistId) return
        startInitialRequest(canonicalArtistId)
    }

    fun loadMoreSongs(canonicalArtistId: String) {
        val current = state as? RemoteArtistState.Content ?: return
        if (current.canonicalArtistId != canonicalArtistId || !current.songsHasMore || current.songsLoadingMore) return
        if (playAllStatus is ArtistPlayAllStatus.Preparing) return
        val requestGeneration = generation.get()
        val requestedPage = current.songNextPage
        state = current.copy(songsLoadingMore = true, songLoadMoreError = null)
        scope().launch {
            val result = repository.loadSongsPage(canonicalArtistId, requestedPage)
            if (!isCurrent(requestGeneration, canonicalArtistId)) return@launch
            val latest = state as? RemoteArtistState.Content ?: return@launch
            if (latest.songNextPage != requestedPage || !latest.songsLoadingMore) return@launch
            state = when (result) {
                is RemoteDataResult.Failure -> latest.copy(songsLoadingMore = false, songLoadMoreError = result.error)
                is RemoteDataResult.Success -> mergeSongPage(latest, result.value)
            }
        }
    }

    fun loadMoreAlbums(canonicalArtistId: String) {
        val current = state as? RemoteArtistState.Content ?: return
        if (current.canonicalArtistId != canonicalArtistId || !current.albumsHasMore || current.albumsLoadingMore) return
        val requestGeneration = generation.get()
        val requestedPage = current.albumNextPage
        state = current.copy(albumsLoadingMore = true, albumLoadMoreError = null)
        scope().launch {
            val result = repository.loadAlbumsPage(canonicalArtistId, requestedPage)
            if (!isCurrent(requestGeneration, canonicalArtistId)) return@launch
            val latest = state as? RemoteArtistState.Content ?: return@launch
            if (latest.albumNextPage != requestedPage || !latest.albumsLoadingMore) return@launch
            state = when (result) {
                is RemoteDataResult.Failure -> latest.copy(albumsLoadingMore = false, albumLoadMoreError = result.error)
                is RemoteDataResult.Success -> mergeAlbumPage(latest, result.value)
            }
        }
    }

    fun requestPlayAll(canonicalArtistId: String) {
        val current = state as? RemoteArtistState.Content ?: return
        if (current.canonicalArtistId != canonicalArtistId || current.songTotal <= 0) return
        if (current.songsLoadingMore || playAllStatus is ArtistPlayAllStatus.Preparing) return
        val requestAttempt = playAllAttempt.incrementAndGet()
        playAllJob?.cancel()
        playAllJob = null
        playAllReady = null
        if (!current.songsHasMore) {
            playAllStatus = ArtistPlayAllStatus.Idle
            publishPlayAllReady(current.canonicalArtistId, current.artist.songs)
            return
        }

        val requestGeneration = generation.get()
        playAllStatus = ArtistPlayAllStatus.Preparing
        val seenFingerprints = acceptedSongPageFingerprints.toMutableSet()
        playAllJob = scope().launch {
            var page = current.songNextPage
            var rawLoaded = current.songRawLoaded
            val total = current.songTotal
            val songs = current.artist.songs.toMutableList()
            while (rawLoaded < total) {
                when (val result = repository.loadSongsPage(canonicalArtistId, page)) {
                    is RemoteDataResult.Failure -> {
                        if (isCurrentPlayAll(requestGeneration, canonicalArtistId, requestAttempt)) {
                            playAllStatus = ArtistPlayAllStatus.Error(result.error)
                        }
                        return@launch
                    }
                    is RemoteDataResult.Success -> {
                        if (!isCurrentPlayAll(requestGeneration, canonicalArtistId, requestAttempt)) return@launch
                        val value = result.value
                        if (
                            value.page != page ||
                            value.totalCount != total ||
                            value.rawRowCount <= 0 ||
                            rawLoaded + value.rawRowCount > total ||
                            value.rawPageFingerprint.isBlank()
                        ) {
                            playAllStatus = ArtistPlayAllStatus.Error(RemoteDataError.InvalidResponse)
                            return@launch
                        }
                        if (value.rawPageFingerprint in seenFingerprints) {
                            playAllStatus = ArtistPlayAllStatus.Error(RemoteDataError.InvalidResponse)
                            return@launch
                        }
                        seenFingerprints += value.rawPageFingerprint
                        songs += value.songs
                        rawLoaded += value.rawRowCount
                        page++
                    }
                }
            }
            if (!isCurrentPlayAll(requestGeneration, canonicalArtistId, requestAttempt)) return@launch
            val latest = state as? RemoteArtistState.Content ?: return@launch
            if (latest.canonicalArtistId != canonicalArtistId) return@launch
            acceptedSongPageFingerprints.clear()
            acceptedSongPageFingerprints.addAll(seenFingerprints)
            state = latest.copy(
                artist = latest.artist.copy(songs = songs),
                songRawLoaded = rawLoaded,
                songsHasMore = false,
                songNextPage = page,
                songsLoadingMore = false,
                songLoadMoreError = null,
            )
            playAllStatus = ArtistPlayAllStatus.Idle
            publishPlayAllReady(canonicalArtistId, songs)
        }
    }

    fun cancelPlayAllForPresentationExit() {
        invalidatePlayAllAttempt()
    }

    fun consumePlayAllReady(token: Long) {
        if (playAllReady?.token == token) playAllReady = null
    }

    private fun startInitialRequest(canonicalArtistId: String) {
        val requestGeneration = generation.incrementAndGet()
        invalidatePlayAllAttempt()
        acceptedSongPageFingerprints.clear()
        acceptedAlbumPageFingerprints.clear()
        state = RemoteArtistState.Loading(canonicalArtistId)
        scope().launch {
            val result = repository.loadInitialArtist(canonicalArtistId)
            if (!isCurrent(requestGeneration, canonicalArtistId)) return@launch
            state = when (result) {
                is RemoteDataResult.Failure -> RemoteArtistState.Error(canonicalArtistId, result.error)
                is RemoteDataResult.Success -> when (val value = result.value) {
                    RemoteArtistInitialLoad.Empty -> RemoteArtistState.Empty(canonicalArtistId)
                    is RemoteArtistInitialLoad.Content -> {
                        if (value.songRawLoaded > 0) acceptedSongPageFingerprints += value.songRawPageFingerprint
                        if (value.albumRawLoaded > 0) acceptedAlbumPageFingerprints += value.albumRawPageFingerprint
                        RemoteArtistState.Content(
                            canonicalArtistId = canonicalArtistId,
                            artist = value.artist,
                            songTotal = value.songTotal,
                            songRawLoaded = value.songRawLoaded,
                            songsHasMore = value.songRawLoaded < value.songTotal,
                            songNextPage = 2,
                            albumTotal = value.albumTotal,
                            albumRawLoaded = value.albumRawLoaded,
                            albumsHasMore = value.albumRawLoaded < value.albumTotal,
                            albumNextPage = 2,
                        )
                    }
                }
            }
        }
    }

    private fun mergeSongPage(current: RemoteArtistState.Content, page: RemoteArtistSongPage): RemoteArtistState.Content {
        if (
            page.page != current.songNextPage ||
            page.totalCount != current.songTotal ||
            page.rawRowCount <= 0 ||
            page.rawPageFingerprint.isBlank()
        ) {
            return current.copy(songsLoadingMore = false, songLoadMoreError = RemoteDataError.InvalidResponse)
        }
        val nextRaw = current.songRawLoaded + page.rawRowCount
        if (nextRaw > current.songTotal) {
            return current.copy(songsLoadingMore = false, songLoadMoreError = RemoteDataError.InvalidResponse)
        }
        if (page.rawPageFingerprint in acceptedSongPageFingerprints) {
            return current.copy(songsLoadingMore = false, songLoadMoreError = RemoteDataError.InvalidResponse)
        }
        acceptedSongPageFingerprints += page.rawPageFingerprint
        return current.copy(
            artist = current.artist.copy(songs = current.artist.songs + page.songs),
            songRawLoaded = nextRaw,
            songsHasMore = nextRaw < current.songTotal,
            songNextPage = current.songNextPage + 1,
            songsLoadingMore = false,
            songLoadMoreError = null,
        )
    }

    private fun mergeAlbumPage(current: RemoteArtistState.Content, page: RemoteArtistAlbumPage): RemoteArtistState.Content {
        if (
            page.page != current.albumNextPage ||
            page.totalCount != current.albumTotal ||
            page.rawRowCount <= 0 ||
            page.rawPageFingerprint.isBlank()
        ) {
            return current.copy(albumsLoadingMore = false, albumLoadMoreError = RemoteDataError.InvalidResponse)
        }
        val nextRaw = current.albumRawLoaded + page.rawRowCount
        if (nextRaw > current.albumTotal) {
            return current.copy(albumsLoadingMore = false, albumLoadMoreError = RemoteDataError.InvalidResponse)
        }
        if (page.rawPageFingerprint in acceptedAlbumPageFingerprints) {
            return current.copy(albumsLoadingMore = false, albumLoadMoreError = RemoteDataError.InvalidResponse)
        }
        acceptedAlbumPageFingerprints += page.rawPageFingerprint
        return current.copy(
            artist = current.artist.copy(albums = current.artist.albums + page.albums),
            albumRawLoaded = nextRaw,
            albumsHasMore = nextRaw < current.albumTotal,
            albumNextPage = current.albumNextPage + 1,
            albumsLoadingMore = false,
            albumLoadMoreError = null,
        )
    }

    private fun publishPlayAllReady(canonicalArtistId: String, songs: List<Song>) {
        playAllReady = ArtistPlayAllReady(readyToken.incrementAndGet(), canonicalArtistId, songs.toList())
    }

    private fun isCurrent(requestGeneration: Long, canonicalArtistId: String): Boolean =
        generation.get() == requestGeneration && state.canonicalArtistId == canonicalArtistId

    private fun isCurrentPlayAll(
        requestGeneration: Long,
        canonicalArtistId: String,
        requestAttempt: Long,
    ): Boolean = isCurrent(requestGeneration, canonicalArtistId) && playAllAttempt.get() == requestAttempt

    private fun invalidatePlayAllAttempt() {
        playAllAttempt.incrementAndGet()
        playAllJob?.cancel()
        playAllJob = null
        playAllReady = null
        playAllStatus = ArtistPlayAllStatus.Idle
    }

    private fun scope(): CoroutineScope = requestScope ?: viewModelScope
}
