package com.wenking.samoyedmusic.feature.account.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonParser
import java.io.File
import java.io.FileNotFoundException
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class NoBackupInstallDeviceIdentityStore(
    context: Context,
    private val gson: Gson = Gson(),
) : InstallDeviceIdentityStore {
    private val storage = AtomicFile(File(context.noBackupFilesDir, FILE_NAME))
    override val processAuthorityKey: String = "no-backup-file:${storage.baseFile.absolutePath}"

    override fun load(): InstallDeviceIdentity? = storage.readUtf8OrNull()
        ?.let { encoded -> runCatching { gson.fromJson(encoded, InstallDeviceIdentity::class.java) }.getOrNull() }

    override fun replace(identity: InstallDeviceIdentity) {
        storage.replaceUtf8(gson.toJson(identity))
    }

    private companion object {
        const val FILE_NAME = "samoyed_install_device_identity_v1.json"
    }
}

interface CredentialBlobStore {
    val processAuthorityKey: String
        get() = "credential-blob:${System.identityHashCode(this)}"

    fun read(): String?
    fun replace(value: String)
    fun clear()
}

interface CredentialEnvelopeCipher {
    fun encrypt(plaintext: String): String
    fun decrypt(ciphertext: String): String
}

class EncryptedAccountCredentialStore(
    private val blobStore: CredentialBlobStore,
    private val cipher: CredentialEnvelopeCipher,
    private val gson: Gson = Gson(),
) : NamespacedAccountCredentialStore {
    private val mutationLock = CredentialStoreProcessAuthority.lockFor(blobStore.processAuthorityKey)

    override fun load(namespace: KugouSessionNamespace): AccountCredentialEnvelope? =
        synchronized(mutationLock) { readSnapshotLocked()[namespace] }

    override fun snapshot(): Map<KugouSessionNamespace, AccountCredentialEnvelope> =
        synchronized(mutationLock) { readSnapshotLocked().toMap() }

    override fun replace(namespace: KugouSessionNamespace, envelope: AccountCredentialEnvelope) {
        requireNamespaceProfileConsistency(namespace, envelope)
        synchronized(mutationLock) {
            val updated = readSnapshotLocked()
            updated[namespace] = envelope
            writeSnapshotLocked(updated)
        }
    }

    override fun clear(namespace: KugouSessionNamespace) {
        synchronized(mutationLock) {
            val updated = readSnapshotLocked()
            if (updated.remove(namespace) == null) return@synchronized
            // Persist an explicit current-format empty snapshot rather than turning a migrated
            // credential back into an ambiguous legacy/absent state.
            writeSnapshotLocked(updated)
        }
    }

    private fun readSnapshotLocked(): LinkedHashMap<KugouSessionNamespace, AccountCredentialEnvelope> {
        val encoded = blobStore.read() ?: return linkedMapOf()
        val plaintext = try {
            cipher.decrypt(encoded)
        } catch (_: Throwable) {
            throw CredentialStoreReadException("Credential store could not be decrypted.")
        }
        return decodePlaintext(plaintext)
    }

    private fun decodePlaintext(plaintext: String): LinkedHashMap<KugouSessionNamespace, AccountCredentialEnvelope> {
        val root = try {
            JsonParser.parseString(plaintext).asJsonObject
        } catch (_: Throwable) {
            throw CredentialStoreReadException("Credential store payload is malformed.")
        }

        if (!root.has("schemaVersion")) {
            if (root.has("credentials")) {
                throw CredentialStoreReadException("Credential store schema version is missing.")
            }
            val rawProfile = root.get("protocolProfile")
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString
            if (rawProfile != STANDARD_CREDENTIAL_PROFILE) {
                throw CredentialStoreReadException("Legacy credential profile cannot be classified safely.")
            }
            val credential = decodeCredential(root.toString())
            requireNamespaceProfileConsistencyForRead(KugouSessionNamespace.STANDARD, credential)
            return linkedMapOf(KugouSessionNamespace.STANDARD to credential)
        }

        val schemaVersion = strictInt(
            element = root.get("schemaVersion"),
            malformedMessage = "Credential store schema version is malformed.",
        )
        if (schemaVersion != CURRENT_STORE_SCHEMA_VERSION) {
            throw CredentialStoreReadException("Unsupported credential store schema version.")
        }

        val credentials = root.get("credentials")
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?: throw CredentialStoreReadException("Credential store credentials collection is malformed.")
        val result = linkedMapOf<KugouSessionNamespace, AccountCredentialEnvelope>()
        try {
            credentials.forEach { element ->
                val entry = element.asJsonObject
                val token = entry.get("namespace")?.asString
                    ?: throw CredentialStoreReadException("Credential store namespace is missing.")
                val namespace = KugouSessionNamespace.fromStorageToken(token)
                    ?: throw CredentialStoreReadException("Credential store namespace is unsupported.")
                if (result.containsKey(namespace)) {
                    throw CredentialStoreReadException("Credential store contains a duplicate namespace.")
                }
                val credentialElement = entry.get("credential")
                    ?: throw CredentialStoreReadException("Credential store credential is missing.")
                val credential = decodeCredential(credentialElement.toString())
                requireNamespaceProfileConsistencyForRead(namespace, credential)
                result[namespace] = credential
            }
        } catch (failure: CredentialStoreReadException) {
            throw failure
        } catch (_: Throwable) {
            throw CredentialStoreReadException("Credential store payload is malformed.")
        }
        return result
    }

    private fun decodeCredential(json: String): AccountCredentialEnvelope {
        val root = try {
            JsonParser.parseString(json).asJsonObject
        } catch (_: Throwable) {
            throw CredentialStoreReadException("Credential envelope is malformed.")
        }
        if (!root.has("credentialVersion")) {
            throw CredentialStoreReadException("Credential envelope credential version is missing.")
        }
        val credentialVersion = strictLong(
            element = root.get("credentialVersion"),
            malformedMessage = "Credential envelope credential version is malformed.",
        )
        if (credentialVersion < 0L) {
            throw CredentialStoreReadException("Credential envelope credential version is malformed.")
        }
        val decoded = try {
            gson.fromJson(root, AccountCredentialEnvelope::class.java)
                ?: throw IllegalArgumentException("Missing credential envelope.")
        } catch (_: Throwable) {
            throw CredentialStoreReadException("Credential envelope is malformed.")
        }
        return try {
            AccountCredentialEnvelope(
                accountIdentity = AccountIdentity(
                    provider = decoded.accountIdentity.provider,
                    nativeUserId = decoded.accountIdentity.nativeUserId,
                ),
                token = decoded.token,
                vipToken = decoded.vipToken,
                protocolProfile = decoded.protocolProfile,
                credentialVersion = credentialVersion,
            )
        } catch (_: Throwable) {
            throw CredentialStoreReadException("Credential envelope is malformed.")
        }
    }

    private fun writeSnapshotLocked(snapshot: Map<KugouSessionNamespace, AccountCredentialEnvelope>) {
        val entries = listOf(KugouSessionNamespace.STANDARD, KugouSessionNamespace.LITE)
            .mapNotNull { namespace ->
                snapshot[namespace]?.let { credential ->
                    requireNamespaceProfileConsistency(namespace, credential)
                    CredentialStoreEntryV2(namespace.storageToken, credential)
                }
            }
        val plaintext = gson.toJson(CredentialStorePayloadV2(CURRENT_STORE_SCHEMA_VERSION, entries))
        val encrypted = cipher.encrypt(plaintext)
        blobStore.replace(encrypted)
    }

    private companion object {
        const val CURRENT_STORE_SCHEMA_VERSION = 2
    }
}

internal class CredentialStoreReadException(
    message: String,
) : IllegalStateException(message)

private data class CredentialStorePayloadV2(
    val schemaVersion: Int,
    val credentials: List<CredentialStoreEntryV2>,
)

private data class CredentialStoreEntryV2(
    val namespace: String,
    val credential: AccountCredentialEnvelope,
)

private fun requireNamespaceProfileConsistency(
    namespace: KugouSessionNamespace,
    credential: AccountCredentialEnvelope,
) {
    require(credential.accountIdentity.provider == AccountProvider.KUGOU) {
        "Credential provider does not match the KuGou session store."
    }
    when (namespace) {
        KugouSessionNamespace.STANDARD -> require(credential.protocolProfile == STANDARD_CREDENTIAL_PROFILE) {
            "Credential profile does not match the Standard session namespace."
        }
        KugouSessionNamespace.LITE -> require(credential.protocolProfile != STANDARD_CREDENTIAL_PROFILE) {
            "Standard credential profile cannot be stored in the Lite session namespace."
        }
        else -> error("Unsupported KuGou session namespace.")
    }
}

private fun requireNamespaceProfileConsistencyForRead(
    namespace: KugouSessionNamespace,
    credential: AccountCredentialEnvelope,
) {
    try {
        requireNamespaceProfileConsistency(namespace, credential)
    } catch (_: IllegalArgumentException) {
        throw CredentialStoreReadException("Credential profile contradicts its session namespace.")
    }
}

private fun strictInt(
    element: com.google.gson.JsonElement?,
    malformedMessage: String,
): Int {
    val primitive = element
        ?.takeIf { it.isJsonPrimitive }
        ?.asJsonPrimitive
        ?.takeIf { it.isNumber }
        ?: throw CredentialStoreReadException(malformedMessage)
    return try {
        primitive.asBigDecimal.intValueExact()
    } catch (_: Throwable) {
        throw CredentialStoreReadException(malformedMessage)
    }
}

private fun strictLong(
    element: com.google.gson.JsonElement?,
    malformedMessage: String,
): Long {
    val primitive = element
        ?.takeIf { it.isJsonPrimitive }
        ?.asJsonPrimitive
        ?.takeIf { it.isNumber }
        ?: throw CredentialStoreReadException(malformedMessage)
    return try {
        primitive.asBigDecimal.longValueExact()
    } catch (_: Throwable) {
        throw CredentialStoreReadException(malformedMessage)
    }
}

private const val STANDARD_CREDENTIAL_PROFILE = "kugou-standard-android"

private object CredentialStoreProcessAuthority {
    // Production ownership is bounded to durable credential-store paths, not per operation.
    // Retaining those few path authorities for the process lifetime preserves one lock per file.
    private val locks = ConcurrentHashMap<String, Any>()

    fun lockFor(key: String): Any = locks.computeIfAbsent(key) { Any() }
}

/**
 * Stores one encrypted, versioned credential snapshot as a single AES-GCM blob in no-backup
 * app-private storage. The snapshot can contain independent Standard and Lite namespaces while
 * retaining the existing file, key alias, cipher format, and atomic replacement contract.
 */
class KeystoreAccountCredentialStore(
    context: Context,
    private val gson: Gson = Gson(),
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : NamespacedAccountCredentialStore {
    private val delegate = EncryptedAccountCredentialStore(
        blobStore = AtomicFileCredentialBlobStore(
            AtomicFile(File(context.noBackupFilesDir, FILE_NAME)),
        ),
        cipher = AndroidKeystoreCredentialCipher(keyAlias),
        gson = gson,
    )

    override fun load(): AccountCredentialEnvelope? = delegate.load()

    override fun replace(envelope: AccountCredentialEnvelope) = delegate.replace(envelope)

    override fun clear() = delegate.clear()

    override fun load(namespace: KugouSessionNamespace): AccountCredentialEnvelope? = delegate.load(namespace)

    override fun replace(namespace: KugouSessionNamespace, envelope: AccountCredentialEnvelope) =
        delegate.replace(namespace, envelope)

    override fun clear(namespace: KugouSessionNamespace) = delegate.clear(namespace)

    override fun snapshot(): Map<KugouSessionNamespace, AccountCredentialEnvelope> = delegate.snapshot()

    private companion object {
        const val FILE_NAME = "samoyed_account_credentials_v1.enc"
        const val DEFAULT_KEY_ALIAS = "samoyed_music_account_credentials_v1"
    }
}

internal class AtomicFileCredentialBlobStore(
    private val storage: AtomicFile,
) : CredentialBlobStore {
    override val processAuthorityKey: String = credentialFileProcessAuthorityKey(storage.baseFile)
    override fun read(): String? = storage.readCredentialUtf8OrNull()
    override fun replace(value: String) = storage.replaceUtf8(value)
    override fun clear() = storage.delete()
}

internal fun credentialFileProcessAuthorityKey(file: File): String {
    val canonicalFile = try {
        file.canonicalFile
    } catch (_: Throwable) {
        throw CredentialStoreReadException("Credential store path could not be canonicalized.")
    }
    return "credential-file:${canonicalFile.path}"
}

private class AndroidKeystoreCredentialCipher(
    private val keyAlias: String,
) : CredentialEnvelopeCipher {
    override fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        cipher.updateAAD(AAD)
        val encrypted = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        return listOf(
            FORMAT_VERSION,
            Base64.encodeToString(cipher.iv, Base64.NO_WRAP),
            Base64.encodeToString(encrypted, Base64.NO_WRAP),
        ).joinToString(":")
    }

    override fun decrypt(ciphertext: String): String {
        val parts = ciphertext.split(':', limit = 3)
        require(parts.size == 3 && parts[0] == FORMAT_VERSION) { "Unsupported credential envelope format." }
        val iv = Base64.decode(parts[1], Base64.NO_WRAP)
        val encrypted = Base64.decode(parts[2], Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
        cipher.updateAAD(AAD)
        return String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
    }

    private fun getOrCreateSecretKey(): SecretKey {
        return synchronized(KEY_LOCK) {
            val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
            (keyStore.getKey(keyAlias, null) as? SecretKey) ?: KeyGenerator
                .getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
                .run {
                    init(
                        KeyGenParameterSpec.Builder(
                            keyAlias,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setRandomizedEncryptionRequired(true)
                            .build(),
                    )
                    generateKey()
                }
        }
    }

    private companion object {
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val FORMAT_VERSION = "v1"
        val AAD = "SamoyedMusic.AccountCredentialEnvelope.v1".toByteArray(StandardCharsets.UTF_8)
        val KEY_LOCK = Any()
    }
}

private fun AtomicFile.readUtf8OrNull(): String? {
    if (!baseFile.exists()) return null
    return runCatching {
        openRead().bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
    }.getOrNull()
}

private fun AtomicFile.readCredentialUtf8OrNull(): String? {
    if (!baseFile.exists()) return null
    return try {
        openRead().bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
    } catch (_: FileNotFoundException) {
        if (!baseFile.exists()) {
            null
        } else {
            throw CredentialStoreReadException("Credential store could not be read.")
        }
    } catch (_: Throwable) {
        throw CredentialStoreReadException("Credential store could not be read.")
    }
}

private fun AtomicFile.replaceUtf8(value: String) {
    val output = startWrite()
    try {
        output.write(value.toByteArray(StandardCharsets.UTF_8))
        finishWrite(output)
    } catch (failure: Throwable) {
        failWrite(output)
        throw failure
    }
}
