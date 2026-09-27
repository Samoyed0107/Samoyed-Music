package com.wenking.samoyedmusic.feature.account.write.remote

import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot

internal data class AccountDestinationOrderOccurrence(
    val providerFsort: Double?,
    val providerPosition: Int,
)

internal data class AccountDestinationOrderTruth(
    val providerTotalCount: Int,
    val rawRowCount: Int,
    val unresolvedRowCount: Int,
    val occurrences: List<AccountDestinationOrderOccurrence>,
)

internal fun AccountPlaylistTrackSnapshot.toDestinationOrderTruth(): AccountDestinationOrderTruth =
    AccountDestinationOrderTruth(
        providerTotalCount = providerTotalCount,
        rawRowCount = rawRowCount,
        unresolvedRowCount = unresolvedRowCount,
        occurrences = items.map { membership ->
            AccountDestinationOrderOccurrence(
                providerFsort = membership.providerFsort,
                providerPosition = membership.providerPosition,
            )
        },
    )

internal fun allocate(
    destination: AccountDestinationOrderTruth,
    originalInputCount: Int,
    eligibleOriginalInputIndices: List<Int>,
): Map<Int, Double>? {
    if (originalInputCount < 0) return null
    if (eligibleOriginalInputIndices.distinct().size != eligibleOriginalInputIndices.size) return null
    if (eligibleOriginalInputIndices.any { it !in 0 until originalInputCount }) return null
    if (destination.providerTotalCount < 0 || destination.rawRowCount < 0 || destination.unresolvedRowCount < 0) return null
    if (destination.unresolvedRowCount > destination.rawRowCount) return null
    if (destination.providerTotalCount != destination.rawRowCount) return null
    if (destination.unresolvedRowCount != 0) return null
    if (destination.occurrences.size != destination.rawRowCount) return null

    val base = if (destination.providerTotalCount == 0) {
        if (destination.occurrences.isNotEmpty()) return null
        0.0
    } else {
        val fsorts = destination.occurrences.map { occurrence ->
            occurrence.providerFsort?.takeIf(Double::isFinite) ?: return null
        }
        fsorts.minOrNull() ?: return null
    }

    val allocated = linkedMapOf<Int, Double>()
    eligibleOriginalInputIndices.forEach { originalIndex ->
        val value = base - originalInputCount.toDouble() + originalIndex.toDouble()
        if (!value.isFinite()) return null
        allocated[originalIndex] = value
    }
    return allocated
}
