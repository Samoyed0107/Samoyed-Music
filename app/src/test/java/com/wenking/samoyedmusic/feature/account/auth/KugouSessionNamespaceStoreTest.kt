package com.wenking.samoyedmusic.feature.account.auth

import com.google.gson.Gson
import com.wenking.samoyedmusic.core.remote.KugouBackend
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class KugouSessionNamespaceStoreTest {
    private val gson = Gson()
    private val standard = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "standard-user"),
        token = "fixture-standard-token",
        protocolProfile = "kugou-standard-android",
        credentialVersion = 7,
    )
    private val lite = AccountCredentialEnvelope(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "lite-user"),
        token = "fixture-lite-token",
        protocolProfile = "synthetic-lite-profile-for-storage-test",
        credentialVersion = 3,
    )

    @Test
    fun namespaces_areStableDistinctImmutableExecutableBackendKeys() {
        assertNotEquals(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)
        assertEquals(KugouBackend.STANDARD, KugouSessionNamespace.STANDARD.backend)
        assertEquals(KugouBackend.LITE, KugouSessionNamespace.LITE.backend)
        assertEquals("standard", KugouSessionNamespace.STANDARD.storageToken)
        assertEquals("lite", KugouSessionNamespace.LITE.storageToken)
        assertEquals(KugouSessionNamespace.STANDARD, KugouSessionNamespace.fromStorageToken("standard"))
        assertEquals(KugouSessionNamespace.LITE, KugouSessionNamespace.fromStorageToken("lite"))
        assertNull(KugouSessionNamespace.fromStorageToken("unknown"))

        val mutableFields = KugouSessionNamespace::class.java.declaredFields.filter { field ->
            !Modifier.isStatic(field.modifiers) && !Modifier.isFinal(field.modifiers)
        }
        assertTrue("Namespace contains mutable instance fields: $mutableFields", mutableFields.isEmpty())
    }

    @Test
    fun explicitLegacyV1StandardEnvelope_loadsOnlyIntoStandardNamespace() {
        val blob = MemoryNamespaceCredentialBlobStore("encrypted:${gson.toJson(standard)}")
        val store = EncryptedAccountCredentialStore(blob, NamespacePrefixCipher(), gson)

        assertEquals(standard, store.load(KugouSessionNamespace.STANDARD))
        assertNull(store.load(KugouSessionNamespace.LITE))
        assertEquals(standard, store.load())
        assertEquals(mapOf(KugouSessionNamespace.STANDARD to standard), store.snapshot())
    }

    @Test
    fun legacyV1Standard_nextLegitimateMutationRewritesV2_withoutCopyingOrLosingStandard() {
        val cipher = RecordingNamespaceCredentialCipher()
        val blob = MemoryNamespaceCredentialBlobStore("encrypted:${gson.toJson(standard)}")
        val store = EncryptedAccountCredentialStore(blob, cipher, gson)

        store.replace(KugouSessionNamespace.LITE, lite)

        assertEquals(standard, store.load(KugouSessionNamespace.STANDARD))
        assertEquals(lite, store.load(KugouSessionNamespace.LITE))
        val migratedPlaintext = requireNotNull(cipher.lastPlaintext)
        assertTrue(migratedPlaintext.contains("\"schemaVersion\":2"))
        assertTrue(migratedPlaintext.contains("\"namespace\":\"standard\""))
        assertTrue(migratedPlaintext.contains("\"namespace\":\"lite\""))
    }

    @Test
    fun legacyV1Standard_compatibilityClearPersistsCurrentFormatEmptySnapshot() {
        val cipher = RecordingNamespaceCredentialCipher()
        val blob = MemoryNamespaceCredentialBlobStore("encrypted:${gson.toJson(standard)}")
        val store = EncryptedAccountCredentialStore(blob, cipher, gson)

        store.clear()

        assertNull(store.load())
        assertNull(store.load(KugouSessionNamespace.LITE))
        val migratedPlaintext = requireNotNull(cipher.lastPlaintext)
        assertTrue(migratedPlaintext.contains("\"schemaVersion\":2"))
        assertTrue(migratedPlaintext.contains("\"credentials\":[]"))
    }

    @Test
    fun legacyEnvelopeWithoutOriginalExplicitStandardProfile_failsClosed() {
        val legacyWithoutProfile = """{"accountIdentity":{"provider":"KUGOU","nativeUserId":"42"},"token":"fixture-token","credentialVersion":1}"""
        val originalBlob = "encrypted:$legacyWithoutProfile"
        val blob = MemoryNamespaceCredentialBlobStore(originalBlob)
        val store = EncryptedAccountCredentialStore(
            blob,
            NamespacePrefixCipher(),
            gson,
        )

        assertThrows(CredentialStoreReadException::class.java) {
            store.load(KugouSessionNamespace.STANDARD)
        }
        assertEquals(originalBlob, blob.read())
    }

    @Test
    fun currentFormat_roundTripsStandardAndLiteTogether() {
        val cipher = RecordingNamespaceCredentialCipher()
        val store = EncryptedAccountCredentialStore(MemoryNamespaceCredentialBlobStore(), cipher, gson)

        store.replace(KugouSessionNamespace.STANDARD, standard)
        store.replace(KugouSessionNamespace.LITE, lite)

        assertEquals(standard, store.load(KugouSessionNamespace.STANDARD))
        assertEquals(lite, store.load(KugouSessionNamespace.LITE))
        assertEquals(
            mapOf(
                KugouSessionNamespace.STANDARD to standard,
                KugouSessionNamespace.LITE to lite,
            ),
            store.snapshot(),
        )
        val plaintext = requireNotNull(cipher.lastPlaintext)
        assertTrue(plaintext.contains("\"schemaVersion\":2"))
        assertTrue(plaintext.indexOf("\"namespace\":\"standard\"") < plaintext.indexOf("\"namespace\":\"lite\""))
    }

    @Test
    fun namespacedWriteAndClear_preserveOtherNamespace() {
        val store = EncryptedAccountCredentialStore(MemoryNamespaceCredentialBlobStore(), NamespacePrefixCipher(), gson)
        store.replace(KugouSessionNamespace.STANDARD, standard)
        store.replace(KugouSessionNamespace.LITE, lite)

        val standard2 = standard.copy(token = "fixture-standard-token-2", credentialVersion = 8)
        store.replace(KugouSessionNamespace.STANDARD, standard2)
        assertEquals(standard2, store.load(KugouSessionNamespace.STANDARD))
        assertEquals(lite, store.load(KugouSessionNamespace.LITE))

        store.clear(KugouSessionNamespace.STANDARD)
        assertNull(store.load(KugouSessionNamespace.STANDARD))
        assertEquals(lite, store.load(KugouSessionNamespace.LITE))

        store.replace(KugouSessionNamespace.STANDARD, standard)
        store.clear(KugouSessionNamespace.LITE)
        assertEquals(standard, store.load(KugouSessionNamespace.STANDARD))
        assertNull(store.load(KugouSessionNamespace.LITE))
    }

    @Test
    fun compatibilityFacade_readWriteClear_areStandardOnly() {
        val store = EncryptedAccountCredentialStore(MemoryNamespaceCredentialBlobStore(), NamespacePrefixCipher(), gson)
        store.replace(KugouSessionNamespace.LITE, lite)

        store.replace(standard)
        assertEquals(standard, store.load())
        assertEquals(lite, store.load(KugouSessionNamespace.LITE))

        store.clear()
        assertNull(store.load())
        assertEquals(lite, store.load(KugouSessionNamespace.LITE))
    }

    @Test
    fun unsupportedFutureSchema_isNotInterpretedAsEmptyStore() {
        val plaintext = """{"schemaVersion":999,"credentials":[]}"""
        val store = EncryptedAccountCredentialStore(
            MemoryNamespaceCredentialBlobStore("encrypted:$plaintext"),
            NamespacePrefixCipher(),
            gson,
        )

        assertThrows(CredentialStoreReadException::class.java) { store.snapshot() }
    }

    @Test
    fun malformedDecryptedPayload_failsClosed_withoutOverwritingRecoverableBlob() {
        val originalBlob = "encrypted:{not-json"
        val blob = MemoryNamespaceCredentialBlobStore(originalBlob)
        val store = EncryptedAccountCredentialStore(blob, NamespacePrefixCipher(), gson)

        assertThrows(CredentialStoreReadException::class.java) { store.snapshot() }
        assertEquals(originalBlob, blob.read())
    }

    @Test
    fun malformedOrUndecryptablePayload_isNotInterpretedAsLogout_andDoesNotLeakCiphertext() {
        val secretCiphertext = "fixture-secret-ciphertext"
        val store = EncryptedAccountCredentialStore(
            MemoryNamespaceCredentialBlobStore(secretCiphertext),
            ThrowingNamespaceCredentialCipher(),
            gson,
        )

        val failure = assertThrows(CredentialStoreReadException::class.java) { store.load() }
        assertFalse(failure.message.orEmpty().contains(secretCiphertext))
    }

    @Test
    fun namespaceProfileContradictions_areRejectedWithoutRewritingCredentialMetadata() {
        val store = EncryptedAccountCredentialStore(MemoryNamespaceCredentialBlobStore(), NamespacePrefixCipher(), gson)

        assertThrows(IllegalArgumentException::class.java) {
            store.replace(KugouSessionNamespace.STANDARD, lite)
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.replace(KugouSessionNamespace.LITE, standard)
        }
        assertEquals("synthetic-lite-profile-for-storage-test", lite.protocolProfile)
        assertEquals("kugou-standard-android", standard.protocolProfile)
    }

    @Test
    fun failedNamespacedReplacement_preservesPreviousCompleteSnapshot() {
        val blob = FailingNamespaceCredentialBlobStore()
        val store = EncryptedAccountCredentialStore(blob, NamespacePrefixCipher(), gson)
        store.replace(KugouSessionNamespace.STANDARD, standard)
        store.replace(KugouSessionNamespace.LITE, lite)
        blob.failNextReplace = true

        assertThrows(IllegalStateException::class.java) {
            store.replace(
                KugouSessionNamespace.STANDARD,
                standard.copy(token = "fixture-new-token", credentialVersion = 8),
            )
        }

        assertEquals(standard, store.load(KugouSessionNamespace.STANDARD))
        assertEquals(lite, store.load(KugouSessionNamespace.LITE))
    }

    @Test
    fun prerequisiteReadFailure_preventsReplacementAndLeavesPreviousBlobUntouched() {
        val originalBlob = "encrypted:${gson.toJson(standard)}"
        val blob = ReadFailingNamespaceCredentialBlobStore(originalBlob)
        val store = EncryptedAccountCredentialStore(blob, NamespacePrefixCipher(), gson)

        assertThrows(IllegalStateException::class.java) {
            store.replace(
                KugouSessionNamespace.STANDARD,
                standard.copy(token = "replacement-must-not-land", credentialVersion = 8),
            )
        }

        assertEquals(originalBlob, blob.rawValue)
        assertEquals(0, blob.replaceCalls)
    }

    @Test
    fun malformedRoot_secretSentinelIsAbsentFromCompleteThrowableChain() {
        val sentinel = "SECRET_TOKEN_SENTINEL_ROOT_9E2C"
        val store = storeForPlaintext("\"$sentinel\"")

        val failure = assertThrows(CredentialStoreReadException::class.java) { store.snapshot() }

        assertFalse(throwableDiagnosticText(failure).contains(sentinel))
    }

    @Test
    fun malformedCredentialScalar_secretSentinelIsAbsentFromCompleteThrowableChain() {
        val sentinel = "SECRET_TOKEN_SENTINEL_SCALAR_4A77"
        val store = storeForPlaintext(
            currentPayload(
                standardCredentialJson(credentialVersionJson = "\"$sentinel\""),
            ),
        )

        val failure = assertThrows(CredentialStoreReadException::class.java) { store.snapshot() }

        assertFalse(throwableDiagnosticText(failure).contains(sentinel))
    }

    @Test
    fun schemaVersion_requiresStrictIntegralJsonNumberAndSupportedValue() {
        assertEquals(standard, storeForPlaintext(currentPayload(standardCredentialJson(), "2")).load())

        listOf("999", "2.5", "\"2\"", "[2]", "4294967298").forEach { schemaVersionJson ->
            assertThrows("schemaVersion=$schemaVersionJson", CredentialStoreReadException::class.java) {
                storeForPlaintext(currentPayload(standardCredentialJson(), schemaVersionJson)).snapshot()
            }
        }
    }

    @Test
    fun v2LookingRootMissingSchemaVersion_isNotReinterpretedAsLegacy() {
        val failure = assertThrows(CredentialStoreReadException::class.java) {
            storeForPlaintext("""{"credentials":[]}""").snapshot()
        }

        assertEquals("Credential store schema version is missing.", failure.message)
    }

    @Test
    fun credentialVersion_mustBeExplicitStrictIntegralJsonNumber() {
        val missingCredentialVersion = standardCredentialJson(credentialVersionJson = null)
        val stringCredentialVersion = standardCredentialJson(credentialVersionJson = "\"7\"")
        val fractionalCredentialVersion = standardCredentialJson(credentialVersionJson = "7.5")
        val overflowCredentialVersion = standardCredentialJson(credentialVersionJson = "9223372036854775808")

        listOf(
            missingCredentialVersion,
            stringCredentialVersion,
            fractionalCredentialVersion,
            overflowCredentialVersion,
        ).forEach { credentialJson ->
            assertThrows(CredentialStoreReadException::class.java) {
                storeForPlaintext(currentPayload(credentialJson)).snapshot()
            }
        }
    }

    private fun storeForPlaintext(plaintext: String): EncryptedAccountCredentialStore =
        EncryptedAccountCredentialStore(
            MemoryNamespaceCredentialBlobStore("encrypted:$plaintext"),
            NamespacePrefixCipher(),
            gson,
        )

    private fun currentPayload(
        credentialJson: String,
        schemaVersionJson: String = "2",
    ): String = """{"schemaVersion":$schemaVersionJson,"credentials":[{"namespace":"standard","credential":$credentialJson}]}"""

    private fun standardCredentialJson(credentialVersionJson: String? = "7"): String = buildString {
        append("""{"accountIdentity":{"provider":"KUGOU","nativeUserId":"standard-user"},"token":"fixture-standard-token","protocolProfile":"kugou-standard-android"""")
        if (credentialVersionJson != null) append(",\"credentialVersion\":$credentialVersionJson")
        append('}')
    }

    private fun throwableDiagnosticText(failure: Throwable): String =
        generateSequence(failure) { it.cause }
            .joinToString("\n") { throwable -> "${throwable::class.java.name}:${throwable.message.orEmpty()}" }
}

private class MemoryNamespaceCredentialBlobStore(initial: String? = null) : CredentialBlobStore {
    private var value: String? = initial
    override fun read(): String? = value
    override fun replace(value: String) { this.value = value }
    override fun clear() { value = null }
}

private class FailingNamespaceCredentialBlobStore : CredentialBlobStore {
    private var value: String? = null
    var failNextReplace = false

    override fun read(): String? = value
    override fun replace(value: String) {
        if (failNextReplace) {
            failNextReplace = false
            error("simulated atomic replacement failure")
        }
        this.value = value
    }
    override fun clear() { value = null }
}

private class ReadFailingNamespaceCredentialBlobStore(initial: String) : CredentialBlobStore {
    var rawValue: String = initial
        private set
    var replaceCalls: Int = 0
        private set

    override fun read(): String? = error("simulated existing credential blob read failure")

    override fun replace(value: String) {
        replaceCalls += 1
        rawValue = value
    }

    override fun clear() = Unit
}

private class NamespacePrefixCipher : CredentialEnvelopeCipher {
    override fun encrypt(plaintext: String): String = "encrypted:$plaintext"
    override fun decrypt(ciphertext: String): String {
        require(ciphertext.startsWith("encrypted:"))
        return ciphertext.removePrefix("encrypted:")
    }
}

private class RecordingNamespaceCredentialCipher : CredentialEnvelopeCipher {
    var lastPlaintext: String? = null
    override fun encrypt(plaintext: String): String {
        lastPlaintext = plaintext
        return "encrypted:$plaintext"
    }
    override fun decrypt(ciphertext: String): String = ciphertext.removePrefix("encrypted:")
}

private class ThrowingNamespaceCredentialCipher : CredentialEnvelopeCipher {
    override fun encrypt(plaintext: String): String = error("unused")
    override fun decrypt(ciphertext: String): String = error("simulated keystore/decryption failure")
}
