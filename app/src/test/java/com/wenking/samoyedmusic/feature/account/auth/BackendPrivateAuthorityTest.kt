package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackendPrivateAuthorityTest {
    @Test
    fun liteSelected_neverAdmitsStandardPrivateAuthority() {
        assertFalse(accountPrivateAuthorityAvailable(KugouBackend.LITE))
    }

    @Test
    fun privateAuthorityValue_isFailClosedForLite_andPreservedForStandard() {
        val marker = "standard-private-authority"
        assertEquals(marker, accountPrivateAuthorityOrNull(KugouBackend.STANDARD, marker))
        assertEquals(null, accountPrivateAuthorityOrNull(KugouBackend.LITE, marker))
    }

    @Test
    fun standardSelected_behaviorIsUnchanged() {
        assertTrue(accountPrivateAuthorityAvailable(KugouBackend.STANDARD))
        val marker = Any()
        assertTrue(accountPrivateAuthorityOrNull(KugouBackend.STANDARD, marker) === marker)
    }

    @Test
    fun collectionReadAuthority_admitsLiteWithoutWideningPrivateWrites() {
        val marker = Any()
        assertTrue(accountCollectionReadAuthorityOrNull(KugouBackend.STANDARD, marker) === marker)
        assertTrue(accountCollectionReadAuthorityOrNull(KugouBackend.LITE, marker) === marker)
        assertFalse(accountPrivateAuthorityAvailable(KugouBackend.LITE))
        assertEquals(null, accountPrivateAuthorityOrNull(KugouBackend.LITE, marker))
    }
}
