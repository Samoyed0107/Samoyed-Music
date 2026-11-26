package com.wenking.samoyedmusic.feature.search

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SearchResultsVideosBehaviorTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w1200dp-h1600dp")
    fun multipleResultsRenderAsIndependentSixteenNineGridCardsWithRelationAuthorizedArtworkAndRealMetadata() {
        val resultA = result(
            id = "video-a",
            title = "西西里",
            artist = "周杰伦",
            durationMs = 233_000L,
            artworkToken = "raw-search-pic-a",
            relationArtworkUrl = "https://imge.kugou.com/stdmusic/400/video-a.jpg",
        )
        val resultB = result(
            id = "video-b",
            title = "海阔天空",
            artist = "Beyond",
            durationMs = 329_000L,
            artworkToken = "https://imge.kugou.com/stdmusic/400/raw-search-pic-b.jpg",
        )

        render(listOf(resultA, resultB))

        composeRule.onNodeWithText("西西里").assertExists()
        composeRule.onNodeWithText("周杰伦").assertExists()
        composeRule.onNodeWithText("3:53").assertExists()
        composeRule.onNodeWithText("海阔天空").assertExists()
        composeRule.onNodeWithText("Beyond").assertExists()
        composeRule.onNodeWithText("5:29").assertExists()

        val mediaA = composeRule
            .onNodeWithContentDescription("视频封面：西西里", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        val mediaB = composeRule
            .onNodeWithContentDescription("视频封面不可用：海阔天空", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot

        assertEquals(16f / 9f, mediaA.width / mediaA.height, 0.03f)
        assertEquals(16f / 9f, mediaB.width / mediaB.height, 0.03f)
        assertEquals(mediaA.top, mediaB.top, 2f)
        assertTrue("wide layout must place multiple cards in independent grid columns", mediaB.left > mediaA.left)
    }

    @Test
    @Config(qualifiers = "w600dp-h1600dp")
    fun compactLayoutUsesTwoColumnsAndWrapsThirdCardWhileKeepingSixteenNineMedia() {
        val resultA = result("compact-a", "紧凑 A", "歌手 A", 90_000L, null)
        val resultB = result("compact-b", "紧凑 B", "歌手 B", 120_000L, null)
        val resultC = result("compact-c", "紧凑 C", "歌手 C", 150_000L, null)

        render(listOf(resultA, resultB, resultC))

        val mediaA = composeRule
            .onNodeWithContentDescription("视频封面不可用：紧凑 A", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        val mediaB = composeRule
            .onNodeWithContentDescription("视频封面不可用：紧凑 B", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        val mediaC = composeRule
            .onNodeWithContentDescription("视频封面不可用：紧凑 C", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot

        assertEquals(16f / 9f, mediaA.width / mediaA.height, 0.03f)
        assertEquals(16f / 9f, mediaB.width / mediaB.height, 0.03f)
        assertEquals(16f / 9f, mediaC.width / mediaC.height, 0.03f)
        assertEquals(mediaA.top, mediaB.top, 2f)
        assertTrue("compact layout must place the second card in a second column", mediaB.left > mediaA.left)
        assertTrue("compact two-column layout must wrap the third card to a later row", mediaC.top > mediaA.bottom)
    }

    @Test
    fun providerRelativeAndMalformedRelationArtworkUseTruthfulFallback() {
        val relativeResult = result(
            id = "video-relative-artwork",
            title = "相对封面不可用",
            artist = "真实歌手",
            durationMs = 61_000L,
            artworkToken = "https://imge.kugou.com/stdmusic/400/raw-relative.jpg",
            relationArtworkUrl = "cover.jpg",
        )
        val malformedResult = result(
            id = "video-malformed-artwork",
            title = "畸形封面不可用",
            artist = "真实歌手",
            durationMs = 62_000L,
            artworkToken = "https://imge.kugou.com/stdmusic/400/raw-malformed.jpg",
            relationArtworkUrl = "https://",
        )

        render(listOf(relativeResult, malformedResult))

        composeRule
            .onNodeWithContentDescription("视频封面不可用：相对封面不可用", useUnmergedTree = true)
            .assertExists()
        composeRule
            .onNodeWithContentDescription("视频封面不可用：畸形封面不可用", useUnmergedTree = true)
            .assertExists()
        composeRule.onAllNodesWithText("暂无封面", useUnmergedTree = true).assertCountEquals(2)
    }

    @Test
    fun relationArtworkRequiresUsableHttpUrlAndLoadFailureFallsBack() {
        assertEquals(
            "https://imge.kugou.com/stdmusic/400/video.jpg",
            searchVideoArtworkModel(" https://imge.kugou.com/stdmusic/400/video.jpg "),
        )
        assertNull(searchVideoArtworkModel("cover.jpg"))
        assertNull(searchVideoArtworkModel("https://"))
        assertNull(searchVideoArtworkModel("https://[malformed"))
        assertNull(searchVideoArtworkModel(null))
        assertNull(searchVideoArtworkModel("https://imge.kugou.com/stdmusic/400/video.jpg", loadFailed = true))
    }

    @Test
    fun rawSearchArtworkTokenAloneIsNotDisplayAuthority() {
        val result = result(
            id = "raw-only",
            title = "仅原始 Pic",
            artist = "真实歌手",
            durationMs = 63_000L,
            artworkToken = "https://imge.kugou.com/stdmusic/400/raw-only.jpg",
            relationArtworkUrl = null,
        )

        render(listOf(result))

        composeRule
            .onNodeWithContentDescription("视频封面不可用：仅原始 Pic", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText("暂无封面", useUnmergedTree = true).assertExists()
    }

    @Test
    fun clickingEachCardDispatchesTheExactSearchVideoResultAndCanonicalVideoIdentity() {
        val resultA = result("video-a", "视频 A", "歌手 A", 90_000L, null)
        val resultB = result("video-b", "视频 B", "歌手 B", 120_000L, null)
        val clicks = mutableListOf<SearchVideoResult>()

        render(listOf(resultA, resultB), onClick = clicks::add)

        composeRule.onNodeWithText("视频 A").performClick()
        composeRule.onNodeWithText("视频 B").performClick()

        composeRule.runOnIdle {
            assertEquals(2, clicks.size)
            assertSame(resultA, clicks[0])
            assertSame(resultB, clicks[1])
            assertEquals(resultA.video.id, clicks[0].video.id)
            assertEquals(resultB.video.id, clicks[1].video.id)
        }
    }

    private fun render(
        videos: List<SearchVideoResult>,
        onClick: (SearchVideoResult) -> Unit = {},
    ) {
        composeRule.setContent {
            SearchResultsVideos(
                submittedQuery = "test",
                results = SearchVideoResults(totalCount = videos.size, videos = videos),
                onCanonicalVideoClick = onClick,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    private fun result(
        id: String,
        title: String,
        artist: String,
        durationMs: Long,
        artworkToken: String?,
        relationArtworkUrl: String? = null,
    ): SearchVideoResult {
        val videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, id)
        val artistRef = ArtistRef(
            RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, "artist-$id").canonicalId(),
            artist,
        )
        return SearchVideoResult(
            video = Video(
                remoteRef = videoRef,
                title = title,
                durationMs = durationMs,
                artistRefs = listOf(artistRef),
                artistDisplayNames = listOf(artist),
            ),
            relatedSongRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "song-$id"),
            artworkToken = artworkToken,
            searchMvHash = "hash-$id",
            relationArtworkUrl = relationArtworkUrl,
        )
    }
}
