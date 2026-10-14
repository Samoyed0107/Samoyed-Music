package com.wenking.samoyedmusic.core.lite

import java.nio.charset.StandardCharsets.US_ASCII
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Independently implemented Lite 5.2.9 generateDF/decryptDFResult wire cryptography.
 *
 * Authority: pinned APK 509df2c4...32b52c4, ARM32 libj.so generateDF (0x15f0c),
 * generateKey (0x12b74), f8 (0x13714), f1 (0x13a48), h14 (0x13e24).
 * R10 fresh JNI differential vectors cover RSA, UTF-8, AES padding and response keys.
 * Only protocol constants and platform JCA/JCE are used; no original executable code.
 */
class SamoyedLite529JceNativeRuntime internal constructor(private val random: SecureRandom) : Lite529NativeRuntime {
    constructor() : this(SecureRandom())

    override fun generate(descriptorUtf8: ByteArray): Lite529NativeMaterial {
        require(descriptorUtf8.isNotEmpty()) { "Lite descriptor must be non-empty" }
        // Original r(): RAND_bytes(4), native little-endian unsigned word, modulo 62.
        val word = ByteArray(4)
        val seed = ByteArray(6) {
            random.nextBytes(word)
            val unsigned = (word[0].toLong() and 255) or
                ((word[1].toLong() and 255) shl 8) or
                ((word[2].toLong() and 255) shl 16) or
                ((word[3].toLong() and 255) shl 24)
            ALPHABET[(unsigned % ALPHABET.length).toInt()].code.toByte()
        }
        val digestAscii = lowerHex(MessageDigest.getInstance("MD5").digest(seed)).toByteArray(US_ASCII)
        val key = SecretKeySpec(digestAscii.copyOfRange(0, 16), "AES")
        val iv = IvParameterSpec(digestAscii.copyOfRange(16, 32))
        val rsaPlaintext = "{\"aes\":\"".toByteArray(US_ASCII) + seed + "\"}".toByteArray(US_ASCII)
        // Explicit PKCS#1 v1.5 EME keeps every random draw under SecureRandom on Android too.
        // Some Conscrypt providers ignore Cipher.init's RNG for native RSA padding.
        val encodedMessage = pkcs1Encode(rsaPlaintext)
        val rsa = Cipher.getInstance("RSA/ECB/NoPadding")
        rsa.init(Cipher.ENCRYPT_MODE, PUBLIC_KEY)
        val p = lowerHex(rsa.doFinal(encodedMessage))
        val encryptedDescriptor = crypt(Cipher.ENCRYPT_MODE, key, iv, descriptorUtf8)
        seed.fill(0)
        word.fill(0)
        digestAscii.fill(0)
        rsaPlaintext.fill(0)
        encodedMessage.fill(0)
        // Each closure owns its own immutable key/IV. No static cache, persistence or lookup by p.
        // The registration owner fences generation/epoch and consumes admission exactly once.
        return Lite529NativeMaterial(
            p = p,
            encryptedDescriptorHex = lowerHex(encryptedDescriptor),
            decryptResponse = { ciphertext ->
                if (ciphertext.isEmpty() || ciphertext.size % 16 != 0) null
                else runCatching { crypt(Cipher.DECRYPT_MODE, key, iv, ciphertext) }.getOrNull()
            },
        )
    }

    private fun pkcs1Encode(message: ByteArray): ByteArray {
        val padding = ByteArray(128 - message.size - 3)
        check(padding.size >= 8)
        random.nextBytes(padding)
        val replacement = ByteArray(1)
        for (i in padding.indices) {
            while (padding[i] == 0.toByte()) {
                random.nextBytes(replacement)
                padding[i] = replacement[0]
            }
        }
        val encoded = byteArrayOf(0, 2) + padding + byteArrayOf(0) + message
        padding.fill(0)
        replacement.fill(0)
        return encoded
    }

    private fun crypt(mode: Int, key: SecretKeySpec, iv: IvParameterSpec, input: ByteArray): ByteArray =
        Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(mode, key, iv)
            doFinal(input)
        }

    private fun lowerHex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (byte in bytes) {
            val unsigned = byte.toInt() and 255
            append(HEX[unsigned ushr 4])
            append(HEX[unsigned and 15])
        }
    }

    private companion object {
        const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
        const val HEX = "0123456789abcdef"
        // X.509 SubjectPublicKeyInfo DER recovered at libj.so VA 0x363af,
        // first 16 bytes XOR mask at 0x36487. Public interoperability authority, not a secret.
        const val SPKI = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB"
        val PUBLIC_KEY = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(SPKI)))
    }
}
