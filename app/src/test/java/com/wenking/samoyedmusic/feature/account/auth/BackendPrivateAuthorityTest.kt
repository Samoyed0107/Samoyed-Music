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

    @Test
    fun liteCollectionWriteAuthority_isPurposeEndpointIdentityAndGenerationBound_andProductionGated() {
        val lite = context(KugouSessionNamespace.LITE, "user-a")
        val admission = LiteAccountCollectionWriteAdmission(
            accountIdentity = lite.accountIdentity,
            sessionGeneration = lite.sessionGeneration,
            purpose = LiteAccountCollectionWriteOperation.CreateOwned.purpose,
            endpoint = LiteAccountCollectionWriteOperation.CreateOwned.endpoint,
        )

        assertEquals(
            null,
            accountLiteCollectionWriteAuthorityOrNull(KugouBackend.LITE, lite, admission),
        )
        assertEquals(
            null,
            accountLiteCollectionWriteAuthorityOrNull(KugouBackend.LITE, null, admission),
        )
        val testGate = LiteAccountCollectionWriteProviderGate(
            liveAcceptedOperations = setOf(LiteAccountCollectionWriteOperation.CreateOwned),
        )
        assertTrue(
            accountLiteCollectionWriteAuthorityOrNull(KugouBackend.LITE, lite, admission, testGate) === lite,
        )
        assertEquals(
            null,
            accountLiteCollectionWriteAuthorityOrNull(KugouBackend.STANDARD, lite, admission, testGate),
        )
        assertEquals(
            null,
            accountLiteCollectionWriteAuthorityOrNull(
                KugouBackend.LITE,
                lite.copy(sessionNamespace = KugouSessionNamespace.STANDARD),
                admission,
                testGate,
            ),
        )
        assertEquals(
            null,
            accountLiteCollectionWriteAuthorityOrNull(
                KugouBackend.LITE,
                lite,
                admission.copy(accountIdentity = AccountIdentity(AccountProvider.KUGOU, "user-b")),
                testGate,
            ),
        )
        assertEquals(
            null,
            accountLiteCollectionWriteAuthorityOrNull(
                KugouBackend.LITE,
                lite,
                admission.copy(sessionGeneration = SessionGeneration(2, KugouSessionNamespace.LITE)),
                testGate,
            ),
        )
        assertEquals(
            null,
            accountLiteCollectionWriteAuthorityOrNull(
                KugouBackend.LITE,
                lite,
                admission.copy(purpose = LiteAccountCollectionWriteOperation.SavePlaylist.purpose),
                testGate,
            ),
        )
        assertEquals(
            null,
            accountLiteCollectionWriteAuthorityOrNull(
                KugouBackend.LITE,
                lite,
                admission.copy(endpoint = "/unsupported"),
                testGate,
            ),
        )
        assertFalse(accountPrivateAuthorityAvailable(KugouBackend.LITE))
    }

    @Test
    fun listeningRankReadAuthority_admitsOnlyMatchingSelectedNamespace_withoutWideningBroadPrivateAuthority() {
        val standard = context(KugouSessionNamespace.STANDARD, "same-user")
        val lite = context(KugouSessionNamespace.LITE, "same-user")

        assertTrue(accountListeningRankReadAuthorityOrNull(KugouBackend.STANDARD, standard) === standard)
        assertTrue(accountListeningRankReadAuthorityOrNull(KugouBackend.LITE, lite) === lite)
        assertEquals(null, accountListeningRankReadAuthorityOrNull(KugouBackend.LITE, standard))
        assertEquals(null, accountListeningRankReadAuthorityOrNull(KugouBackend.STANDARD, lite))
        assertFalse(accountPrivateAuthorityAvailable(KugouBackend.LITE))
    }

    @Test
    fun cloudReadAuthority_admitsOnlyMatchingSelectedNamespace_withoutWideningBroadPrivateAuthority() {
        val standard = context(KugouSessionNamespace.STANDARD, "same-user")
        val lite = context(KugouSessionNamespace.LITE, "same-user")

        assertTrue(accountCloudReadAuthorityOrNull(KugouBackend.STANDARD, standard) === standard)
        assertTrue(accountCloudReadAuthorityOrNull(KugouBackend.LITE, lite) === lite)
        assertEquals(null, accountCloudReadAuthorityOrNull(KugouBackend.LITE, standard))
        assertEquals(null, accountCloudReadAuthorityOrNull(KugouBackend.STANDARD, lite))
        assertEquals(
            null,
            accountCloudReadAuthorityOrNull(
                KugouBackend.LITE,
                lite.copy(sessionGeneration = standard.sessionGeneration),
            ),
        )
        assertFalse(accountPrivateAuthorityAvailable(KugouBackend.LITE))
        assertEquals(null, accountPrivateAuthorityOrNull(KugouBackend.LITE, lite))
    }

    private fun context(namespace: KugouSessionNamespace, userId: String) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, userId),
        sessionGeneration = SessionGeneration(1, namespace),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"),
        executor = AuthenticatedRequestExecutor { AuthenticatedResponse(200, "") },
        sessionNamespace = namespace,
    )
}
