package com.wenking.samoyedmusic.feature.discover

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.discover.remote.defaultKugouDiscoverAlbumRepository
import com.wenking.samoyedmusic.feature.discover.remote.defaultKugouDiscoverNewSongRepository
import com.wenking.samoyedmusic.feature.discover.remote.defaultKugouDiscoverTodayRepository
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

data class DiscoverAlbumProviderItem(
    val id: String,
    val title: String,
    val artist: String?,
    val artistRef: ArtistRef?,
    val artworkUrl: String?,
    val releaseLabel: String?,
    val description: String?,
    val songCount: Int?,
)

data class DiscoverNewSongProviderItem(
    val song: Song,
    val releaseLabel: String?,
)

fun interface DiscoverAlbumRepository {
    suspend fun loadAlbums(): RemoteDataResult<List<DiscoverAlbumProviderItem>>
}

fun interface DiscoverNewSongRepository {
    suspend fun loadNewSongs(): RemoteDataResult<List<DiscoverNewSongProviderItem>>
}

fun interface DiscoverTodayRepository {
    suspend fun loadTodaySongs(): RemoteDataResult<List<Song>>
}

enum class DiscoverLandingProviderSource {
    Album,
    NewSong,
    Today,
}

data class DiscoverLandingProviderContent(
    val albumHero: DiscoverAlbumProviderItem,
    val newSongHero: DiscoverNewSongProviderItem,
    val todaySongs: List<Song>,
)

sealed interface DiscoverLandingProviderState {
    data object Idle : DiscoverLandingProviderState
    data object Loading : DiscoverLandingProviderState
    data class Content(val value: DiscoverLandingProviderContent) : DiscoverLandingProviderState
    data class Empty(val sources: Set<DiscoverLandingProviderSource>) : DiscoverLandingProviderState
    data class Error(
        val source: DiscoverLandingProviderSource,
        val error: RemoteDataError,
    ) : DiscoverLandingProviderState
}

@Stable
class DiscoverLandingProviderStateOwner(
    private val albumRepository: DiscoverAlbumRepository = defaultKugouDiscoverAlbumRepository(),
    private val newSongRepository: DiscoverNewSongRepository = defaultKugouDiscoverNewSongRepository(),
    private val todayRepository: DiscoverTodayRepository = defaultKugouDiscoverTodayRepository(),
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val generation = AtomicLong(0L)

    var state: DiscoverLandingProviderState by mutableStateOf(DiscoverLandingProviderState.Idle)
        private set

    internal var newSongFeed: RemoteDataResult<List<DiscoverNewSongProviderItem>>? by mutableStateOf(null)
        private set

    fun ensureLoaded() {
        if (state != DiscoverLandingProviderState.Idle) return
        startRequest()
    }

    fun retry() {
        if (state !is DiscoverLandingProviderState.Error && state !is DiscoverLandingProviderState.Empty) return
        startRequest()
    }

    fun refresh() {
        startRequest()
    }

    private fun startRequest() {
        val requestGeneration = generation.incrementAndGet()
        state = DiscoverLandingProviderState.Loading
        newSongFeed = null
        (requestScope ?: viewModelScope).launch {
            val results = coroutineScope {
                val album = async { albumRepository.loadAlbums() }
                val newSong = async {
                    val result = newSongRepository.loadNewSongs()
                    if (generation.get() == requestGeneration) newSongFeed = result
                    result
                }
                val today = async { todayRepository.loadTodaySongs() }
                Triple(album.await(), newSong.await(), today.await())
            }
            if (generation.get() != requestGeneration) return@launch
            state = resolveState(results.first, results.second, results.third)
        }
    }

    private fun resolveState(
        album: RemoteDataResult<List<DiscoverAlbumProviderItem>>,
        newSong: RemoteDataResult<List<DiscoverNewSongProviderItem>>,
        today: RemoteDataResult<List<Song>>,
    ): DiscoverLandingProviderState {
        val failures = listOf(
            DiscoverLandingProviderSource.Album to album,
            DiscoverLandingProviderSource.NewSong to newSong,
            DiscoverLandingProviderSource.Today to today,
        )
        failures.forEach { (source, result) ->
            if (result is RemoteDataResult.Failure) {
                return DiscoverLandingProviderState.Error(source, result.error)
            }
        }

        album as RemoteDataResult.Success
        newSong as RemoteDataResult.Success
        today as RemoteDataResult.Success
        val emptySources = buildSet {
            if (album.value.isEmpty()) add(DiscoverLandingProviderSource.Album)
            if (newSong.value.isEmpty()) add(DiscoverLandingProviderSource.NewSong)
            if (today.value.isEmpty()) add(DiscoverLandingProviderSource.Today)
        }
        if (emptySources.isNotEmpty()) return DiscoverLandingProviderState.Empty(emptySources)

        return DiscoverLandingProviderState.Content(
            DiscoverLandingProviderContent(
                albumHero = album.value.first(),
                newSongHero = newSong.value.first(),
                todaySongs = today.value,
            ),
        )
    }
}
