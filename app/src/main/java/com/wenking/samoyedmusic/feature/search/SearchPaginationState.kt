package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.RemoteDataError

internal enum class SearchPaginationEndReason {
    AllAdvertisedLoaded,
    NoMoreAvailable,
    ClientPageLimit,
}

internal data class SearchPaginationState(
    val pageSize: Int,
    val loadedCount: Int,
    val providerTotal: Int,
    val nextPage: Int,
    val hasMore: Boolean,
    val loadingMore: Boolean = false,
    val appendError: RemoteDataError? = null,
    val endReason: SearchPaginationEndReason? = null,
) {
    init {
        require(pageSize in 1..100)
        require(loadedCount >= 0)
        require(providerTotal >= loadedCount)
        require(nextPage >= 2)
        require(!loadingMore || appendError == null)
    }

    fun beginAppend(): SearchPaginationState =
        copy(loadingMore = true, appendError = null, endReason = null)

    fun appendFailed(error: RemoteDataError): SearchPaginationState =
        copy(loadingMore = false, appendError = error, endReason = null)

    fun appendSucceeded(
        loadedCount: Int,
        providerTotal: Int,
        completedPage: Int,
        pageHadRows: Boolean,
    ): SearchPaginationState {
        val boundedTotal = maxOf(providerTotal, loadedCount)
        val hasMore = pageHadRows && loadedCount < boundedTotal && completedPage < MAX_PAGE
        val reason = if (hasMore) null else when {
            loadedCount >= boundedTotal -> SearchPaginationEndReason.AllAdvertisedLoaded
            completedPage >= MAX_PAGE -> SearchPaginationEndReason.ClientPageLimit
            else -> SearchPaginationEndReason.NoMoreAvailable
        }
        return copy(
            loadedCount = loadedCount,
            providerTotal = boundedTotal,
            nextPage = completedPage + 1,
            hasMore = hasMore,
            loadingMore = false,
            appendError = null,
            endReason = reason,
        )
    }

    fun endReached(providerTotal: Int = this.providerTotal): SearchPaginationState {
        val boundedTotal = maxOf(providerTotal, loadedCount)
        return copy(
            providerTotal = boundedTotal,
            hasMore = false,
            loadingMore = false,
            appendError = null,
            endReason = if (loadedCount >= boundedTotal) {
                SearchPaginationEndReason.AllAdvertisedLoaded
            } else {
                SearchPaginationEndReason.NoMoreAvailable
            },
        )
    }

    fun contextualOutOfRange(error: RemoteDataError): Boolean {
        if (error !is RemoteDataError.ProviderFailure || error.code != 149) return false
        val requestedOffset = (nextPage - 1L) * pageSize.toLong()
        return requestedOffset >= providerTotal.toLong()
    }

    fun terminalReason(): SearchPaginationEndReason = endReason ?: when {
        loadedCount >= providerTotal -> SearchPaginationEndReason.AllAdvertisedLoaded
        nextPage > MAX_PAGE -> SearchPaginationEndReason.ClientPageLimit
        else -> SearchPaginationEndReason.NoMoreAvailable
    }

    companion object {
        private const val MAX_PAGE = 50

        fun firstPage(loadedCount: Int, providerTotal: Int, pageSize: Int): SearchPaginationState {
            val boundedTotal = maxOf(providerTotal, loadedCount)
            val hasMore = loadedCount > 0 && loadedCount < boundedTotal
            return SearchPaginationState(
                pageSize = pageSize,
                loadedCount = loadedCount,
                providerTotal = boundedTotal,
                nextPage = 2,
                hasMore = hasMore,
                endReason = if (hasMore) null else if (loadedCount >= boundedTotal && loadedCount > 0) {
                    SearchPaginationEndReason.AllAdvertisedLoaded
                } else {
                    SearchPaginationEndReason.NoMoreAvailable
                },
            )
        }
    }
}
