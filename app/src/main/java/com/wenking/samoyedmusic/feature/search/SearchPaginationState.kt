package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.remote.RemoteDataError

internal data class SearchPaginationState(
    val pageSize: Int,
    val loadedCount: Int,
    val providerTotal: Int,
    val nextPage: Int,
    val hasMore: Boolean,
    val loadingMore: Boolean = false,
    val appendError: RemoteDataError? = null,
) {
    init {
        require(pageSize in 1..100)
        require(loadedCount >= 0)
        require(providerTotal >= loadedCount)
        require(nextPage >= 2)
        require(!loadingMore || appendError == null)
    }

    fun beginAppend(): SearchPaginationState = copy(loadingMore = true, appendError = null)

    fun appendFailed(error: RemoteDataError): SearchPaginationState =
        copy(loadingMore = false, appendError = error)

    fun appendSucceeded(
        loadedCount: Int,
        providerTotal: Int,
        completedPage: Int,
        pageHadRows: Boolean,
    ): SearchPaginationState {
        val boundedTotal = maxOf(providerTotal, loadedCount)
        return copy(
            loadedCount = loadedCount,
            providerTotal = boundedTotal,
            nextPage = completedPage + 1,
            hasMore = pageHadRows && loadedCount < boundedTotal && completedPage < 50,
            loadingMore = false,
            appendError = null,
        )
    }

    fun endReached(providerTotal: Int = this.providerTotal): SearchPaginationState = copy(
        providerTotal = maxOf(providerTotal, loadedCount),
        hasMore = false,
        loadingMore = false,
        appendError = null,
    )

    fun contextualOutOfRange(error: RemoteDataError): Boolean {
        if (error !is RemoteDataError.ProviderFailure || error.code != 149) return false
        val requestedOffset = (nextPage - 1L) * pageSize.toLong()
        return requestedOffset >= providerTotal.toLong()
    }

    companion object {
        fun firstPage(
            loadedCount: Int,
            providerTotal: Int,
            pageSize: Int,
        ): SearchPaginationState {
            val boundedTotal = maxOf(providerTotal, loadedCount)
            return SearchPaginationState(
                pageSize = pageSize,
                loadedCount = loadedCount,
                providerTotal = boundedTotal,
                nextPage = 2,
                hasMore = loadedCount > 0 && loadedCount < boundedTotal,
            )
        }
    }
}
