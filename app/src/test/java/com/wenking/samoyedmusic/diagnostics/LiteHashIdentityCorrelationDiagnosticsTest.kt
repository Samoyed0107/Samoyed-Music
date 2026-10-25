package com.wenking.samoyedmusic.diagnostics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteHashIdentityCorrelationDiagnosticsTest {
    @Test fun sameMixSongCorrelatesFavoriteSearchRequestAndProviderHashesWithoutExposingValues() {
        LiteHashIdentityCorrelationDiagnostics.clearForTesting()
        val top = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val level2 = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        val search = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val redirected = "cccccccccccccccccccccccccccccccc"

        LiteHashIdentityCorrelationDiagnostics.registerFavorite(
            mixSongId = "9001",
            topLevelHash = top,
            level2Hash = level2,
            selectedHash = level2,
        )
        LiteHashIdentityCorrelationDiagnostics.registerSearch("9001", search)

        val relations = LiteHashIdentityCorrelationDiagnostics.relations(
            mixSongId = "9001",
            requestHash = level2,
            returnedHash = redirected,
            returnedStandardHash = top,
        )

        assertTrue(LiteHashIdentityRelation.FAVORITE_SELECTED_EQ_LEVEL2 in relations)
        assertTrue(LiteHashIdentityRelation.SEARCH_EQ_FAVORITE_TOP in relations)
        assertTrue(LiteHashIdentityRelation.REQUEST_EQ_FAVORITE_LEVEL2 in relations)
        assertTrue(LiteHashIdentityRelation.RETURNED_STD_HASH_EQ_FAVORITE_TOP in relations)
        assertTrue(LiteHashIdentityRelation.RETURNED_STD_HASH_EQ_SEARCH in relations)
        assertTrue(LiteHashIdentityRelation.RETURNED_HASH_EQ_REQUEST !in relations)
    }

    @Test fun favoriteIdentityPresenceRequiresExactMixSongId() {
        LiteHashIdentityCorrelationDiagnostics.clearForTesting()
        LiteHashIdentityCorrelationDiagnostics.registerFavorite(
            mixSongId = "9001",
            topLevelHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            level2Hash = null,
            selectedHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        )

        assertTrue(LiteHashIdentityCorrelationDiagnostics.hasFavoriteIdentity("9001"))
        assertFalse(LiteHashIdentityCorrelationDiagnostics.hasFavoriteIdentity("9002"))
        assertFalse(LiteHashIdentityCorrelationDiagnostics.hasFavoriteIdentity("invalid"))
    }
}
