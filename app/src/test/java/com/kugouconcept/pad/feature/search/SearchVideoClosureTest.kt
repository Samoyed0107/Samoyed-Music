package com.kugouconcept.pad.feature.search

import com.kugouconcept.pad.core.navigation.AppDestination
import com.kugouconcept.pad.feature.entitydetail.FakeEntityDetailCatalog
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

        val resultsSource = File("src/main/java/com/kugouconcept/pad/feature/search/SearchResultsVideos.kt").readText()
        val searchSource = File("src/main/java/com/kugouconcept/pad/feature/search/SearchScreen.kt").readText()
        assertTrue(resultsSource.contains("onClick = { onVideoClick(video.id) }"))
        assertTrue(searchSource.contains("onVideoClick = onVideoClick"))
        assertTrue(searchSource.contains("SearchResultCategory.Videos -> SearchResultsVideos("))
    }
}
