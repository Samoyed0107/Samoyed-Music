package com.wenking.samoyedmusic.feature.search

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchVideoClosureTest {
    @Test
    fun searchVideosRemainVisibleAndSelectable_butExposeOnlyTruthfulUnavailableState() {
        assertTrue(SearchResultCategory.Videos in visibleSearchResultCategories)
        assertTrue(SearchResultCategory.Videos in enabledSearchResultCategories)

        val resultsSource = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchResultsVideos.kt").readText()
        val searchSource = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchScreen.kt").readText()

        assertTrue(resultsSource.contains("视频搜索暂未开放"))
        assertTrue(resultsSource.contains("当前版本尚未接入视频搜索服务"))
        assertFalse(resultsSource.contains("未找到相关视频"))
        assertFalse(resultsSource.contains("FakeSearchVideosData"))
        assertFalse(resultsSource.contains("LibraryVideoBrowseRow"))
        assertFalse(resultsSource.contains("onVideoClick"))

        assertTrue(searchSource.contains("SearchResultCategory.Videos -> SearchResultsVideos("))
        assertFalse(searchSource.contains("FakeSearchVideosData.resolve"))
        assertFalse(searchSource.contains("SearchVideoStateOwner"))
        assertFalse(searchSource.contains("SearchVideoRepository"))
    }
}
