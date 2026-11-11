package com.wenking.samoyedmusic.feature.search

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchVideoClosureTest {
    @Test
    fun searchVideosNavigateCanonicalProviderVideoWithRelationContext() {
        assertTrue(SearchResultCategory.Videos in visibleSearchResultCategories)
        assertTrue(SearchResultCategory.Videos in enabledSearchResultCategories)

        val resultsSource = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchResultsVideos.kt").readText()
        val searchSource = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchScreen.kt").readText()
        val navHostSource = File("src/main/java/com/wenking/samoyedmusic/core/navigation/KcpNavHost.kt").readText()

        assertFalse(resultsSource.contains("视频搜索暂未开放"))
        assertFalse(resultsSource.contains("当前版本尚未接入视频搜索服务"))
        assertTrue(resultsSource.contains("未找到相关视频"))
        assertFalse(resultsSource.contains("FakeSearchVideosData"))
        assertTrue(resultsSource.contains("onCanonicalVideoClick: ((SearchVideoResult) -> Unit)?"))
        assertTrue(
            resultsSource.contains("onCanonicalVideoClick(result)") ||
                resultsSource.contains("callback(result)"),
        )
        assertTrue(resultsSource.contains("LazyVerticalGrid"))
        assertTrue(resultsSource.contains("result.relationArtworkUrl"))
        assertFalse(resultsSource.contains("LazyColumn"))
        assertFalse(resultsSource.contains("112.dp"))
        assertFalse(resultsSource.contains("64.dp"))

        assertTrue(searchSource.contains("SearchResultCategory.Videos ->"))
        assertFalse(searchSource.contains("FakeSearchVideosData.resolve"))
        assertTrue(searchSource.contains("SearchVideoStateOwner"))
        assertTrue(searchSource.contains("videoStateOwner.ensureSubmittedOperation(operation)"))
        assertTrue(searchSource.contains("onCanonicalVideoClick: ((SearchVideoResult) -> Unit)? = null"))
        assertTrue(searchSource.contains("onLiteCanonicalVideoClick: ((SearchVideoResult) -> Unit)? = null"))
        assertTrue(searchSource.contains("SearchVideo1ActionMode.LITE_REAL_VIDEO_CANDIDATE"))
        assertTrue(searchSource.contains("videoStateOwner.prepareLiteVideo1ForegroundNavigation(result)"))
        assertTrue(searchSource.contains("onCanonicalVideoClick = routedClick"))
        assertFalse(searchSource.contains("onVideoClick(video.id)"))
        assertTrue(navHostSource.contains("onVideoClick = { navController.navigate(AppDestination.VideoPlayback.routeFor(it)) }"))
        assertTrue(navHostSource.contains("FakeEntityDetailCatalog.video"))
        assertTrue(navHostSource.contains("AppDestination.RemoteVideoGraph.routeFor"))
        assertTrue(navHostSource.contains("AppDestination.RemoteVideoGraph.liteRouteFor"))
        assertTrue(navHostSource.contains("prepareLiteVideo1ForegroundNavigationFromCanonicalRelation"))
        assertTrue(navHostSource.contains("navigateLiteCanonicalMv(verified)"))
        assertTrue(navHostSource.contains("navigateLiteSongRowMv(target)"))
    }
}
