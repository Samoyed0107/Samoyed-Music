package com.wenking.samoyedmusic.feature.account.write.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountNewOccurrenceFsortAllocatorTest {
    @Test
    fun knownEmpty_singleInput_allocatesMinusOne() {
        assertEquals(mapOf(0 to -1.0), allocate(truth(), 1, listOf(0)))
    }

    @Test
    fun existingFractionalMinimum_singleInput_preservesFraction() {
        assertEquals(mapOf(0 to -3.75), allocate(truth(-2.75), 1, listOf(0)))
    }

    @Test
    fun existingZero_singleInput_allocatesMinusOne() {
        assertEquals(mapOf(0 to -1.0), allocate(truth(0.0), 1, listOf(0)))
    }

    @Test
    fun mixedExistingValues_useMinimum() {
        assertEquals(mapOf(0 to -5.5), allocate(truth(-4.5, 0.0, 20.0), 1, listOf(0)))
    }

    @Test
    fun twoInputs_useExactOnePointZeroSpacing() {
        val result = requireNotNull(allocate(truth(-2.75), 2, listOf(0, 1)))
        assertEquals(-4.75, result.getValue(0), 0.0)
        assertEquals(-3.75, result.getValue(1), 0.0)
        assertEquals(1.0, result.getValue(1) - result.getValue(0), 0.0)
    }

    @Test
    fun fractionalMinimum_isNotTruncated() {
        assertEquals(
            mapOf(0 to -4.125, 1 to -3.125),
            allocate(truth(-2.125), 2, listOf(0, 1)),
        )
    }

    @Test
    fun skippedOriginalInput_keepsOriginalIndexGap() {
        assertEquals(
            mapOf(1 to -4.75, 2 to -3.75),
            allocate(truth(-2.75), 3, listOf(1, 2)),
        )
    }

    @Test
    fun providerPosition_doesNotInfluenceMinimumOrAllocation() {
        val truth = AccountDestinationOrderTruth(
            providerTotalCount = 2,
            rawRowCount = 2,
            unresolvedRowCount = 0,
            occurrences = listOf(
                AccountDestinationOrderOccurrence(providerFsort = 9.0, providerPosition = 0),
                AccountDestinationOrderOccurrence(providerFsort = -2.75, providerPosition = 99),
            ),
        )

        assertEquals(mapOf(0 to -3.75), allocate(truth, 1, listOf(0)))
    }

    @Test
    fun nullFsort_failsClosed() {
        assertNull(allocate(truth(null), 1, listOf(0)))
    }

    @Test
    fun nanFsort_failsClosed() {
        assertNull(allocate(truth(Double.NaN), 1, listOf(0)))
    }

    @Test
    fun infiniteFsort_failsClosed() {
        assertNull(allocate(truth(Double.POSITIVE_INFINITY), 1, listOf(0)))
        assertNull(allocate(truth(Double.NEGATIVE_INFINITY), 1, listOf(0)))
    }

    @Test
    fun providerAndRawOccurrenceMismatch_failsClosedInsteadOfAssumingEmpty() {
        val truth = AccountDestinationOrderTruth(
            providerTotalCount = 1,
            rawRowCount = 0,
            unresolvedRowCount = 0,
            occurrences = emptyList(),
        )

        assertNull(allocate(truth, 1, listOf(0)))
    }

    @Test
    fun unresolvedOccurrenceThatCanHideMinimum_failsClosed() {
        val truth = AccountDestinationOrderTruth(
            providerTotalCount = 2,
            rawRowCount = 2,
            unresolvedRowCount = 1,
            occurrences = listOf(AccountDestinationOrderOccurrence(-2.75, 0)),
        )

        assertNull(allocate(truth, 1, listOf(0)))
    }

    @Test
    fun representedOccurrenceCountMismatch_failsClosed() {
        val truth = AccountDestinationOrderTruth(
            providerTotalCount = 2,
            rawRowCount = 2,
            unresolvedRowCount = 0,
            occurrences = listOf(AccountDestinationOrderOccurrence(-2.75, 0)),
        )

        assertNull(allocate(truth, 1, listOf(0)))
    }

    private fun truth(vararg fsort: Double?): AccountDestinationOrderTruth = AccountDestinationOrderTruth(
        providerTotalCount = fsort.size,
        rawRowCount = fsort.size,
        unresolvedRowCount = 0,
        occurrences = fsort.mapIndexed { index, value ->
            AccountDestinationOrderOccurrence(providerFsort = value, providerPosition = index)
        },
    )
}
