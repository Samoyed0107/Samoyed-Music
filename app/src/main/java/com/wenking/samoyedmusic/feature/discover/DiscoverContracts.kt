package com.wenking.samoyedmusic.feature.discover

import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.library.components.CollectionCapabilities
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionPolicy
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionPolicies

const val RECOGNITION_DEMO_DISCLOSURE = "演示模式"
const val RECOGNITION_ORB_START_DESCRIPTION = "开始听歌识曲"

sealed interface DiscoverTarget {
    data class Song(val songId: String) : DiscoverTarget
    data class Playlist(val playlistId: String) : DiscoverTarget
    data class Album(val albumId: String) : DiscoverTarget
    data object PlaylistRecommendations : DiscoverTarget
    data object AlbumRecommendations : DiscoverTarget
    data object NewSongRecommendations : DiscoverTarget
    data object None : DiscoverTarget
}

enum class DiscoverMoreEntry(
    val label: String,
    val subtitle: String,
) {
    Daily("每日推荐", "每日更新，为你精选歌曲"),
    Ranking("排行榜", "发现正在流行的好音乐"),
    PlaylistRecommendation("歌单推荐", "按此刻心情挑选一张歌单"),
}

enum class DiscoverCollectionKind {
    Daily,
    Ranking,
    NewSongs,
}

enum class DiscoverHeaderAction(val label: String) {
    PlayAll("播放全部"),
}

fun discoverHeaderActions(kind: DiscoverCollectionKind): List<DiscoverHeaderAction> =
    when (kind) {
        DiscoverCollectionKind.Daily,
        DiscoverCollectionKind.Ranking,
        DiscoverCollectionKind.NewSongs,
        -> listOf(DiscoverHeaderAction.PlayAll)
    }

data class DiscoverReadOnlyCollection(
    val id: String,
    val kind: DiscoverCollectionKind,
    val title: String,
    val subtitle: String,
    val songs: List<Song>,
    val capabilities: CollectionCapabilities = CollectionCapabilities.ReadOnly,
    val selectionPolicy: CollectionSelectionActionPolicy = CollectionSelectionPolicies.readOnlyDetail,
) {
    init {
        require(id.isNotBlank())
        require(!capabilities.canSearch && !capabilities.canSort)
        require(!capabilities.canRemoveFromSource && !capabilities.canReorderSource)
    }
}

enum class RankingSource(
    val sourceId: String,
    val label: String,
    val subtitle: String,
) {
    Rising("rising", "飙升榜", "热度上升最快"),
    Hot("hot", "热歌榜", "全站热门歌曲"),
    New("new", "新歌榜", "近期发行新歌"),
}

data class RankingSourceSelection(
    val selected: RankingSource = RankingSource.Rising,
) {
    fun select(source: RankingSource): RankingSourceSelection = copy(selected = source)
}

data class RecognitionMatch(
    val song: Song,
    val artistRef: ArtistRef?,
)

sealed interface RecognitionUiState {
    data object Idle : RecognitionUiState
    data object Listening : RecognitionUiState
    data object Matching : RecognitionUiState
    data class Matched(val result: RecognitionMatch) : RecognitionUiState
    data object NoMatch : RecognitionUiState
    data class Error(val message: String) : RecognitionUiState
    data object PermissionRelated : RecognitionUiState
}

sealed interface RecognitionEvent {
    data object Start : RecognitionEvent
    data object ListeningComplete : RecognitionEvent
    data class MatchFound(val result: RecognitionMatch) : RecognitionEvent
    data object MatchNotFound : RecognitionEvent
    data class Failed(val message: String = "服务暂时不可用，请稍后再试") : RecognitionEvent
    data object PermissionUnavailable : RecognitionEvent
    data object Reset : RecognitionEvent
}

fun reduceRecognitionState(
    state: RecognitionUiState,
    event: RecognitionEvent,
): RecognitionUiState = when (event) {
    RecognitionEvent.Reset -> RecognitionUiState.Idle
    RecognitionEvent.PermissionUnavailable -> RecognitionUiState.PermissionRelated
    is RecognitionEvent.Failed -> RecognitionUiState.Error(event.message)
    RecognitionEvent.Start -> when (state) {
        RecognitionUiState.Idle,
        RecognitionUiState.NoMatch,
        is RecognitionUiState.Error,
        RecognitionUiState.PermissionRelated,
        is RecognitionUiState.Matched,
        -> RecognitionUiState.Listening

        else -> state
    }
    RecognitionEvent.ListeningComplete -> if (state == RecognitionUiState.Listening) {
        RecognitionUiState.Matching
    } else {
        state
    }
    is RecognitionEvent.MatchFound -> if (state == RecognitionUiState.Matching) {
        RecognitionUiState.Matched(event.result)
    } else {
        state
    }
    RecognitionEvent.MatchNotFound -> if (state == RecognitionUiState.Matching) {
        RecognitionUiState.NoMatch
    } else {
        state
    }
}

fun deterministicRecognitionAdvance(
    state: RecognitionUiState,
    match: RecognitionMatch,
): RecognitionEvent? = when (state) {
    RecognitionUiState.Listening -> RecognitionEvent.ListeningComplete
    RecognitionUiState.Matching -> RecognitionEvent.MatchFound(match)
    else -> null
}

fun dailyRecommendationCollection(): DiscoverReadOnlyCollection = DiscoverReadOnlyCollection(
    id = "daily-recommendation",
    kind = DiscoverCollectionKind.Daily,
    title = "每日推荐",
    subtitle = "为你量身定制的每日歌曲 · 每日更新",
    songs = FakeDiscoverData.dailyRecommendationSongs,
)

fun rankingCollection(source: RankingSource): DiscoverReadOnlyCollection = DiscoverReadOnlyCollection(
    id = "ranking-${source.sourceId}",
    kind = DiscoverCollectionKind.Ranking,
    title = source.label,
    subtitle = source.subtitle,
    songs = FakeDiscoverData.rankingSongsBySource.getValue(source),
)

fun newSongRecommendationCollection(): DiscoverReadOnlyCollection = DiscoverReadOnlyCollection(
    id = "discover-new-song-recommendations",
    kind = DiscoverCollectionKind.NewSongs,
    title = "新歌推荐",
    subtitle = "精选新歌 · 演示内容",
    songs = FakeDiscoverData.newSongRecommendationSongs,
)
