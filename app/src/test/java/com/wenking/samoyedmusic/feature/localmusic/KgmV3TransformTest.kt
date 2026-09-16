package com.wenking.samoyedmusic.feature.localmusic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class KgmV3TransformTest {
    private val cryptoKey = ByteArray(16) { it.toByte() }
    private val encrypted = ByteArray(96) { it.toByte() }
    private val expectedDecoded = byteArrayOf(
        0xf6.toByte(), 0xdb.toByte(), 0x8a.toByte(), 0x3e, 0xf4.toByte(), 0x68,
        0xef.toByte(), 0xd2.toByte(), 0x5a, 0x50, 0xa0.toByte(), 0x3b, 0x54, 0x3c,
        0x3b, 0xa4.toByte(), 0xcf.toByte(), 0x11, 0x18, 0x3b, 0xf2.toByte(),
        0xd2.toByte(), 0x0c, 0xd1.toByte(), 0xe6.toByte(), 0xa4.toByte(), 0x72,
        0xee.toByte(), 0xe7.toByte(), 0x32, 0x90.toByte(), 0xcf.toByte(),
        0xc5.toByte(), 0x28, 0xd2.toByte(), 0xa9.toByte(), 0xf7.toByte(),
        0xd4.toByte(), 0xb6.toByte(), 0x32, 0xe5.toByte(), 0x18, 0x86.toByte(),
        0x3c, 0x32, 0x81.toByte(), 0x9e.toByte(), 0x64, 0xae.toByte(), 0x22,
        0xeb.toByte(), 0x63, 0x65, 0xd1.toByte(), 0xb0.toByte(), 0x88.toByte(),
        0x06, 0x1b, 0x3a, 0xc8.toByte(), 0xe0.toByte(), 0x54, 0x2d, 0x6a, 0x05,
        0x49, 0xe1.toByte(), 0x5a, 0xaf.toByte(), 0x43, 0xb5.toByte(), 0x8e.toByte(),
        0xbc.toByte(), 0xf8.toByte(), 0x39, 0x74, 0x14, 0x86.toByte(), 0xf8.toByte(),
        0xd9.toByte(), 0x0b, 0xe2.toByte(), 0x8a.toByte(), 0x50, 0x96.toByte(),
        0x89.toByte(), 0x27, 0x8b.toByte(), 0xba.toByte(), 0x42, 0xda.toByte(),
        0x77, 0xa8.toByte(), 0x72, 0x2a, 0x0c,
    )

    @Test
    fun auditedReferenceVectorDecodesExactlyAndDeterministically() {
        val first = encrypted.copyOf()
        val second = encrypted.copyOf()
        val transform = KgmV3Transform(cryptoKey)

        transform.transformInPlace(first, offset = 0, length = first.size, logicalPosition = 0L)
        transform.transformInPlace(second, offset = 0, length = second.size, logicalPosition = 0L)

        assertArrayEquals(expectedDecoded, first)
        assertArrayEquals(first, second)
    }

    @Test
    fun chunkedDecodeEqualsWholeDecodeWhenEachChunkUsesAbsoluteLogicalPosition() {
        val whole = encrypted.copyOf()
        val chunked = encrypted.copyOf()
        val transform = KgmV3Transform(cryptoKey)

        transform.transformInPlace(whole, 0, whole.size, 0L)
        transform.transformInPlace(chunked, 0, 7, 0L)
        transform.transformInPlace(chunked, 7, 34, 7L)
        transform.transformInPlace(chunked, 41, chunked.size - 41, 41L)

        assertArrayEquals(expectedDecoded, whole)
        assertArrayEquals(whole, chunked)
    }

    @Test
    fun nonMonotonicRandomAccessRangesMatchSequentialReference() {
        val transform = KgmV3Transform(cryptoKey)
        val ranges = listOf(38 until 61, 3 until 17, 88 until 96, 38 until 61, 17 until 38)

        ranges.forEach { range ->
            val decodedRange = encrypted.copyOfRange(range.first, range.last + 1)
            transform.transformInPlace(
                decodedRange,
                offset = 0,
                length = decodedRange.size,
                logicalPosition = range.first.toLong(),
            )

            assertArrayEquals(
                expectedDecoded.copyOfRange(range.first, range.last + 1),
                decodedRange,
            )
        }
    }

    @Test
    fun transformRejectsInvalidRangesAndNegativeLogicalPositions() {
        val transform = KgmV3Transform(cryptoKey)

        assertThrows(IllegalArgumentException::class.java) {
            transform.transformInPlace(ByteArray(4), offset = -1, length = 1, logicalPosition = 0L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            transform.transformInPlace(ByteArray(4), offset = 3, length = 2, logicalPosition = 0L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            transform.transformInPlace(ByteArray(4), offset = 0, length = 1, logicalPosition = -1L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            KgmV3Transform(ByteArray(15))
        }
    }
}
