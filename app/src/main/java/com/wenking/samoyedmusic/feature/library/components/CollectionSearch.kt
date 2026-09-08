package com.wenking.samoyedmusic.feature.library.components

/** Pure state for an inline, collection-scoped search session. */
data class CollectionSearchState(
    val isActive: Boolean = false,
    val query: String = "",
) {
    fun activate(): CollectionSearchState = copy(isActive = true, query = "")

    fun updateQuery(value: String): CollectionSearchState =
        if (isActive) copy(query = value) else this

    fun cancel(): CollectionSearchState = CollectionSearchState()
}

/** Lightweight projection so collection search is not coupled to one Song model. */
data class CollectionSearchItem<T>(
    val id: String,
    val title: String,
    val artist: String,
    val value: T,
)

data class CollectionSearchResult<T>(
    val item: CollectionSearchItem<T>,
    val titleMatchRanges: List<IntRange>,
    val artistMatchRanges: List<IntRange>,
) {
    val hasTitleMatch: Boolean get() = titleMatchRanges.isNotEmpty()
    val hasArtistMatch: Boolean get() = artistMatchRanges.isNotEmpty()
}

data class CollectionSearchResults<T>(
    val query: String,
    val items: List<CollectionSearchResult<T>>,
) {
    val isExplicitNoResult: Boolean get() = query.isNotBlank() && items.isEmpty()
}

fun <T> filterCollectionSearchItems(
    items: List<CollectionSearchItem<T>>,
    state: CollectionSearchState,
): CollectionSearchResults<T> {
    if (!state.isActive || state.query.isBlank()) {
        return CollectionSearchResults(
            query = if (state.isActive) state.query else "",
            items = items.map { CollectionSearchResult(it, emptyList(), emptyList()) },
        )
    }

    val query = state.query.trim()
    val matches = items.mapNotNull { item ->
        val titleRanges = collectionMatchRanges(item.title, query)
        val artistRanges = collectionMatchRanges(item.artist, query)
        if (titleRanges.isEmpty() && artistRanges.isEmpty()) null
        else CollectionSearchResult(item, titleRanges, artistRanges)
    }
    return CollectionSearchResults(query = query, items = matches)
}

/** Finds deterministic, non-overlapping ranges while preserving original-string indices. */
fun collectionMatchRanges(text: String, query: String): List<IntRange> {
    if (query.isBlank() || text.isEmpty()) return emptyList()
    val needle = query.trim()
    if (needle.isEmpty()) return emptyList()

    val ranges = mutableListOf<IntRange>()
    var fromIndex = 0
    while (fromIndex <= text.length - needle.length) {
        val index = text.indexOf(needle, startIndex = fromIndex, ignoreCase = true)
        if (index < 0) break
        ranges += index until index + needle.length
        fromIndex = index + needle.length
    }
    return ranges
}
