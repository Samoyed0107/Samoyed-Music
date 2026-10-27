package com.wenking.samoyedmusic.feature.favorite

import androidx.compose.runtime.saveable.SaverScope
import com.wenking.samoyedmusic.feature.library.components.CollectionSearchState
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FavoritesOrientationRepairTest {
    @Test
    fun recreationRoundTripKeepsSearchAndSortButDropsDestructiveState() {
        val original = FavoriteSongsCollectionState(
            search = CollectionSearchState(isActive = true, query = "dream"),
            selectedSortOptionId = "song_name",
            selection = CollectionSelectionState(isActive = true, selectedIds = listOf("old-1", "old-2")),
            pendingRemovalIds = listOf("old-1", "old-2"),
        )
        val scope = object : SaverScope {
            override fun canBeSaved(value: Any): Boolean = true
        }

        val saved = with(FavoriteSongsCollectionState.Saver) { with(scope) { save(original) } }
        val restored = requireNotNull(FavoriteSongsCollectionState.Saver.restore(requireNotNull(saved)))

        assertTrue(restored.search.isActive)
        assertEquals("dream", restored.search.query)
        assertEquals("song_name", restored.selectedSortOptionId)
        assertFalse(restored.selection.isActive)
        assertTrue(restored.selection.selectedIds.isEmpty())
        assertTrue(restored.pendingRemovalIds.isEmpty())
    }

    @Test
    fun invalidRestoredSortFallsBackToCanonicalDefault() {
        val restored = requireNotNull(
            FavoriteSongsCollectionState.Saver.restore(listOf("false", "", "stale-sort-id")),
        )

        assertEquals(favoriteSongSortOptions.first().id, restored.selectedSortOptionId)
    }

    @Test
    fun screenUsesSaveableCollectionStateAndSaveableLazyListState() {
        val source = File(
            "src/main/java/com/wenking/samoyedmusic/feature/favorite/FavoritesScreen.kt",
        ).readText()

        assertTrue(source.contains("rememberSaveable(stateSaver = FavoriteSongsCollectionState.Saver)"))
        assertTrue(source.contains("val listState = rememberLazyListState()"))
        assertTrue(source.contains("LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState)"))
    }
}
