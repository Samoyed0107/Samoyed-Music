package com.wenking.samoyedmusic.feature.search

import com.wenking.samoyedmusic.core.navigation.AppDestination
import com.wenking.samoyedmusic.feature.entitydetail.FakeEntityDetailCatalog
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchVideoClosureTest {
    @Test
    fun searchVideosAreVisibleCanonicalEntitiesAndCardBodyInvokesRouteCallback() {
        val videos = FakeSearchVideosData.resolve("where i stand")

        assertTrue(videos.isNotEmpty())
        videos.forEach { video ->
            assertNotNull(FakeEntityDetailCatalog.video(video.id))
            assertEquals(
                AppDestination.VideoPlayback,
                AppDestination.fromRoute(AppDestination.VideoPlayback.routeFor(video.id)),
            )
        }

        val resultsSource = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchResultsVideos.kt").readText()
        val searchSource = File("src/main/java/com/wenking/samoyedmusic/feature/search/SearchScreen.kt").readText()
        assertTrue(resultsSource.contains("onClick = { onVideoClick(video.id) }"))
        assertTrue(searchSource.contains("onVideoClick = onVideoClick"))
        assertTrue(searchSource.contains("SearchResultCategory.Videos -> SearchResultsVideos("))
    }
}
