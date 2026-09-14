package com.wenking.samoyedmusic.feature.localmusic.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAssetReconciliationTest {
    @Test
    fun newEligibleDiscoveryBecomesUnselectedCandidateAndNeverAutoImports() {
        val discovery = asset(1L)

        val result = reconcileLocalAssets(listOf(discovery), emptyList())

        assertEquals(listOf(discovery), result.candidates.map(ImportCandidate::asset))
        assertTrue(result.candidateSelection.selectedAssetKeys.isEmpty())
        assertTrue(result.importedMemberships.isEmpty())
        assertTrue(
            confirmCandidateImports(
                existingMemberships = emptyList(),
                candidates = result.candidates,
                selection = result.candidateSelection,
            ).isEmpty(),
        )
    }

    @Test
    fun confirmationImportsOnlyExplicitlySelectedCandidates() {
        val first = asset(1L)
        val second = asset(2L)
        val notACandidate = key(99L)
        val selection = CandidateSelection.empty()
            .select(first.key)
            .select(notACandidate)

        val candidates = reconcileLocalAssets(listOf(first, second), emptyList()).candidates
        val confirmed = confirmCandidateImports(emptyList(), candidates, selection)

        assertEquals(setOf(ImportedMembership(first.key)), confirmed)
    }

    @Test
    fun importedAssetsReconcileAcrossAllRequiredAvailabilityStates() {
        val retained = asset(1L)
        val volumeUnavailable = ImportedMembership(MediaStoreAssetKey("sd_card", 2L))
        val missing = ImportedMembership(key(3L))
        val tooShort = asset(4L, durationMs = 59_999L)
        val unsupported = asset(5L, format = FormatEligibility.Unsupported)
        val memberships = listOf(
            ImportedMembership(retained.key),
            volumeUnavailable,
            missing,
            ImportedMembership(tooShort.key),
            ImportedMembership(unsupported.key),
        )

        val result = reconcileLocalAssets(
            discoveredAssets = listOf(retained, tooShort, unsupported),
            importedMemberships = memberships,
            unavailableVolumes = setOf("sd_card"),
        )
        val availability = result.importedAssets.associate {
            it.membership.assetKey to it.availability
        }

        assertEquals(AssetAvailability.Available, availability[retained.key])
        assertEquals(AssetAvailability.VolumeUnavailable, availability[volumeUnavailable.assetKey])
        assertEquals(AssetAvailability.Missing, availability[missing.assetKey])
        assertEquals(
            AssetAvailability.IneligibleDuration(DurationRejection.TooShort(59_999L)),
            availability[tooShort.key],
        )
        assertEquals(AssetAvailability.UnsupportedFormat, availability[unsupported.key])
        assertEquals(memberships.toSet(), result.importedMemberships)
        assertTrue(result.importedAssets.all(ReconciledImportedAsset::membershipRetained))
    }

    @Test
    fun unknownAndPlaybackFailureRemainDistinctFromUnsupported() {
        val unknown = asset(1L, format = FormatEligibility.Unknown)
        val failed = asset(2L, format = FormatEligibility.PlaybackFailed)

        val result = reconcileLocalAssets(
            listOf(unknown, failed),
            listOf(ImportedMembership(unknown.key), ImportedMembership(failed.key)),
        )

        assertEquals(
            listOf(AssetAvailability.UnknownFormatSupport, AssetAvailability.PlaybackFailed),
            result.importedAssets.map(ReconciledImportedAsset::availability),
        )
    }

    @Test
    fun folderScopeChangeDoesNotRevokeImportedMembership() {
        val movedToDisabledScope = asset(1L, category = FolderCategory.Ringtones)
        val membership = ImportedMembership(movedToDisabledScope.key)

        val result = reconcileLocalAssets(listOf(movedToDisabledScope), listOf(membership))

        assertTrue(result.candidates.isEmpty())
        assertEquals(AssetAvailability.Available, result.importedAssets.single().availability)
        assertEquals(setOf(membership), result.importedMemberships)
    }

    @Test
    fun removedMembershipCanReturnAsNormalCandidateWithoutTombstone() {
        val rediscovered = asset(1L)

        val whileImported = reconcileLocalAssets(
            listOf(rediscovered),
            listOf(ImportedMembership(rediscovered.key)),
        )
        val afterMembershipRemoval = reconcileLocalAssets(listOf(rediscovered), emptyList())

        assertTrue(whileImported.candidates.isEmpty())
        assertEquals(listOf(rediscovered), afterMembershipRemoval.candidates.map(ImportCandidate::asset))
        assertTrue(afterMembershipRemoval.importedMemberships.isEmpty())
    }

    @Test
    fun disabledFolderAndIneligibleMediaRemainTruthfulUnselectableCandidates() {
        val disabledFolder = asset(1L, category = FolderCategory.Podcasts)
        val unknownDuration = asset(2L, durationMs = null)
        val unsupported = asset(3L, format = FormatEligibility.Unsupported)

        val result = reconcileLocalAssets(
            listOf(disabledFolder, unknownDuration, unsupported),
            emptyList(),
        )

        assertEquals(3, result.candidates.size)
        assertTrue(result.eligibleCandidates.isEmpty())
        assertFalse(result.candidates.first().eligibility.folderIncluded)
        val selectedAll = result.candidates.fold(CandidateSelection.empty()) { selection, candidate ->
            selection.select(candidate.key)
        }
        assertTrue(confirmCandidateImports(emptyList(), result.candidates, selectedAll).isEmpty())
    }

    private fun key(id: Long) = MediaStoreAssetKey("external_primary", id)

    private fun asset(
        id: Long,
        durationMs: Long? = 180_000L,
        format: FormatEligibility = FormatEligibility.Supported,
        category: FolderCategory = FolderCategory.Music,
    ) = DiscoveredAsset(
        key = key(id),
        contentUri = ContentUri("content://media/external/audio/media/$id"),
        durationMs = durationMs,
        folderScope = FolderScope(category, "${category.name}/"),
        formatEligibility = format,
        declaredFormat = "test",
    )
}
