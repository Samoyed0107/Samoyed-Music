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
    fun collectionMutationUiContext_admitsOnlySelectedNamespace_withoutWideningBroadPrivateWrites() {
        val standard = context(KugouSessionNamespace.STANDARD, "same-user")
        val lite = context(KugouSessionNamespace.LITE, "same-user")
        assertTrue(accountCollectionMutationUiContextOrNull(KugouBackend.STANDARD, standard) === standard)
        assertTrue(accountCollectionMutationUiContextOrNull(KugouBackend.LITE, lite) === lite)
        assertEquals(null, accountCollectionMutationUiContextOrNull(KugouBackend.LITE, standard))
        assertEquals(null, accountCollectionMutationUiContextOrNull(KugouBackend.STANDARD, lite))
        assertEquals(null, accountCollectionMutationUiContextOrNull(
            KugouBackend.LITE,
            lite.copy(sessionGeneration = standard.sessionGeneration),
        ))
        assertEquals(null, accountCollectionMutationUiContextOrNull(KugouBackend.LITE, null))
        assertEquals(null, accountPrivateAuthorityOrNull(KugouBackend.LITE, lite))
    }

    @Test
    fun liteCollectionWriteAuthority_isPurposeEndpointIdentityAndGenerationBound_withoutBuildTypeGate() {
        val lite = context(KugouSessionNamespace.LITE, "user-a")
        val admission = LiteAccountCollectionWriteAdmission(
            accountIdentity = lite.accountIdentity,
            sessionGeneration = lite.sessionGeneration,
            contract = LITE_V4_CREATE_OWNED_CONTRACT,
        )
        val createOnlyGate = LiteAccountCollectionWriteProviderGate(
            releaseAcceptedContracts = setOf(LITE_V4_CREATE_OWNED_CONTRACT),
        )
        assertTrue(accountLiteCollectionWriteAuthorityOrNull(KugouBackend.LITE, lite, admission, createOnlyGate) === lite)
        assertEquals(
            null,
            accountLiteCollectionWriteAuthorityOrNull(
                KugouBackend.LITE, lite,
                admission.copy(contract = LITE_V4_SAVE_PLAYLIST_CONTRACT),
                createOnlyGate,
            ),
        )

        val productionGate = LiteAccountCollectionWriteProviderGate.PRODUCTION
        assertTrue(
            accountLiteCollectionWriteAuthorityOrNull(
                KugouBackend.LITE, lite,
                admission.copy(contract = LITE_V4_SAVE_PLAYLIST_CONTRACT),
                productionGate,
            ) === lite,
        )
        assertEquals(null, accountLiteCollectionWriteAuthorityOrNull(KugouBackend.LITE, null, admission, productionGate))
        assertEquals(null, accountLiteCollectionWriteAuthorityOrNull(KugouBackend.STANDARD, lite, admission, productionGate))
        assertEquals(
            null,
            accountLiteCollectionWriteAuthorityOrNull(
                KugouBackend.LITE,
                lite.copy(sessionNamespace = KugouSessionNamespace.STANDARD),
                admission, productionGate,
            ),
        )
        assertEquals(
            null,
            accountLiteCollectionWriteAuthorityOrNull(
                KugouBackend.LITE, lite,
                admission.copy(accountIdentity = AccountIdentity(AccountProvider.KUGOU, "user-b")),
                productionGate,
            ),
        )
        assertEquals(
            null,
            accountLiteCollectionWriteAuthorityOrNull(
                KugouBackend.LITE, lite,
                admission.copy(sessionGeneration = SessionGeneration(2, KugouSessionNamespace.LITE)),
                productionGate,
            ),
        )
        assertEquals(
            null,
            accountLiteCollectionWriteAuthorityOrNull(
                KugouBackend.LITE, lite,
                admission.copy(contract = LITE_V5_SAVE_PLAYLIST_CANDIDATE_CONTRACT),
                productionGate,
            ),
        )
        assertEquals(
            null,
            accountLiteCollectionWriteAuthorityOrNull(
                KugouBackend.LITE, lite,
                admission.copy(
                    contract = LiteAccountCollectionWriteContract(
                        LiteAccountCollectionWriteOperation.CreateOwned,
                        "/unsupported",
                    ),
                ),
                productionGate,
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
