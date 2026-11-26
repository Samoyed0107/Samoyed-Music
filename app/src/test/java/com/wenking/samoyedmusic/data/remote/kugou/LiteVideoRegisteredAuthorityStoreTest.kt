package com.wenking.samoyedmusic.data.remote.kugou

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteVideoRegisteredAuthorityStoreTest {
    @Test
    fun independentGenerationCountersAlwaysChangeTheContentBoundLeaseNamespace() {
        val baseline = valid.copy(generation = 5L, recoveryGeneration = 2L)
        val current = requireNotNull(baseline.toPlaybackAuthorityOrNull())
        val recovered = requireNotNull(baseline.copy(recoveryGeneration = 3L).toPlaybackAuthorityOrNull())
        val regenerated = requireNotNull(baseline.copy(generation = 6L).toPlaybackAuthorityOrNull())
        assertEquals(5L, current.namespaceEpoch)
        assertEquals(5L, recovered.namespaceEpoch)
        assertTrue(current.namespace != recovered.namespace)
        assertTrue(current.namespace != regenerated.namespace)
        assertEquals(current.namespace, baseline.toPlaybackAuthorityOrNull()!!.namespace)
        assertTrue(current.namespace != baseline.copy(dfid = "REPLACED_DFID").toPlaybackAuthorityOrNull()!!.namespace)
        val anonymous = baseline.copy(dfid = "-")
        assertTrue(anonymous.toAnonymousPlaybackAuthorityOrNull()!!.namespace !=
            anonymous.copy(recoveryGeneration = 3L).toAnonymousPlaybackAuthorityOrNull()!!.namespace)
    }

    private val valid = LiteVideoRegisteredIdentity(
        installUuid = "install-r6-0001",
        generation = 7L,
        credentialEpoch = 3L,
        dfid = "REGISTERED_DFID.R6_0001",
        mid = "12345678901234567890123456789012",
        midProvenance = "SOURCE_VERIFIED_SAMOYED",
    )

    @Test
    fun acceptedRegistrationSnapshotBecomesFreshTypedLiteVideoAuthority() {
        val authority = requireNotNull(valid.toPlaybackAuthorityOrNull())
        assertEquals(LiteVideoBackend.LITE, authority.deviceContext.backend)
        assertEquals(LiteVideoContextKind.REGISTERED_LITE_529, authority.deviceContext.kind)
        assertEquals(
            LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            authority.deviceContext.endpointProfile,
        )
        assertEquals(valid.mid, authority.deviceContext.mid)
        assertEquals(valid.dfid, authority.deviceContext.dfid)
        assertTrue(authority.namespace.startsWith("samoyed-lite-529:${valid.installUuid}:"))
        assertEquals(valid.generation, authority.namespaceEpoch)
        assertEquals(valid.installUuid, authority.credentialSubject)
        assertEquals(valid.credentialEpoch, authority.credentialEpoch)
    }

    @Test
    fun partialUnverifiedOrResetRegistrationStateNeverBecomesPlaybackAuthority() {
        assertTrue(valid.copy(midProvenance = "UNKNOWN").toPlaybackAuthorityOrNull() != null)
        assertNull(valid.copy(mid = "not-decimal").toPlaybackAuthorityOrNull())
        assertNull(valid.copy(dfid = "-").toPlaybackAuthorityOrNull())
        assertNull(valid.copy(dfid = "bad dfid").toPlaybackAuthorityOrNull())
        assertEquals(LiteVideoContextKind.ANONYMOUS_LITE_529,
            valid.copy(dfid = "bad dfid").toAnonymousPlaybackAuthorityOrNull()?.deviceContext?.kind)
        assertNull(valid.copy(installUuid = "").toPlaybackAuthorityOrNull())
        assertTrue(valid.copy(generation = 0L).toPlaybackAuthorityOrNull() != null)
        assertNull(valid.copy(credentialEpoch = -1L).toPlaybackAuthorityOrNull())
    }

    @Test
    fun absentDfidAllowsSourceDerivedAnonymousLiteAuthorityOnFreshInstall() {
        val absent = valid.copy(dfid = null)
        val authority = requireNotNull(absent.toAnonymousPlaybackAuthorityOrNull())
        assertEquals(LiteVideoContextKind.ANONYMOUS_LITE_529, authority.deviceContext.kind)
        assertEquals(absent.mid, authority.deviceContext.mid)
        assertEquals("-", authority.deviceContext.dfid)
        assertTrue(authority.namespace.startsWith("samoyed-lite-529-anonymous:${absent.installUuid}:"))
        assertTrue(authority.namespace != requireNotNull(valid.toPlaybackAuthorityOrNull()).namespace)
        assertNull(absent.toPlaybackAuthorityOrNull())
        assertNull(valid.toAnonymousPlaybackAuthorityOrNull())
        assertEquals(com.wenking.samoyedmusic.core.lite.Lite529MidDeriver.privacyDenied(), absent.copy(midProvenance = "UNKNOWN").toAnonymousPlaybackAuthorityOrNull()?.deviceContext?.mid)
        assertTrue(absent.copy(mid = "not-decimal").toAnonymousPlaybackAuthorityOrNull() != null)
        assertTrue(valid.copy(mid = "not-decimal").toAnonymousPlaybackAuthorityOrNull() != null)
        assertEquals(
            LiteVideoContextKind.ANONYMOUS_LITE_529,
            requireNotNull(absent.copy(dfid = "-").toAnonymousPlaybackAuthorityOrNull()).deviceContext.kind,
        )
    }

    @Test
    fun authorityStillMatchesOnlyExactSelectionEpochAndNamespace() {
        val authority = requireNotNull(valid.toPlaybackAuthorityOrNull())
        val selection = LiteVideoMvSelection(
            mvId = LiteSearchMvId.fromNumber(
                117613,
                LiteVideoBackend.LITE,
                LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF,
            ),
            searchMkvHash = LiteSearchMvHash(
                LiteVideoBackend.LITE,
                "3B1F32C55F9774501794213C09168A18",
            ),
            role = LiteVideoRenditionRole.Mp4Sd,
            endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            namespace = authority.namespace,
            namespaceEpoch = authority.namespaceEpoch,
            credentialSubject = authority.credentialSubject,
            credentialEpoch = authority.credentialEpoch,
        )
        assertTrue(authority.matches(selection))
        assertTrue(!authority.matches(selection.copy(credentialEpoch = selection.credentialEpoch + 1L)))
        assertTrue(!valid.copy(generation = valid.generation + 1).toPlaybackAuthorityOrNull()!!.matches(selection))
        assertTrue(!valid.copy(dfid = "REPLACED_DFID").toPlaybackAuthorityOrNull()!!.matches(selection))
        assertTrue(!valid.copy(mid = "92345678901234567890123456789012").toPlaybackAuthorityOrNull()!!.matches(selection))
        assertEquals(authority.namespace, valid.toPlaybackAuthorityOrNull()!!.namespace)
    }
}
