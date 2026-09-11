package com.wenking.samoyedmusic.feature.search

internal fun submitSearchQuery(
    uiState: SearchUiState,
    historyStateOwner: SearchHistoryStateOwner,
    rawText: String,
): Boolean {
    if (!uiState.submitQuery(rawText)) return false

    val submittedQuery = uiState.submittedQuery ?: return false
    historyStateOwner.recordSubmittedQuery(submittedQuery)
    return true
}
