package com.wenking.samoyedmusic.feature.search.remote

internal fun validSearchPageWindow(
    requestedPage: Int,
    requestedPageSize: Int,
    returnedPage: Int,
    returnedPageSize: Int,
    returnedOffset: Int,
    returnedWindowSize: Int,
    providerTotal: Int,
    itemCount: Int,
): Boolean {
    if (requestedPage !in 1..50 || requestedPageSize !in 1..100) return false
    val expectedOffset = try {
        Math.multiplyExact(requestedPage - 1, requestedPageSize)
    } catch (_: ArithmeticException) {
        return false
    }
    if (
        returnedPage != requestedPage ||
        returnedPageSize != requestedPageSize ||
        returnedOffset != expectedOffset ||
        returnedWindowSize != requestedPageSize ||
        providerTotal < 0 ||
        itemCount !in 0..requestedPageSize ||
        providerTotal < returnedOffset + itemCount
    ) return false
    if (itemCount == 0 && returnedOffset < providerTotal) return false
    return true
}

internal fun isContextualSearchEnd(
    requestedPage: Int,
    requestedPageSize: Int,
    providerTotal: Int,
    errorCode: Int?,
): Boolean = requestedPage > 1 &&
    errorCode == 149 &&
    (requestedPage - 1L) * requestedPageSize.toLong() >= providerTotal.toLong()
