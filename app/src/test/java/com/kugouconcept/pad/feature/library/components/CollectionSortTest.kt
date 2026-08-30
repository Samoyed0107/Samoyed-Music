package com.kugouconcept.pad.feature.library.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionSortTest {
    private data class Item(val title: String, val artist: String)

    private val options = listOf(
        CollectionSortOption<Item>("default", "默认", compareBy { 0 }),
        CollectionSortOption("title", "歌曲", compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }),
        CollectionSortOption("artist", "歌手", compareBy(String.CASE_INSENSITIVE_ORDER) { it.artist }),
    )

    @Test
    fun callerSuppliesOptionsAndSelectedOptionDrivesDeterministicSorting() {
        val items = listOf(Item("B", "A"), Item("A", "B"))
        val state = CollectionSortState.create(options).select("title", options)

        assertEquals("title", state.selectedOptionId)
        assertEquals(listOf("A", "B"), sortCollectionItems(items, state, options).map { it.title })
    }

    @Test
    fun unavailableOptionCannotSilentlyBecomeActive() {
        val state = CollectionSortState.create(options, preferredOptionId = "not_available")
        assertEquals("default", state.selectedOptionId)

        val unchanged = state.select("duration", options)
        assertEquals("default", unchanged.selectedOptionId)
    }

    @Test
    fun foundationDoesNotInjectUniversalOrFakeCustomOptions() {
        val recentOptions = options.take(2)
        val localOptions = options + CollectionSortOption("album", "专辑", compareBy { it.title })

        assertEquals(listOf("default", "title"), recentOptions.map { it.id })
        assertEquals(listOf("default", "title", "artist", "album"), localOptions.map { it.id })
        assertFalse((recentOptions + localOptions).any { it.id == "custom" || it.label == "自定义排序" })
    }

    @Test
    fun pickerPresentationIsTabletFirstAndAdaptive() {
        assertEquals(CollectionPickerPresentation.AnchoredPopover, collectionPickerPresentation(1280))
        assertEquals(CollectionPickerPresentation.AnchoredPopover, collectionPickerPresentation(800))
        assertEquals(CollectionPickerPresentation.AnchoredPopover, collectionPickerPresentation(720))
        assertEquals(CollectionPickerPresentation.AnchoredPopover, collectionPickerPresentation(719))
        assertEquals(CollectionPickerPresentation.AnchoredPopover, collectionPickerPresentation(600))
        assertEquals(CollectionPickerPresentation.CompactBottomSheet, collectionPickerPresentation(599))
    }

    @Test
    fun sortPopupContract_isOwnedByItsToolbarTriggerAnchor() {
        val sortAction = LibraryToolbarAction(
            label = "排序",
            graphic = LibraryIconGraphic.Sort,
            onClick = {},
            triggerAnchoredContent = {},
        )
        val ordinaryAction = LibraryToolbarAction("搜索", LibraryIconGraphic.Search, onClick = {})

        assertTrue(sortAction.anchorsPopupToTrigger)
        assertFalse(ordinaryAction.anchorsPopupToTrigger)
    }
}
