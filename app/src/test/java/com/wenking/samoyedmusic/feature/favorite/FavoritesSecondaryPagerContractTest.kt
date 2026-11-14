package com.wenking.samoyedmusic.feature.favorite

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoritesSecondaryPagerContractTest {
    @Test fun secondaryPagerKeepsAllFiveExistingFavoriteCategories() {
        assertEquals(
            listOf("歌曲", "歌单", "专辑", "歌手", "视频"),
            AccountFavoriteCategory.entries.map { it.title },
        )
        assertEquals(2, AccountPurchasedCategory.entries.size)
    }

    @Test fun relationshipDataSurvivesLazyPagerPageRecomposition() {
        val cache = AccountFavoritesRelationshipCache()
        assertFalse(cache.artistDetailsReady.value)
        assertFalse(cache.mvDetailsReady.value)
        cache.artistDetailsReady.value = true
        cache.mvDetailsReady.value = true
        assertTrue(cache.artistDetailsReady.value)
        assertTrue(cache.mvDetailsReady.value)
        assertFalse(AccountFavoritesRelationshipCache().artistDetailsReady.value)
    }

    @Test fun pageMotionIsRestrictedToFavoriteSecondaryTabs() {
        val source = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()
        assertTrue(source.contains("AccountFavoriteCategoryTabs("))
        assertTrue(source.contains("favoritePagerState.animateScrollToPage("))
        assertTrue(source.contains("HorizontalPager("))
        assertTrue(source.contains("if (selectedCollection == FavoriteCollectionSegment.Purchased)"))
        assertTrue(source.contains("AccountPurchasedCategoryTabs("))
    }
}
