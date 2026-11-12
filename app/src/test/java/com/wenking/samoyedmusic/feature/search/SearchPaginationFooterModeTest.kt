package com.wenking.samoyedmusic.feature.search

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchPaginationFooterModeTest {

    @Test
    fun rawAppendBlocksImmediatelyBeforeProviderTruthEffectMarksAppending() {
        assertEquals(
            true,
            searchPaginationMetadataPending(
                visibleLoadedCount = 30,
                resultCount = 60,
                appending = false,
            ),
        )
    }

    @Test
    fun metadataAppendDoesNotBlockLoadMoreAfterRepositoryAppendFinishes() {
        val pagination = SearchPaginationState.firstPage(
            loadedCount = 60,
            providerTotal = 480,
            pageSize = 30,
        ).copy(
            nextPage = 3,
            hasMore = true,
            loadingMore = false,
        )

        assertEquals(
            SearchPaginationFooterMode.LoadMore,
            searchPaginationFooterMode(
                pagination = pagination,
                metadataAppending = true,
            ),
        )
    }

    @Test
    fun loadMoreReturnsAfterMetadataAppendSettles() {
        val pagination = SearchPaginationState.firstPage(
            loadedCount = 60,
            providerTotal = 480,
            pageSize = 30,
        ).copy(
            nextPage = 3,
            hasMore = true,
            loadingMore = false,
        )

        assertEquals(
            SearchPaginationFooterMode.LoadMore,
            searchPaginationFooterMode(
                pagination = pagination,
                metadataAppending = false,
            ),
        )
    }

    @Test
    fun repositoryLoadingStillWinsWithoutMetadataAppend() {
        val pagination = SearchPaginationState.firstPage(
            loadedCount = 30,
            providerTotal = 480,
            pageSize = 30,
        ).beginAppend()

        assertEquals(
            SearchPaginationFooterMode.Loading,
            searchPaginationFooterMode(
                pagination = pagination,
                metadataAppending = false,
            ),
        )
    }
}
