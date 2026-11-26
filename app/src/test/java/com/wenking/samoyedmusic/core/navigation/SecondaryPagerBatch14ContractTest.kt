package com.wenking.samoyedmusic.core.navigation

import com.wenking.samoyedmusic.feature.entitydetail.ArtistDetailTab
import com.wenking.samoyedmusic.feature.favorite.AccountPurchasedCategory
import com.wenking.samoyedmusic.feature.localmusic.LocalDownloadSection
import com.wenking.samoyedmusic.feature.localmusic.localMediaCategories
import com.wenking.samoyedmusic.feature.listeningrank.ListeningRankPeriod
import com.wenking.samoyedmusic.feature.profile.ProfileTab
import com.wenking.samoyedmusic.feature.recent.RecentPlaybackCategory
import com.wenking.samoyedmusic.feature.search.visibleSearchResultCategories
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondaryPagerBatch14ContractTest {
    @Test fun userFacingPageCountsMatchCurrentProductContracts() {
        assertEquals(2, AccountPurchasedCategory.entries.size)
        assertEquals(3, localMediaCategories(LocalDownloadSection.Local).size)
        assertEquals(2, localMediaCategories(LocalDownloadSection.Downloaded).size)
        assertEquals(4, RecentPlaybackCategory.entries.size)
        assertEquals(2, ProfileTab.entries.size)
        assertEquals(2, ListeningRankPeriod.entries.size)
        assertEquals(4, visibleSearchResultCategories.size)
        assertEquals(4, ArtistDetailTab.entries.size)
    }

    @Test fun favoritesAndLocalPrimarySegmentsRemainClickOnly() {
        val favorites = source("core/navigation/KcpNavHost.kt")
        val local = source("feature/localmusic/LocalDownloadScreen.kt")
        assertTrue(favorites.contains("onCollectionSelected = { selectedCollection = it }"))
        assertTrue(favorites.contains("state = purchasedPagerState"))
        assertTrue(local.contains("selectedSection = section"))
        assertTrue(local.contains("state = pagerState"))
        assertTrue(local.contains("val activeCategory = availableCategories[pagerState.settledPage]"))
    }

    @Test fun searchRetainsInactiveResultOwnersAndMovesOnlyResultArea() {
        val source = source("feature/search/SearchScreen.kt")
        assertTrue(source.contains("albumStateOwner.acceptSubmittedOperation(submittedOperation)"))
        assertTrue(source.contains("playlistStateOwner.acceptSubmittedOperation(submittedOperation)"))
        assertTrue(source.contains("videoStateOwner.acceptSubmittedOperation(submittedOperation)"))
        assertTrue(source.contains("headerInContent = false"))
        assertTrue(source.contains("state = pagerState"))
    }

    @Test fun artistDefersVideoSearchUntilSettledTabAndPreservesPagination() {
        val source = source("feature/entitydetail/ArtistDetailScreen.kt")
        assertTrue(source.contains("val tab = ArtistDetailTab.entries[pagerState.settledPage]"))
        assertTrue(source.contains("state = pagerState"))
        assertTrue(source.contains("onLoadMore = onLoadMoreSongs"))
        assertTrue(source.contains("onLoadMore = onLoadMoreAlbums"))
        assertTrue(source.contains("catalogRequestedPage = catalogCompletedPage + 1"))
    }

    private fun source(path: String): String = File("src/main/java/com/wenking/samoyedmusic/$path").readText()
}
