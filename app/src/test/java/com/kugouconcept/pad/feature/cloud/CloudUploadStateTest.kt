package com.kugouconcept.pad.feature.cloud

import com.kugouconcept.pad.core.model.AudioQuality
import com.kugouconcept.pad.core.model.PlaybackAccess
import com.kugouconcept.pad.core.model.Song
import com.kugouconcept.pad.feature.localmusic.DownloadedKugouTrack
import com.kugouconcept.pad.feature.localmusic.LocalArtworkStyle
import com.kugouconcept.pad.feature.localmusic.LocalAudioAssetCapability
import com.kugouconcept.pad.feature.localmusic.LocalBackingFileAvailability
import com.kugouconcept.pad.feature.localmusic.LocalCloudUploadRestriction
import com.kugouconcept.pad.feature.localmusic.LocalExternalTrack
import com.kugouconcept.pad.feature.localmusic.Stage1DownloadLibraryState
import com.kugouconcept.pad.feature.localmusic.Stage1ExternalLocalLibraryState
import com.kugouconcept.pad.feature.localmusic.derivedLocalTracks
import com.kugouconcept.pad.feature.localmusic.sourceAwareAssetId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudUploadStateTest {
    @Test
    fun eligibilityUsesTypedLocalCapabilityAndAlreadyUploadedStableIdentity() {
        val external = external("external-eligible", "Same title", LocalBackingFileAvailability.Available, 10_000_000L)
        val freeManaged = managed("managed-free", "Same title")
        val vip = external(
            "external-vip",
            "VIP display does not decide",
            LocalBackingFileAvailability.Available,
            8_000_000L,
            LocalCloudUploadRestriction.VipRestricted,
        )
        val missing = external("external-missing", "Ordinary title", LocalBackingFileAvailability.Missing, null)
        val unavailable = external("external-unavailable", "Another ordinary title", LocalBackingFileAvailability.Unavailable, 6_000_000L)
        val state = Stage1CloudLibraryState(
            listOf(CloudSongMembership(external.sourceAwareAssetId(), external.asPlaybackSong(), 10_000_000L)),
        )

        val candidates = cloudUploadCandidates(listOf(external, freeManaged, vip, missing, unavailable), state.uploadedAssetIds)

        assertEquals(CloudUploadCandidateStatus.AlreadyUploaded, candidates.single { it.track.id == external.id }.status)
        assertEquals(CloudUploadCandidateStatus.Eligible, candidates.single { it.track.id == freeManaged.id }.status)
        assertEquals(CloudUploadCandidateStatus.VipRestricted, candidates.single { it.track.id == vip.id }.status)
        assertEquals(CloudUploadCandidateStatus.MissingFile, candidates.single { it.track.id == missing.id }.status)
        assertEquals(CloudUploadCandidateStatus.FileUnavailable, candidates.single { it.track.id == unavailable.id }.status)
        assertNotEquals(external.sourceAwareAssetId(), freeManaged.sourceAwareAssetId())
        assertEquals(5, candidates.map(CloudUploadCandidate::sourceAssetId).distinct().size)
    }

    @Test
    fun selectAllTargetsEligibleOnlyAndZeroSelectionDisablesConfirmation() {
        val tracks = listOf(
            external("eligible", "Eligible", LocalBackingFileAvailability.Available, 12_000_000L),
            external("missing", "Missing", LocalBackingFileAvailability.Missing, null),
            external("vip", "Vip", LocalBackingFileAvailability.Available, 9_000_000L, LocalCloudUploadRestriction.VipRestricted),
            managed("managed", "Managed free", sizeBytes = null),
        )
        val state = Stage1CloudLibraryState(emptyList())

        state.openUploadPicker(tracks, preselectAllEligible = false)
        assertFalse(state.pickerState!!.confirmEnabled)
        assertEquals(0, state.pickerState!!.selectedCount)

        state.toggleSelectAllEligible()
        val picker = state.pickerState!!
        assertTrue(picker.confirmEnabled)
        assertEquals(setOf("external:eligible", "managed-download:managed"), picker.selectedAssetIds)
        assertEquals(2, picker.selectedCount)
        assertEquals(12_000_000L, picker.selectedKnownSizeBytes)
        assertEquals(1, picker.selectedUnknownSizeCount)
    }

    @Test
    fun cancelNeverMutatesMembershipAndConfirmAddsSelectedEligibleOnlyWithoutDuplicates() {
        val eligible = external("eligible", "Eligible", LocalBackingFileAvailability.Available, 12_000_000L)
        val vip = external("vip", "Vip", LocalBackingFileAvailability.Available, 9_000_000L, LocalCloudUploadRestriction.VipRestricted)
        val state = Stage1CloudLibraryState(emptyList(), baseUsedBytes = 100_000_000L)

        state.openUploadPicker(listOf(eligible, vip), preselectAllEligible = true)
        state.cancelUploadPicker()
        assertTrue(state.uploadedMembership.isEmpty())

        state.openUploadPicker(listOf(eligible, vip), preselectAllEligible = false)
        state.toggleUploadCandidate(vip.sourceAwareAssetId())
        assertEquals(0, state.pickerState!!.selectedCount)
        state.toggleUploadCandidate(eligible.sourceAwareAssetId())
        val result = state.confirmUpload()

        assertEquals(1, result.uploadedCount)
        assertEquals(listOf(eligible.sourceAwareAssetId()), state.uploadedMembership.map(CloudSongMembership::sourceAssetId))
        assertEquals(112_000_000L, state.capacity.usedBytes)
        assertNull(state.pickerState)

        state.openUploadPicker(listOf(eligible), preselectAllEligible = true)
        assertEquals(CloudUploadCandidateStatus.AlreadyUploaded, state.pickerState!!.candidates.single().status)
        assertFalse(state.pickerState!!.confirmEnabled)
        assertEquals(0, state.confirmUpload().uploadedCount)
        assertEquals(1, state.uploadedMembership.size)
    }

    @Test
    fun uploadReadsDerivedLocalProjectionWithoutMutatingEitherLocalOwner() {
        val external = Stage1ExternalLocalLibraryState(
            listOf(external("external", "External", LocalBackingFileAvailability.Available, 5_000_000L)),
        )
        val downloads = Stage1DownloadLibraryState(listOf(managed("managed", "Managed")))
        val externalBefore = external.externalTracks
        val downloadsBefore = downloads.downloadedTracks
        val local = derivedLocalTracks(external.externalTracks, downloads.downloadedTracks)
        val state = Stage1CloudLibraryState(emptyList())

        state.openUploadPicker(local, preselectAllEligible = true)
        assertEquals(2, state.confirmUpload().uploadedCount)

        assertEquals(externalBefore, external.externalTracks)
        assertEquals(downloadsBefore, downloads.downloadedTracks)
        assertEquals(2, derivedLocalTracks(external.externalTracks, downloads.downloadedTracks).size)
    }

    @Test
    fun unknownFileSizeNeverInventsQuotaBytes() {
        val unknownSize = managed("unknown-size", "Unknown size", sizeBytes = null)
        val state = Stage1CloudLibraryState(emptyList(), baseUsedBytes = 100_000_000L)

        state.openUploadPicker(listOf(unknownSize), preselectAllEligible = true)
        assertNull(state.pickerState!!.selectedKnownSizeBytes)
        assertEquals(1, state.pickerState!!.selectedUnknownSizeCount)
        state.confirmUpload()

        assertEquals(100_000_000L, state.capacity.usedBytes)
        assertTrue(state.capacity.containsUnknownSizeMembership)
    }

    private fun external(
        id: String,
        title: String,
        availability: LocalBackingFileAvailability,
        sizeBytes: Long?,
        restriction: LocalCloudUploadRestriction = LocalCloudUploadRestriction.None,
    ) = LocalExternalTrack(
        id = id,
        title = title,
        artist = "Artist",
        album = "Album",
        durationMs = 180_000L,
        quality = AudioQuality.HighQuality,
        artworkStyle = LocalArtworkStyle.Missing,
        format = "MP3",
        fileSizeLabel = sizeBytes?.toString().orEmpty(),
        addedTimeLabel = "Today",
        localLocation = "Music/$id.mp3",
        audioAssetCapability = LocalAudioAssetCapability(availability, sizeBytes, restriction),
    )

    private fun managed(id: String, title: String, sizeBytes: Long? = 7_000_000L) = DownloadedKugouTrack(
        id = id,
        song = song("song-$id", title),
        artworkStyle = LocalArtworkStyle.BlueHour,
        downloadedQualityLabel = "HQ",
        format = "MP3",
        fileSizeLabel = sizeBytes?.toString(),
        downloadedTimeLabel = "Today",
        localLocation = "Downloads/$id.mp3",
        audioAssetCapability = LocalAudioAssetCapability(LocalBackingFileAvailability.Available, sizeBytes),
    )

    private fun song(id: String, title: String) = Song(
        id = id,
        hash = "hash-$id",
        title = title,
        artist = "Artist",
        album = "Album",
        artworkUrl = null,
        durationMs = 180_000L,
        quality = AudioQuality.HighQuality,
        playbackAccess = PlaybackAccess.Free,
    )
}
