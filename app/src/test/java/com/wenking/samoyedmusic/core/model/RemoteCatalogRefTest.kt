package com.wenking.samoyedmusic.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteCatalogRefTest {
    @Test
    fun existingEntityCanonicalIdsRemainUnchanged() {
        val expectedIds = mapOf(
            RemoteCatalogEntityKind.Song to "remote_kugou_song_MTIz",
            RemoteCatalogEntityKind.Artist to "remote_kugou_artist_MTIz",
            RemoteCatalogEntityKind.Album to "remote_kugou_album_MTIz",
            RemoteCatalogEntityKind.Playlist to "remote_kugou_playlist_MTIz",
        )

        expectedIds.forEach { (entityKind, expectedId) ->
            val catalogRef = ref(entityKind)
            assertEquals(expectedId, catalogRef.canonicalId())
            assertEquals(catalogRef, RemoteCatalogRef.parseCanonicalId(expectedId))
        }
    }

    @Test
    fun playlistCanonicalIdUsesTheExistingProviderNamespacedEncoding() {
        val playlist = ref(RemoteCatalogEntityKind.Playlist)

        assertEquals("remote_kugou_playlist_MTIz", playlist.canonicalId())
        assertEquals(playlist.canonicalId(), playlist.canonicalId())
    }

    @Test
    fun playlistCanonicalIdRoundTripsNontrivialNativeId() {
        val playlist = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Playlist,
            nativeId = "mix_playlist/中文_42",
        )

        assertEquals(playlist, RemoteCatalogRef.parseCanonicalId(playlist.canonicalId()))
    }

    @Test
    fun videoCanonicalIdRoundTripsOpaqueNativeId() {
        val video = RemoteCatalogRef(
            provider = RemoteCatalogProvider.Kugou,
            entityKind = RemoteCatalogEntityKind.Video,
            nativeId = "00177/video_中文",
        )

        assertEquals("00177/video_中文", video.nativeId)
        assertEquals(video, RemoteCatalogRef.parseCanonicalId(video.canonicalId()))
    }

    @Test
    fun sameNativeIdRemainsDistinctAcrossEveryEntityKind() {
        val canonicalIds = RemoteCatalogEntityKind.entries
            .map { entityKind -> ref(entityKind).canonicalId() }

        assertEquals(RemoteCatalogEntityKind.entries.size, canonicalIds.toSet().size)
        assertNotEquals(ref(RemoteCatalogEntityKind.Song), ref(RemoteCatalogEntityKind.Playlist))
    }

    @Test
    fun malformedAndUnknownCanonicalIdsRemainRejected() {
        assertNull(RemoteCatalogRef.parseCanonicalId("remote_unknown_playlist_MTIz"))
        assertNull(RemoteCatalogRef.parseCanonicalId("remote_kugou_unknown_MTIz"))
        assertNull(RemoteCatalogRef.parseCanonicalId("remote_kugou_playlist_"))
        assertNull(RemoteCatalogRef.parseCanonicalId("remote_kugou_playlist_***"))
        assertNull(RemoteCatalogRef.parseCanonicalId("remote_kugou_playlist_MTIz="))
    }

    private fun ref(entityKind: RemoteCatalogEntityKind) = RemoteCatalogRef(
        provider = RemoteCatalogProvider.Kugou,
        entityKind = entityKind,
        nativeId = "123",
    )
}
