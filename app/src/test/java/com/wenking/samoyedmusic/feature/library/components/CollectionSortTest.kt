package com.wenking.samoyedmusic.feature.library.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionSortTest {
    private data class Item(
        val id: String,
        val title: String,
        val artist: String,
        val playCount: Long = 0,
    )

    private val options = listOf(
        CollectionSortOption<Item>("default", "默认", compareBy { 0 }),
        CollectionSortOption("title", "歌曲", compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }),
        CollectionSortOption("artist", "歌手", compareBy(String.CASE_INSENSITIVE_ORDER) { it.artist }),
    )

    @Test
    fun callerSuppliesOptionsAndSelectedOptionDrivesDeterministicSorting() {
        val items = listOf(Item("1", "B", "A"), Item("2", "A", "B"))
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
    fun missingPlayCountProjectionOmitsPlayCountEvenWhenContextPermitsIt() {
        val projection = CollectionSongSortProjection(Item::id, Item::title, Item::artist)
        val spec = collectionSongSortSpec(SongCollectionSortContext.Favorites, projection)

        assertEquals(
            listOf("source_order", "song_name", "artist_name", "custom"),
            spec.options.map { it.id },
        )
        assertFalse(spec.options.any { it.label == "播放次数" })
    }

    @Test
    fun restoredPlayCountSelectionFallsBackToSourceOrder() {
        val spec = collectionSongSortSpec(
            SongCollectionSortContext.Favorites,
            CollectionSongSortProjection(Item::id, Item::title, Item::artist),
        )
        val source = listOf(Item("2", "Z", "B"), Item("1", "A", "A"))
        val state = spec.state("play_count")

        assertEquals("source_order", state.selectedOptionId)
        assertEquals(source, spec.sort(source, state))
        assertEquals("source_order", state.select("play_count", spec.options).selectedOptionId)
    }

    @Test
    fun selectionFromOldOptionMatrixFallsBackWhenPlayCountDisappears() {
        val counted = collectionSongSortSpec(
            SongCollectionSortContext.Favorites,
            CollectionSongSortProjection(Item::id, Item::title, Item::artist, Item::playCount),
        )
        val withoutCount = collectionSongSortSpec(
            SongCollectionSortContext.Favorites,
            CollectionSongSortProjection(Item::id, Item::title, Item::artist),
        )
        val previouslySelected = counted.state("play_count")

        assertEquals("source_order", previouslySelected.select("play_count", withoutCount.options).selectedOptionId)
    }

    @Test
    fun contextsWithoutCountProjectionKeepTruthfulSortDimensions() {
        val projection = CollectionSongSortProjection<Item>(
            stableId = Item::id,
            title = Item::title,
            artist = Item::artist,
        )
        val expectedLabels = mapOf(
            SongCollectionSortContext.Favorites to listOf("收藏时间", "歌曲名", "歌手名", "自定义排序"),
            SongCollectionSortContext.Recent to listOf("最近播放顺序", "歌曲名", "歌手名"),
            SongCollectionSortContext.LocalSongs to listOf("添加时间", "歌曲名", "歌手名", "自定义排序"),
            SongCollectionSortContext.DownloadSongs to listOf("下载时间", "歌曲名", "歌手名", "自定义排序"),
            SongCollectionSortContext.OwnedPlaylist to listOf("歌单顺序", "歌曲名", "歌手名", "自定义排序"),
            SongCollectionSortContext.LocalArtistSongs to listOf("添加时间", "歌曲名", "自定义排序"),
            SongCollectionSortContext.DownloadArtistSongs to listOf("下载时间", "歌曲名", "自定义排序"),
            SongCollectionSortContext.LocalAlbumSongs to listOf("添加时间", "歌曲名", "歌手名", "自定义排序"),
            SongCollectionSortContext.DownloadAlbumSongs to listOf("下载时间", "歌曲名", "歌手名", "自定义排序"),
        )

        SongCollectionSortContext.entries.forEach { context ->
            val spec = collectionSongSortSpec(context, projection)
            assertEquals(context.name, expectedLabels.getValue(context), spec.options.map { it.label })
            assertFalse(spec.options.any { "A-Z" in it.label || "Z-A" in it.label })
            spec.options.firstOrNull { it.id == CollectionSortDimension.Custom.optionId }?.let { custom ->
                assertEquals(CollectionSortAvailability.FutureUnavailable, custom.availability)
                assertEquals("当前版本暂不支持", custom.supportingText)
                assertFalse(custom.isSelectable)
                assertEquals(
                    CollectionSortDimension.SourceOrder.optionId,
                    spec.state().select(custom.id, spec.options).selectedOptionId,
                )
            }
        }
    }

    @Test
    fun explicitPlayCountsRemainAvailableAndSortDescendingWhenContextPermits() {
        val spec = collectionSongSortSpec(
            SongCollectionSortContext.Favorites,
            CollectionSongSortProjection(Item::id, Item::title, Item::artist, Item::playCount),
        )
        val source = listOf(
            Item("low", "A", "Artist", 2),
            Item("high", "Z", "Artist", 19),
            Item("middle", "M", "Artist", 7),
        )

        assertTrue(spec.options.any { it.id == "play_count" && it.label == "播放次数" && it.isSelectable })
        assertEquals(
            listOf("high", "middle", "low"),
            spec.sort(source, spec.state("play_count")).map { it.id },
        )
    }

    @Test
    fun recentContextDoesNotOfferPlayCountEvenWithExplicitCounts() {
        val spec = collectionSongSortSpec(
            SongCollectionSortContext.Recent,
            CollectionSongSortProjection(Item::id, Item::title, Item::artist, Item::playCount),
        )

        assertEquals(
            listOf("source_order", "song_name", "artist_name"),
            spec.options.map { it.id },
        )
    }

    @Test
    fun supportedOrderingIsDeterministicAndNeverMutatesSourceMembership() {
        val source = listOf(
            Item("3", "same", "B", 4),
            Item("2", "Same", "A", 9),
            Item("1", "Alpha", "C", 9),
        )
        val before = source.toList()
        val spec = collectionSongSortSpec(
            SongCollectionSortContext.Favorites,
            CollectionSongSortProjection(Item::id, Item::title, Item::artist, Item::playCount),
        )

        val byTitle = spec.sort(source, spec.state(CollectionSortDimension.SongName.optionId))
        val byPlayCount = spec.sort(source, spec.state(CollectionSortDimension.PlayCount.optionId))

        assertEquals(listOf("1", "2", "3"), byTitle.map { it.id })
        assertEquals(listOf("1", "2", "3"), byPlayCount.map { it.id })
        assertEquals(before, source)
        assertEquals(source.map { it.id }.toSet(), byTitle.map { it.id }.toSet())
        assertEquals(source.map { it.id }.toSet(), byPlayCount.map { it.id }.toSet())
        assertEquals(source, spec.sort(source, spec.state()))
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
