package com.wenking.samoyedmusic.feature.account.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import com.google.gson.Gson
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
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
) : AccountCredentialStore {
    override fun load(): AccountCredentialEnvelope? {
        val encoded = blobStore.read() ?: return null
        return runCatching {
            gson.fromJson(cipher.decrypt(encoded), AccountCredentialEnvelope::class.java)
        }.getOrNull()
    }

    override fun replace(envelope: AccountCredentialEnvelope) {
        val encrypted = cipher.encrypt(gson.toJson(envelope))
        blobStore.replace(encrypted)
    }

    override fun clear() {
        blobStore.clear()
    }
}

/**
 * Stores exactly one encrypted credential envelope as a single AES-GCM blob in no-backup
 * app-private storage, so replacement cannot mix fields from different
 * credential generations and uninstall/device transfer cannot restore an orphaned encrypted blob.
 */
class KeystoreAccountCredentialStore(
    context: Context,
    private val gson: Gson = Gson(),
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : AccountCredentialStore {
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

    private companion object {
        const val FILE_NAME = "samoyed_account_credentials_v1.enc"
        const val DEFAULT_KEY_ALIAS = "samoyed_music_account_credentials_v1"
    }
}

private class AtomicFileCredentialBlobStore(
    private val storage: AtomicFile,
) : CredentialBlobStore {
    override fun read(): String? = storage.readUtf8OrNull()
    override fun replace(value: String) = storage.replaceUtf8(value)
    override fun clear() = storage.delete()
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
