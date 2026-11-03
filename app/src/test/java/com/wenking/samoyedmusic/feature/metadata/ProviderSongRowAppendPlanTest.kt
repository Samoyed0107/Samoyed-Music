package com.wenking.samoyedmusic.feature.metadata

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderSongRowAppendPlanTest {
    @Test
    fun pageTwoAppendPreservesResolvedFirstPageAndLoadsOnlyNewRows() {
        val first = (1..30).map(::lookup)
        val next = (1..60).map(::lookup)

        val plan = providerSongRowLoadPlan(
            previousLookups = first,
            nextLookups = next,
            resolvedRowKeys = first.mapTo(linkedSetOf(), ProviderSongRowLookup::rowKey),
            incrementalAppendOnly = true,
        )

        assertTrue(plan.preserveExisting)
        assertEquals((31..60).map(::lookup), plan.pendingLookups)
    }

    @Test
    fun changedPrefixForcesFullReloadToPreventStaleTruthReuse() {
        val first = (1..30).map(::lookup)
        val changed = first.toMutableList().apply {
            this[4] = lookup(5).copy(baseHash = "ffffffffffffffffffffffffffffffff")
        } + (31..60).map(::lookup)

        val plan = providerSongRowLoadPlan(
            previousLookups = first,
            nextLookups = changed,
            resolvedRowKeys = first.mapTo(linkedSetOf(), ProviderSongRowLookup::rowKey),
            incrementalAppendOnly = true,
        )

        assertFalse(plan.preserveExisting)
        assertEquals(changed, plan.pendingLookups)
    }

    @Test
    fun incompletePreviousTruthCannotBeReusedAsPaginationPrefix() {
        val first = (1..30).map(::lookup)
        val next = (1..60).map(::lookup)

        val plan = providerSongRowLoadPlan(
            previousLookups = first,
            nextLookups = next,
            resolvedRowKeys = first.dropLast(1).mapTo(linkedSetOf(), ProviderSongRowLookup::rowKey),
            incrementalAppendOnly = true,
        )

        assertFalse(plan.preserveExisting)
        assertEquals(next, plan.pendingLookups)
    }

    private fun lookup(index: Int): ProviderSongRowLookup =
        ProviderSongRowLookup(
            rowKey = "row-$index",
            baseHash = index.toString(16).padStart(32, '0'),
            relationSongId = index.toString(),
            fallbackQuality = AudioQuality.Unknown,
            fallbackPlaybackAccess = PlaybackAccess.Unresolved,
        )
}
