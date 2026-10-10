package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.KugouBackendPreferenceState

internal fun submitSearchQuery(
    uiState: SearchUiState,
    historyStateOwner: SearchHistoryStateOwner,
    rawText: String,
    preference: KugouBackendPreferenceState = KugouBackendPreferenceState(),
    songStateOwner: SearchSongStateOwner? = null,
): Boolean {
    val previousOperation = uiState.submittedOperation
    if (!uiState.submitQuery(rawText, preference)) return false

    val submittedOperation = uiState.submittedOperation ?: return false
    val submittedQuery = submittedOperation.query
    // An explicit same-operation IME submit retries Error only. Ordinary ensure/effect
    // calls still deduplicate; a changed or freshly re-accepted operation is ensured
    // synchronously so dispatch does not depend on Compose observing an intermediate key.
    if (submittedOperation == previousOperation) {
        songStateOwner?.retrySubmittedOperation(submittedOperation)
    } else {
        songStateOwner?.ensureSubmittedOperation(submittedOperation)
    }
    historyStateOwner.recordSubmittedQuery(submittedQuery)
    return true
}
