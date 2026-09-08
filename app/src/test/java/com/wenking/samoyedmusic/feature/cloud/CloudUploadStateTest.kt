package com.wenking.samoyedmusic.feature.cloud

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.localmusic.DownloadedKugouTrack
import com.wenking.samoyedmusic.feature.localmusic.LocalArtworkStyle
import com.wenking.samoyedmusic.feature.localmusic.LocalAudioAssetCapability
import com.wenking.samoyedmusic.feature.localmusic.LocalBackingFileAvailability
import com.wenking.samoyedmusic.feature.localmusic.LocalCloudUploadRestriction
import com.wenking.samoyedmusic.feature.localmusic.LocalExternalTrack
import com.wenking.samoyedmusic.feature.localmusic.Stage1DownloadLibraryState
import com.wenking.samoyedmusic.feature.localmusic.Stage1ExternalLocalLibraryState
import com.wenking.samoyedmusic.feature.localmusic.derivedLocalTracks
import com.wenking.samoyedmusic.feature.localmusic.sourceAwareAssetId
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionActionId
import com.wenking.samoyedmusic.feature.library.components.CollectionSelectionPolicies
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
        assertEquals(0, result.ignoredCount)
        assertEquals(1, result.totalMembershipCount)
        assertEquals(result, state.lastUploadResult)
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
    fun blockedCandidatesCannotEnterMembershipAndResultSeparatesDeltaFromTotal() {
        val existing = external("existing", "Existing", LocalBackingFileAvailability.Available, 4_000_000L)
        val eligible = external("eligible", "Eligible", LocalBackingFileAvailability.Available, 5_000_000L)
        val vip = external(
            "vip",
            "VIP",
            LocalBackingFileAvailability.Available,
            6_000_000L,
            LocalCloudUploadRestriction.VipRestricted,
        )
        val missing = external("missing", "Missing", LocalBackingFileAvailability.Missing, null)
        val state = Stage1CloudLibraryState(
            listOf(CloudSongMembership(existing.sourceAwareAssetId(), existing.asPlaybackSong(), 4_000_000L)),
        )

        state.openUploadPicker(listOf(existing, eligible, vip, missing), preselectAllEligible = false)
        state.toggleUploadCandidate(vip.sourceAwareAssetId())
        state.toggleUploadCandidate(missing.sourceAwareAssetId())
        state.toggleUploadCandidate(eligible.sourceAwareAssetId())
        val result = state.confirmUpload()

        assertEquals(1, result.uploadedCount)
        assertEquals(0, result.ignoredCount)
        assertEquals(2, result.totalMembershipCount)
        assertEquals(
            setOf(existing.sourceAwareAssetId(), eligible.sourceAwareAssetId()),
            state.uploadedAssetIds,
        )
        assertFalse(vip.sourceAwareAssetId() in state.uploadedAssetIds)
        assertFalse(missing.sourceAwareAssetId() in state.uploadedAssetIds)
    }

    @Test
    fun cloudBulkSelectionExposesOnlyStage1SafeRootOwnedActions() {
        assertEquals(
            listOf(CollectionSelectionActionId.PlayNext, CollectionSelectionActionId.AddTo),
            CollectionSelectionPolicies.cloud.actions.map { it.id },
        )
        assertTrue(CollectionSelectionPolicies.cloud.actions.all { it.available })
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
