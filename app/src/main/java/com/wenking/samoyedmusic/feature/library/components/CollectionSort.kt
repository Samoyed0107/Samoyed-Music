package com.wenking.samoyedmusic.feature.library.components

data class CollectionSortOption<T>(
    val id: String,
    val label: String,
    val comparator: Comparator<T>,
    val availability: CollectionSortAvailability = CollectionSortAvailability.Available,
    val supportingText: String? = null,
) {
    val isSelectable: Boolean
        get() = availability == CollectionSortAvailability.Available
}

enum class CollectionSortAvailability {
    Available,
    FutureUnavailable,
}

enum class SongCollectionSortContext(
    val sourceLabel: String,
    internal val includesArtist: Boolean,
    internal val includesPlayCount: Boolean,
    internal val includesCustom: Boolean,
) {
    Favorites("收藏时间", includesArtist = true, includesPlayCount = true, includesCustom = true),
    Recent("最近播放顺序", includesArtist = true, includesPlayCount = false, includesCustom = false),
    LocalSongs("添加时间", includesArtist = true, includesPlayCount = true, includesCustom = true),
    DownloadSongs("下载时间", includesArtist = true, includesPlayCount = true, includesCustom = true),
    OwnedPlaylist("歌单顺序", includesArtist = true, includesPlayCount = true, includesCustom = true),
    LocalArtistSongs("添加时间", includesArtist = false, includesPlayCount = true, includesCustom = true),
    DownloadArtistSongs("下载时间", includesArtist = false, includesPlayCount = true, includesCustom = true),
    LocalAlbumSongs("添加时间", includesArtist = true, includesPlayCount = true, includesCustom = true),
    DownloadAlbumSongs("下载时间", includesArtist = true, includesPlayCount = true, includesCustom = true),
}

enum class CollectionSortDimension(val optionId: String) {
    SourceOrder("source_order"),
    SongName("song_name"),
    ArtistName("artist_name"),
    PlayCount("play_count"),
    Custom("custom"),
}

data class CollectionSongSortProjection<T>(
    val stableId: (T) -> String,
    val title: (T) -> String,
    val artist: (T) -> String,
    val playCount: ((T) -> Long)? = null,
)

data class CollectionSortSpec<T>(
    val context: SongCollectionSortContext,
    val options: List<CollectionSortOption<T>>,
) {
    init {
        require(options.isNotEmpty()) { "A collection sort specification needs at least one option." }
        require(options.map(CollectionSortOption<T>::id).distinct().size == options.size) {
            "Collection sort option IDs must be unique."
        }
        require(options.first().isSelectable) { "The default collection sort option must be selectable." }
    }

    fun state(preferredOptionId: String? = null): CollectionSortState =
        CollectionSortState.create(options, preferredOptionId)

    fun sort(items: List<T>, state: CollectionSortState): List<T> =
        sortCollectionItems(items, state, options)
}

fun <T> collectionSongSortSpec(
    context: SongCollectionSortContext,
    projection: CollectionSongSortProjection<T>,
): CollectionSortSpec<T> {
    val options = buildList {
        add(
            CollectionSortOption(
                id = CollectionSortDimension.SourceOrder.optionId,
                label = context.sourceLabel,
                comparator = Comparator { _, _ -> 0 },
            ),
        )
        add(
            CollectionSortOption(
                id = CollectionSortDimension.SongName.optionId,
                label = "歌曲名",
                comparator = stableTextComparator(projection.title, projection.artist, projection.stableId),
            ),
        )
        if (context.includesArtist) {
            add(
                CollectionSortOption(
                    id = CollectionSortDimension.ArtistName.optionId,
                    label = "歌手名",
                    comparator = stableTextComparator(projection.artist, projection.title, projection.stableId),
                ),
            )
        }
        val playCount = projection.playCount
        if (context.includesPlayCount && playCount != null) {
            add(
                CollectionSortOption(
                    id = CollectionSortDimension.PlayCount.optionId,
                    label = "播放次数",
                    comparator = Comparator { left, right ->
                        playCount(right).compareTo(playCount(left))
                            .takeUnless { it == 0 }
                            ?: String.CASE_INSENSITIVE_ORDER.compare(projection.title(left), projection.title(right))
                                .takeUnless { it == 0 }
                            ?: String.CASE_INSENSITIVE_ORDER.compare(projection.artist(left), projection.artist(right))
                                .takeUnless { it == 0 }
                            ?: projection.stableId(left).compareTo(projection.stableId(right))
                    },
                ),
            )
        }
        if (context.includesCustom) {
            add(
                CollectionSortOption(
                    id = CollectionSortDimension.Custom.optionId,
                    label = "自定义排序",
                    comparator = Comparator { _, _ -> 0 },
                    availability = CollectionSortAvailability.FutureUnavailable,
                    supportingText = "当前版本暂不支持",
                ),
            )
        }
    }
    return CollectionSortSpec(context, options)
}

private fun <T> stableTextComparator(
    primary: (T) -> String,
    secondary: (T) -> String,
    stableId: (T) -> String,
): Comparator<T> = Comparator { left, right ->
    String.CASE_INSENSITIVE_ORDER.compare(primary(left), primary(right))
        .takeUnless { it == 0 }
        ?: String.CASE_INSENSITIVE_ORDER.compare(secondary(left), secondary(right))
            .takeUnless { it == 0 }
        ?: stableId(left).compareTo(stableId(right))
}

class CollectionSortState private constructor(
    val selectedOptionId: String,
) {
    fun <T> select(
        optionId: String,
        availableOptions: List<CollectionSortOption<T>>,
    ): CollectionSortState = if (availableOptions.any { it.id == optionId && it.isSelectable }) {
        CollectionSortState(selectedOptionId = optionId)
    } else if (availableOptions.any { it.id == selectedOptionId && it.isSelectable }) {
        this
    } else {
        create(availableOptions)
    }

    companion object {
        fun <T> create(
            availableOptions: List<CollectionSortOption<T>>,
            preferredOptionId: String? = null,
        ): CollectionSortState {
            require(availableOptions.isNotEmpty()) { "A collection sort policy needs at least one option." }
            require(availableOptions.map { it.id }.distinct().size == availableOptions.size) {
                "Collection sort option IDs must be unique."
            }
            val selectableOptions = availableOptions.filter(CollectionSortOption<T>::isSelectable)
            require(selectableOptions.isNotEmpty()) { "A collection sort policy needs a selectable option." }
            val selected = selectableOptions.firstOrNull { it.id == preferredOptionId }
                ?: selectableOptions.first()
            return CollectionSortState(selected.id)
        }
    }
}

fun <T> sortCollectionItems(
    items: List<T>,
    state: CollectionSortState,
    availableOptions: List<CollectionSortOption<T>>,
): List<T> {
    val option = availableOptions.firstOrNull { it.id == state.selectedOptionId && it.isSelectable }
        ?: return items.toList()
    return items.sortedWith(option.comparator)
}

enum class CollectionPickerPresentation {
    AnchoredPopover,
    MediumModal,
    CompactBottomSheet,
}

fun collectionPickerPresentation(windowWidthDp: Int): CollectionPickerPresentation = when {
    windowWidthDp >= 600 -> CollectionPickerPresentation.AnchoredPopover
    else -> CollectionPickerPresentation.CompactBottomSheet
}

fun collectionAdaptiveSurfacePresentation(windowWidthDp: Int): CollectionPickerPresentation = when {
    windowWidthDp >= 720 -> CollectionPickerPresentation.AnchoredPopover
    windowWidthDp >= 600 -> CollectionPickerPresentation.MediumModal
    else -> CollectionPickerPresentation.CompactBottomSheet
}
