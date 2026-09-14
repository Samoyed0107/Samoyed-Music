package com.wenking.samoyedmusic.feature.localmusic.domain

sealed interface AssetAvailability {
    data object Available : AssetAvailability
    data object VolumeUnavailable : AssetAvailability
    data object Missing : AssetAvailability
    data class IneligibleDuration(val rejection: DurationRejection) : AssetAvailability
    data object UnsupportedFormat : AssetAvailability
    data object UnknownFormatSupport : AssetAvailability
    data object PlaybackFailed : AssetAvailability
}

data class ReconciledImportedAsset(
    val membership: ImportedMembership,
    val discoveredAsset: DiscoveredAsset?,
    val availability: AssetAvailability,
) {
    /** Reconciliation reports availability; it never silently revokes durable membership. */
    val membershipRetained: Boolean = true
}

/** A new, non-imported discovery before the user makes any selection. */
data class ImportCandidate(
    val asset: DiscoveredAsset,
    val eligibility: EligibilityResult,
) {
    val key: MediaStoreAssetKey get() = asset.key
    val isEligibleForSelection: Boolean get() = eligibility.isEligible
}

data class ReconciliationResult(
    val candidates: List<ImportCandidate>,
    val importedAssets: List<ReconciledImportedAsset>,
    val candidateSelection: CandidateSelection = CandidateSelection.empty(),
) {
    val eligibleCandidates: List<ImportCandidate>
        get() = candidates.filter(ImportCandidate::isEligibleForSelection)

    val importedMemberships: Set<ImportedMembership>
        get() = importedAssets.mapTo(linkedSetOf(), ReconciledImportedAsset::membership)
}

fun reconcileLocalAssets(
    discoveredAssets: Collection<DiscoveredAsset>,
    importedMemberships: Collection<ImportedMembership>,
    unavailableVolumes: Set<String> = emptySet(),
    folderPolicy: FolderPolicy = FolderPolicy.Default,
): ReconciliationResult {
    val discoveriesByKey = discoveredAssets.associateBy(DiscoveredAsset::key)
    val membershipsByKey = importedMemberships.associateBy(ImportedMembership::assetKey)

    val candidates = discoveriesByKey.values
        .filter { asset -> asset.key !in membershipsByKey }
        .map { asset -> ImportCandidate(asset, evaluateEligibility(asset, folderPolicy)) }
    val imported = membershipsByKey.values.map { membership ->
        val asset = discoveriesByKey[membership.assetKey]
        ReconciledImportedAsset(
            membership = membership,
            discoveredAsset = asset,
            availability = importedAvailability(membership, asset, unavailableVolumes),
        )
    }
    return ReconciliationResult(candidates = candidates, importedAssets = imported)
}

private fun importedAvailability(
    membership: ImportedMembership,
    asset: DiscoveredAsset?,
    unavailableVolumes: Set<String>,
): AssetAvailability {
    if (membership.assetKey.volumeName in unavailableVolumes) {
        return AssetAvailability.VolumeUnavailable
    }
    if (asset == null) return AssetAvailability.Missing

    when (val duration = durationEligibility(asset.durationMs)) {
        DurationEligibility.Eligible -> Unit
        is DurationEligibility.Rejected ->
            return AssetAvailability.IneligibleDuration(duration.reason)
    }
    return when (asset.formatEligibility) {
        FormatEligibility.Supported -> AssetAvailability.Available
        FormatEligibility.Unsupported -> AssetAvailability.UnsupportedFormat
        FormatEligibility.Unknown -> AssetAvailability.UnknownFormatSupport
        FormatEligibility.PlaybackFailed -> AssetAvailability.PlaybackFailed
    }
}

/** Confirmation is the only transition from candidates to durable imported membership. */
fun confirmCandidateImports(
    existingMemberships: Collection<ImportedMembership>,
    candidates: Collection<ImportCandidate>,
    selection: CandidateSelection,
): Set<ImportedMembership> {
    val candidateKeys = candidates
        .filter(ImportCandidate::isEligibleForSelection)
        .mapTo(hashSetOf(), ImportCandidate::key)
    val confirmedKeys = selection.selectedAssetKeys intersect candidateKeys
    return buildSet {
        addAll(existingMemberships)
        confirmedKeys.mapTo(this, ::ImportedMembership)
    }
}
