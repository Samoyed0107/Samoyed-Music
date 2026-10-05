package com.wenking.samoyedmusic.feature.account.auth

import android.util.AtomicFile
import com.google.gson.Gson
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidCredentialBlobStoreHardeningTest {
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
    fun missingCredentialFile_isValidEmptyStorage() {
        val root = Files.createTempDirectory("samoyed-credential-missing").toFile()
        val file = File(root, "credentials.enc")

        assertFalse(file.exists())
        assertNull(atomicCredentialBlobStore(file).read())
    }

    @Test
    fun existingCredentialPathReadFailure_failsClosedAndDoesNotDeleteStorage() {
        val existingDirectory = Files.createTempDirectory("samoyed-credential-read-failure").toFile()
        assertTrue(existingDirectory.exists())

        assertThrows(CredentialStoreReadException::class.java) {
            atomicCredentialBlobStore(existingDirectory).read()
        }

        assertTrue(existingDirectory.exists())
    }

    @Test
    fun observedCredentialFileThenFileNotFoundRace_failsClosedEvenIfFileLaterAppearsAbsent() {
        val root = Files.createTempDirectory("samoyed-credential-disappearing-read").toFile()
        val harness = DisappearingCredentialReadHarness(root)

        val failure = assertThrows(CredentialStoreReadException::class.java) {
            harness.blobStore.read()
        }

        assertEquals(1, harness.existsCalls.get())
        assertFalse(harness.file.exists())
        assertEquals(2, harness.existsCalls.get())
        assertNull(failure.cause)
        assertFalse(failure.message.orEmpty().contains(DisappearingCredentialReadHarness.SECRET_FAILURE_SENTINEL))
    }

    @Test
    fun disappearingCredentialPrerequisiteRead_preventsReplacementWrite() {
        val root = Files.createTempDirectory("samoyed-credential-disappearing-replace").toFile()
        val harness = DisappearingCredentialReadHarness(root)
        val recordingBlob = ReplaceRecordingCredentialBlobStore(harness.blobStore)
        val store = EncryptedAccountCredentialStore(recordingBlob, FirstEncryptGateCipher(), gson)

        assertThrows(CredentialStoreReadException::class.java) {
            store.replace(KugouSessionNamespace.STANDARD, standard)
        }

        assertEquals(0, recordingBlob.replaceCalls)
    }

    @Test
    fun disappearingCredentialPrerequisiteRead_preventsClearFromTreatingNamespaceAsAbsent() {
        val root = Files.createTempDirectory("samoyed-credential-disappearing-clear").toFile()
        val harness = DisappearingCredentialReadHarness(root)
        val recordingBlob = ReplaceRecordingCredentialBlobStore(harness.blobStore)
        val store = EncryptedAccountCredentialStore(recordingBlob, FirstEncryptGateCipher(), gson)

        assertThrows(CredentialStoreReadException::class.java) {
            store.clear(KugouSessionNamespace.STANDARD)
        }

        assertEquals(0, recordingBlob.replaceCalls)
    }

    @Test
    fun directDotAndParentAliases_shareOneProcessAuthorityKey() {
        val root = Files.createTempDirectory("samoyed-credential-alias").toFile()
        val nested = File(root, "nested").apply { mkdirs() }
        val direct = File(root, "credentials.enc")
        val dotAlias = File(root, "./credentials.enc")
        val parentAlias = File(nested, "../credentials.enc")

        val directKey = atomicCredentialBlobStore(direct).processAuthorityKey

        assertEquals(directKey, atomicCredentialBlobStore(dotAlias).processAuthorityKey)
        assertEquals(directKey, atomicCredentialBlobStore(parentAlias).processAuthorityKey)
    }

    @Test
    fun canonicalizationFailure_failsClosedInsteadOfUsingAliasProneFallback() {
        val root = Files.createTempDirectory("samoyed-credential-canonical-failure").toFile()
        val failingFile = object : File(root, "credentials.enc") {
            override fun getCanonicalFile(): File = throw IOException("synthetic canonicalization failure")
        }

        assertThrows(CredentialStoreReadException::class.java) {
            atomicCredentialBlobStore(failingFile).processAuthorityKey
        }
    }

    @Test
    fun aliasedStoreInstances_serializeReadModifyWriteAndRetainBothNamespaces() {
        val root = Files.createTempDirectory("samoyed-credential-concurrency").toFile()
        val direct = File(root, "credentials.enc")
        val alias = File(root, "./credentials.enc")
        val cipher = FirstEncryptGateCipher()
        val standardStore = EncryptedAccountCredentialStore(AliasedFileCredentialBlobStore(direct), cipher, gson)
        val liteStore = EncryptedAccountCredentialStore(AliasedFileCredentialBlobStore(alias), cipher, gson)

        val failures = ConcurrentLinkedQueue<Throwable>()
        val first = Thread {
            runCatching { standardStore.replace(KugouSessionNamespace.STANDARD, standard) }
                .onFailure(failures::add)
        }
        val second = Thread {
            runCatching { liteStore.replace(KugouSessionNamespace.LITE, lite) }
                .onFailure(failures::add)
        }
        first.start()
        assertTrue(cipher.firstEncryptEntered.await(5, TimeUnit.SECONDS))

        second.start()
        val secondEnteredBeforeFirstReleased = cipher.secondEncryptEntered.await(500, TimeUnit.MILLISECONDS)
        cipher.releaseFirstEncrypt.countDown()
        first.join(5_000)
        second.join(5_000)

        assertFalse("Aliased stores entered encryption concurrently.", secondEnteredBeforeFirstReleased)
        assertFalse(first.isAlive)
        assertFalse(second.isAlive)
        assertTrue("Aliased writer failed: $failures", failures.isEmpty())
        val reopened = EncryptedAccountCredentialStore(AliasedFileCredentialBlobStore(direct), cipher, gson)
        assertEquals(
            mapOf(
                KugouSessionNamespace.STANDARD to standard,
                KugouSessionNamespace.LITE to lite,
            ),
            reopened.snapshot(),
        )
    }

    private fun atomicCredentialBlobStore(file: File): CredentialBlobStore =
        AtomicFileCredentialBlobStore(AtomicFile(file))
}

internal class DisappearingCredentialReadHarness(root: File) {
    val existsCalls = AtomicInteger(0)
    val file: File = object : File(root, "credentials.enc") {
        override fun exists(): Boolean = existsCalls.incrementAndGet() == 1
    }
    private val storage = object : AtomicFile(file) {
        override fun openRead(): FileInputStream =
            throw FileNotFoundException(SECRET_FAILURE_SENTINEL)
    }
    val blobStore: CredentialBlobStore = AtomicFileCredentialBlobStore(storage)

    companion object {
        const val SECRET_FAILURE_SENTINEL = "SECRET_CREDENTIAL_PATH_SENTINEL_F1"
    }
}

private class ReplaceRecordingCredentialBlobStore(
    private val delegate: CredentialBlobStore,
) : CredentialBlobStore {
    override val processAuthorityKey: String = delegate.processAuthorityKey
    var replaceCalls = 0

    override fun read(): String? = delegate.read()

    override fun replace(value: String) {
        replaceCalls += 1
        error("Replacement must not occur after a failed prerequisite read.")
    }

    override fun clear() = delegate.clear()
}

private class AliasedFileCredentialBlobStore(private val file: File) : CredentialBlobStore {
    override val processAuthorityKey: String = credentialFileProcessAuthorityKey(file)

    override fun read(): String? = if (file.exists()) file.readText() else null

    override fun replace(value: String) {
        file.writeText(value)
    }

    override fun clear() {
        file.delete()
    }
}

private class FirstEncryptGateCipher : CredentialEnvelopeCipher {
    val firstEncryptEntered = CountDownLatch(1)
    val secondEncryptEntered = CountDownLatch(1)
    val releaseFirstEncrypt = CountDownLatch(1)
    private val encryptCalls = AtomicInteger(0)

    override fun encrypt(plaintext: String): String {
        when (encryptCalls.incrementAndGet()) {
            1 -> {
                firstEncryptEntered.countDown()
                check(releaseFirstEncrypt.await(5, TimeUnit.SECONDS)) { "Timed out waiting to release first encryption." }
            }
            2 -> secondEncryptEntered.countDown()
        }
        return "encrypted:$plaintext"
    }

    override fun decrypt(ciphertext: String): String {
        require(ciphertext.startsWith("encrypted:"))
        return ciphertext.removePrefix("encrypted:")
    }
}
