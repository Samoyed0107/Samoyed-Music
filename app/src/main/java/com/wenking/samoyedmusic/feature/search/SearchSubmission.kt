package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.KugouBackendPreferenceState

internal fun submitSearchQuery(
    uiState: SearchUiState,
    historyStateOwner: SearchHistoryStateOwner,
    rawText: String,
    preference: KugouBackendPreferenceState = KugouBackendPreferenceState(),
): Boolean {
    if (!uiState.submitQuery(rawText, preference)) return false

    val submittedQuery = uiState.submittedQuery ?: return false
    historyStateOwner.recordSubmittedQuery(submittedQuery)
    return true
}
