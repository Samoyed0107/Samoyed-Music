package com.wenking.samoyedmusic.feature.localmusic

import java.security.MessageDigest

/**
 * Stateless KGM crypto-version-3, slot-1 byte transform.
 *
 * Algorithm provenance: Unlock Music CLI v0.2.12, commit
 * 61fba401c7ba83e6a0e69a528460f08b9f0f707c, algo/kgm/kgm_v3.go (MIT,
 * Copyright 2020-2021 Unlock Music). This implementation is position-addressable and does not
 * retain a sequential cursor.
 */
internal class KgmV3Transform(cryptoKey: ByteArray) {
    private val slotBox = kugouMd5(byteArrayOf(0x6c, 0x2c, 0x2f, 0x27))
    private val fileBox = kugouMd5(cryptoKey).copyOf(17).also { it[16] = 0x6b }

    init {
        require(cryptoKey.size == CRYPTO_KEY_SIZE) { "KGM V3 crypto key must be 16 bytes" }
    }

    fun transformInPlace(
        bytes: ByteArray,
        offset: Int,
        length: Int,
        logicalPosition: Long,
    ) {
        require(offset >= 0 && length >= 0 && offset <= bytes.size - length) {
            "transform range must be within the byte array"
        }
        require(logicalPosition >= 0L && logicalPosition <= Long.MAX_VALUE - length.toLong()) {
            "logical position must be non-negative and must not overflow"
        }

        repeat(length) { relativeIndex ->
            val position = logicalPosition + relativeIndex
            val byteIndex = offset + relativeIndex
            var value = (bytes[byteIndex].toInt() and 0xff) xor
                (fileBox[(position % fileBox.size).toInt()].toInt() and 0xff)
            value = value xor ((value shl 4) and 0xff)
            value = value xor (slotBox[(position % slotBox.size).toInt()].toInt() and 0xff)
            value = value xor collapsePosition(position)
            bytes[byteIndex] = value.toByte()
        }
    }

    private fun collapsePosition(position: Long): Int =
        ((position and 0xffL) xor
            ((position ushr 8) and 0xffL) xor
            ((position ushr 16) and 0xffL) xor
            ((position ushr 24) and 0xffL)).toInt()

    private fun kugouMd5(input: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("MD5").digest(input)
        return ByteArray(digest.size).also { result ->
            for (index in digest.indices step 2) {
                result[index] = digest[14 - index]
                result[index + 1] = digest[15 - index]
            }
        }
    }

    private companion object {
        const val CRYPTO_KEY_SIZE = 16
    }
}
