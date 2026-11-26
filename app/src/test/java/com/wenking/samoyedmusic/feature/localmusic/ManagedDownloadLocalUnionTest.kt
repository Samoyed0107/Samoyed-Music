package com.wenking.samoyedmusic.feature.localmusic

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.download.CompletedDownload
import com.wenking.samoyedmusic.feature.download.DownloadContainerFamily
import com.wenking.samoyedmusic.feature.download.DownloadRequestIdentity
import com.wenking.samoyedmusic.feature.download.ManagedDownloadAvailability
import com.wenking.samoyedmusic.feature.download.ManagedDownloadPresentationMetadata
import com.wenking.samoyedmusic.feature.download.completedDownloadLocalMembership
import com.wenking.samoyedmusic.feature.download.completedDownloadLocalTrack
import com.wenking.samoyedmusic.feature.localmusic.domain.LocalLibraryMembership
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagedDownloadLocalUnionTest {
    @Test fun managedArtworkPreservesStoredProviderMetadataAndUsesLocalOnlyWhenAbsent() {
        val original = completed()
        val remote = original.copy(presentation = original.presentation.copy(artworkUrl = "https://imge.kugou.com/real.jpg"))
        val projected = requireNotNull(projectTrack(remote))
        assertEquals(remote.presentation.artworkUrl, projected.song.artworkUrl)
        assertEquals("https://imge.kugou.com/real.jpg", remote.presentation.artworkUrl)
        val local = requireNotNull(projectTrack(original))
        assertEquals(com.wenking.samoyedmusic.feature.localmusic.artwork.localEmbeddedArtworkUri(KEY, original.completedAtEpochMillis), local.song.artworkUrl)
        assertEquals(original.requestIdentity.sourceKey, local.song.id)
        assertNull(original.presentation.artworkUrl)
    }

    @Test
    fun completedManagedDownloadProjectsCanonicalRemoteSongAndMediaStorePlaybackLocation() {
        val completed = completed()

        val track = requireNotNull(projectTrack(completed))
        val membership = completedDownloadLocalMembership(completed)

        assertTrue(membership is LocalLibraryMembership.ManagedDownload)
        assertEquals(completed.managedDownloadId, (membership as LocalLibraryMembership.ManagedDownload).managedDownloadId)
        assertEquals(requireNotNull(completed.songRef).canonicalId(), track.song.id)
        assertEquals(completed.requestIdentity.providerContentKey, track.song.hash)
        assertEquals(AudioQuality.SuperQuality, track.quality)
        assertEquals(MediaStoreAssetKey("external_primary", 91L), track.mediaStoreAssetKey)
        assertEquals("content://media/external_primary/audio/media/91", track.localLocation)
        assertEquals(8L, track.audioAssetCapability.sizeBytes)
        assertTrue(track.isPlayable)
    }

    @Test
    fun missingManagedDownloadDoesNotProjectButUnverifiedRemainsVisibleAndUnplayable() {
        assertNull(projectTrack(completed(ManagedDownloadAvailability.Missing)))

        val unverified = requireNotNull(projectTrack(completed(ManagedDownloadAvailability.Unverified)))
        assertFalse(unverified.isPlayable)
        assertEquals(LocalBackingFileAvailability.Unavailable, unverified.audioAssetCapability.backingFileAvailability)
    }

    @Test
    fun derivedLocalDedupsSamePhysicalMediaStoreAssetInFavorOfManagedProjection() {
        val managed = requireNotNull(projectTrack(completed()))
        val external = externalTrack(KEY, title = managed.title)

        val local = derivedLocalTracks(listOf(external), listOf(managed))

        assertEquals(1, local.size)
        assertTrue(local.single() is DownloadedKugouTrack)
        assertEquals(managed.id, local.single().id)
    }

    @Test
    fun titleArtistAndFilenameSimilarityNeverDedupDifferentMediaStoreKeys() {
        val managed = requireNotNull(projectTrack(completed()))
        val external = externalTrack(MediaStoreAssetKey("external_primary", 92L), title = managed.title)

        val local = derivedLocalTracks(listOf(external), listOf(managed))

        assertEquals(2, local.size)
        assertNotEquals(
            (local.filterIsInstance<LocalExternalTrack>().single()).mediaStoreAssetKey,
            (local.filterIsInstance<DownloadedKugouTrack>().single()).mediaStoreAssetKey,
        )
    }

    @Test
    fun existingImportedMembershipCanReappearAfterManagedDownloadIsMissing() {
        val external = externalTrack(KEY, title = "Song")
        val managedAvailable = requireNotNull(projectTrack(completed(ManagedDownloadAvailability.Available)))
        assertEquals(1, derivedLocalTracks(listOf(external), listOf(managedAvailable)).size)

        val managedMissing = projectTrack(completed(ManagedDownloadAvailability.Missing))
        assertNull(managedMissing)
        assertEquals(listOf(external), derivedLocalTracks(listOf(external), emptyList()))
    }

    @Test
    fun managedSubOneMinuteTrackIsNotFilteredByImportedExternalDurationPolicy() {
        val short = completed().copy(presentation = completed().presentation.copy(durationMs = 30_000L))

        val track = requireNotNull(projectTrack(short))

        assertEquals(30_000L, track.durationMs)
        assertTrue(track.isPlayable)
    }

    private fun projectTrack(completed: CompletedDownload): DownloadedKugouTrack? =
        completedDownloadLocalTrack(completed) { key ->
            "content://media/${key.volumeName}/audio/media/${key.mediaStoreId}"
        }

    private fun completed(availability: ManagedDownloadAvailability = ManagedDownloadAvailability.Available): CompletedDownload {
        val request = DownloadRequestIdentity(songRef(), AudioQuality.Standard, HASH)
        return CompletedDownload(
            managedDownloadId = request.stableId,
            requestIdentity = request,
            songRef = request.songRef,
            requestedQuality = AudioQuality.Standard,
            resolvedQuality = AudioQuality.SuperQuality,
            providerRenditionHash = HASH,
            containerFamily = DownloadContainerFamily.Flac,
            extension = "flac",
            mimeType = "audio/flac",
            mediaStoreAssetKey = KEY,
            byteSize = 8L,
            completedAtEpochMillis = 2L,
            presentation = ManagedDownloadPresentationMetadata("Song", "Artist", "Album", null, 180_000L),
            availability = availability,
        )
    }

    private fun externalTrack(key: MediaStoreAssetKey, title: String) = LocalExternalTrack(
        id = "external-${key.mediaStoreId}",
        title = title,
        artist = "Artist",
        album = "Album",
        durationMs = 180_000L,
        quality = AudioQuality.Unknown,
        artworkStyle = LocalArtworkStyle.Missing,
        format = "flac",
        fileSizeLabel = null,
        addedTimeLabel = "已导入",
        localLocation = "content://media/${key.volumeName}/audio/media/${key.mediaStoreId}",
        mediaStoreAssetKey = key,
        membershipAuthoritative = true,
    )

    private fun songRef() = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "855700298")

    private companion object {
        const val HASH = "0123456789abcdef0123456789abcdef"
        val KEY = MediaStoreAssetKey("external_primary", 91L)
    }
}
