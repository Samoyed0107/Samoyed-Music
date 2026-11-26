package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.feature.localmusic.domain.*
import com.wenking.samoyedmusic.feature.metadata.metadataArtworkModel
import org.junit.Assert.*
import org.junit.Test

class LocalArtworkModelTest {
    @Test fun localAlbumCarriesBoundedExactCandidatesInsteadOfOnlyTheFirstLazyImage() {
        val tracks = (1..420).map { id -> importedExternalTrack(
            ImportedAssetRecord(MediaStoreAssetKey("external_primary", id.toLong()), 1,
                ImportedMetadataSnapshot(title = "Song", artist = "Artist", album = "Album", durationMs = 90_000, folderCategory = FolderCategory.Music),
                StoredAssetAvailability.Available, 2), true, "content://media/external_primary/audio/media/$id") }
        val model = requireNotNull(groupLocalAlbums(tracks).single().artworkUrl)
        assertTrue(model.contains("&fallback="))
        assertEquals(16, com.wenking.samoyedmusic.feature.localmusic.artwork.localArtworkCandidates(model)?.size)
        assertEquals(MediaStoreAssetKey("external_primary", 2), com.wenking.samoyedmusic.feature.localmusic.artwork.localArtworkCandidates(model)?.get(1))
        assertTrue(model.length < 2048)
        assertEquals(MediaStoreAssetKey("external_primary", 1), com.wenking.samoyedmusic.feature.localmusic.artwork.localArtworkKey(model))
        assertEquals(model, metadataArtworkModel(model))
    }

    @Test fun localAlbumArtworkStaysWithinExistingArtistAlbumGroupAndDoesNotBecomePortrait() {
        fun track(id: Long, artist: String) = importedExternalTrack(
            ImportedAssetRecord(MediaStoreAssetKey("external_primary", id), 1,
                ImportedMetadataSnapshot(title = "Song", artist = artist, album = "Same title", durationMs = 90_000, folderCategory = FolderCategory.Music),
                StoredAssetAvailability.Available, 2), true, "content://media/external_primary/audio/media/$id")
        val tracks = listOf(track(1, "Artist A"), track(2, "Artist B"))
        val groups = groupLocalAlbums(tracks)
        assertEquals(2, groups.size)
        assertNotEquals(groups[0].artworkUrl, groups[1].artworkUrl)
        assertTrue(groupLocalArtists(tracks).all { it.artworkUrl == null })
        assertNotEquals(tracks[0].asPlaybackSong().artworkUrl,
            com.wenking.samoyedmusic.feature.localmusic.artwork.localEmbeddedArtworkUri(MediaStoreAssetKey("0123-4567", 1), 2))
    }

    @Test fun existingImportedRecordGetsOptionalExactLocalArtworkWithoutRescanOrSchemaChange() {
        val record = ImportedAssetRecord(
            MediaStoreAssetKey("external_primary", 17), 10,
            ImportedMetadataSnapshot(title = "Old song", durationMs = 90_000, folderCategory = FolderCategory.Music),
            StoredAssetAvailability.Available, 20,
        )
        val track = importedExternalTrack(record, true, "content://media/external_primary/audio/media/17")
        val model = track.asPlaybackSong().artworkUrl
        assertNotNull(model)
        assertEquals(model, metadataArtworkModel(model))
        assertEquals("Old song", track.title)
        assertTrue(track.isPlayable)
        assertEquals(model, track.asPlaybackQueueEntry().presentation.artworkUrl)
        assertNull(importedExternalTrack(record, false, track.localLocation).asPlaybackSong().artworkUrl)
    }

    @Test fun artworkModelAllowsOnlyThePrivateThumbnailProviderAmongLocalResources() {
        val model = "content://com.wenking.samoyedmusic.artwork/audio/external_primary/17?revision=20"
        assertEquals(model, metadataArtworkModel(model))
        for (bad in listOf("file:///sdcard/private.jpg", "content://other.app/17", "content://com.wenking.samoyedmusic.artwork/../17", "$model#fragment")) {
            assertNull(bad, metadataArtworkModel(bad))
        }
    }
}
