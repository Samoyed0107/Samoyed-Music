package com.wenking.samoyedmusic.feature.search

data class SearchTextMatch(
    val start: Int,
    val endExclusive: Int,
) {
    init {
        require(start >= 0) { "Match start must not be negative" }
        require(endExclusive > start) { "Match end must follow match start" }
    }
}

fun findSearchTextMatch(
    text: String,
    query: String,
): SearchTextMatch? {
    val normalizedQuery = query.trim()
    if (normalizedQuery.isEmpty()) return null

    val start = text.indexOf(normalizedQuery, ignoreCase = true)
    return if (start >= 0) {
        SearchTextMatch(
            start = start,
            endExclusive = start + normalizedQuery.length,
        )
    } else {
        null
    }
}
