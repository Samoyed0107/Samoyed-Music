package com.wenking.samoyedmusic.feature.search

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Video
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp")
class SearchVideoArtworkVisibilityTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun settledVisibleIdsResumeOnScrollAndReentryWithQualifiedGridKeys() {
        val rows = (1..90).map { id ->
            SearchVideoResult(Video(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video,
                id.toString()), "MV $id", 1000L))
        }
        val visible = CopyOnWriteArrayList<List<String>>()
        val showing = mutableStateOf(true)
        compose.setContent {
            KugouConceptTheme {
                Box(Modifier.fillMaxSize()) {
                    if (showing.value) SearchResultsVideos(
                        submittedQuery = "Q", results = SearchVideoResults(90, rows), onCanonicalVideoClick = null,
                        qualifiedRowKeys = rows.associate { it.video.id to "qualified:${it.video.id}" },
                        onVisibleVideoIdsChanged = { visible += it },
                    )
                }
            }
        }
        compose.waitUntil(5000) { visible.any { rows.first().video.id in it } }
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToIndex(35)
        compose.waitUntil(5000) { visible.any { rows[34].video.id in it } }
        assertTrue(visible.all { it.isNotEmpty() && it.size <= 30 && it.all { id -> rows.any { row -> row.video.id == id } } })
        compose.runOnIdle { showing.value = false }
        compose.waitForIdle()
        visible.clear()
        compose.runOnIdle { showing.value = true }
        compose.onNodeWithText("找到 90 个相关视频").assertExists()
        compose.waitUntil(5000) { visible.isNotEmpty() }
    }
}
