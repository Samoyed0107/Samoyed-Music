package com.wenking.samoyedmusic.feature.localmusic.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAssetDomainTest {
    @Test
    fun structuredMediaStoreIdentityUsesVolumeAndRowIdOnly() {
        val primary = MediaStoreAssetKey("external_primary", 42L)

        assertEquals(primary, MediaStoreAssetKey("external_primary", 42L))
        assertNotEquals(primary, MediaStoreAssetKey("sd_card", 42L))
        assertNotEquals(primary, MediaStoreAssetKey("external_primary", 43L))

        val renamed = asset(
            key = primary,
            title = "A different title",
            artist = "A different artist",
            album = "A different album",
            fileName = "renamed.mp3",
            relativePath = "A/Different/Folder/",
            contentUri = "content://media/external/audio/media/999",
        )
        assertEquals(primary, renamed.key)
        assertNotEquals(renamed.contentUri.value, renamed.key.toString())
        assertEquals(ImportedMembership(primary), ImportedMembership(renamed.key))
    }

    @Test
    fun durationBoundaryAndUnknownOrInvalidValuesAreTruthful() {
        assertEquals(
            DurationEligibility.Rejected(DurationRejection.TooShort(59_999L)),
            durationEligibility(59_999L),
        )
        assertEquals(DurationEligibility.Eligible, durationEligibility(60_000L))
        assertEquals(
            DurationEligibility.Rejected(DurationRejection.Unknown),
            durationEligibility(null),
        )
        assertEquals(
            DurationEligibility.Rejected(DurationRejection.Invalid(0L)),
            durationEligibility(0L),
        )
        assertEquals(
            DurationEligibility.Rejected(DurationRejection.Invalid(-1L)),
            durationEligibility(-1L),
        )
    }

    @Test
    fun candidateSelectionBeginsEmptyAndChangesOnlyByExplicitSelection() {
        val first = key(1L)
        val second = key(2L)
        val initial = CandidateSelection.empty()

        assertTrue(initial.selectedAssetKeys.isEmpty())
        val selected = initial.select(first).toggle(second)
        assertEquals(setOf(first, second), selected.selectedAssetKeys)
        assertTrue(initial.selectedAssetKeys.isEmpty())
        assertEquals(setOf(second), selected.deselect(first).selectedAssetKeys)
        assertEquals(setOf(first), selected.retainCandidates(setOf(first)).selectedAssetKeys)
    }

    @Test
    fun defaultFolderPolicyEnablesOnlyMusicAndDownload() {
        val expected = mapOf(
            FolderCategory.Music to true,
            FolderCategory.Download to true,
            FolderCategory.Ringtones to false,
            FolderCategory.Notifications to false,
            FolderCategory.Alarms to false,
            FolderCategory.Recordings to false,
            FolderCategory.Audiobooks to false,
            FolderCategory.Podcasts to false,
            FolderCategory.Other to false,
        )

        assertEquals(expected.keys, FolderCategory.entries.toSet())
        expected.forEach { (category, enabled) ->
            assertEquals(enabled, FolderPolicy.Default.includes(FolderScope(category, "Any/Path/")))
        }
    }

    @Test
    fun formatEligibilityDoesNotClaimUniversalSupport() {
        assertNull(FormatEligibility.Supported.rejectionOrNull())
        assertEquals(FormatRejection.Unsupported, FormatEligibility.Unsupported.rejectionOrNull())
        assertEquals(FormatRejection.Unknown, FormatEligibility.Unknown.rejectionOrNull())
        assertEquals(FormatRejection.PlaybackFailed, FormatEligibility.PlaybackFailed.rejectionOrNull())

        val unknownWma = asset(
            key = key(8L),
            declaredFormat = "wma",
            formatEligibility = FormatEligibility.Unknown,
        )
        assertFalse(evaluateEligibility(unknownWma).isEligible)
        assertEquals(FormatRejection.Unknown, evaluateEligibility(unknownWma).formatRejection)
    }

    private fun key(id: Long) = MediaStoreAssetKey("external_primary", id)

    private fun asset(
        key: MediaStoreAssetKey,
        title: String? = "Title",
        artist: String? = "Artist",
        album: String? = "Album",
        fileName: String? = "song.mp3",
        relativePath: String? = "Music/",
        contentUri: String = "content://media/${key.volumeName}/audio/media/${key.mediaStoreId}",
        declaredFormat: String? = "mp3",
        formatEligibility: FormatEligibility = FormatEligibility.Supported,
    ) = DiscoveredAsset(
        key = key,
        contentUri = ContentUri(contentUri),
        durationMs = 180_000L,
        folderScope = FolderScope(FolderCategory.Music, relativePath),
        formatEligibility = formatEligibility,
        declaredFormat = declaredFormat,
        title = title,
        artist = artist,
        album = album,
        fileName = fileName,
    )
}
