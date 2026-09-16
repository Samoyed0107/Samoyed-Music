package com.wenking.samoyedmusic.feature.localmusic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class KgmRandomAccessMediaDataSourceTest {
    private val expectedDecoded = byteArrayOf(
        0xf6.toByte(), 0xdb.toByte(), 0x8a.toByte(), 0x3e, 0xf4.toByte(), 0x68,
        0xef.toByte(), 0xd2.toByte(), 0x5a, 0x50, 0xa0.toByte(), 0x3b, 0x54, 0x3c,
        0x3b, 0xa4.toByte(), 0xcf.toByte(), 0x11, 0x18, 0x3b, 0xf2.toByte(),
        0xd2.toByte(), 0x0c, 0xd1.toByte(), 0xe6.toByte(), 0xa4.toByte(), 0x72,
        0xee.toByte(), 0xe7.toByte(), 0x32, 0x90.toByte(), 0xcf.toByte(),
    )

    @Test
    fun logicalReadsMapPastAudioOffsetAndRemainRandomAccessEquivalent() {
        val audioOffset = 64L
        val encryptedPayload = ByteArray(expectedDecoded.size) { it.toByte() }
        val outer = ByteArray(audioOffset.toInt()) { 0x55 } + encryptedPayload
        val source = ByteArrayRandomAccessSource(outer)
        val dataSource = KgmRandomAccessMediaDataSource(
            source = source,
            audioOffset = audioOffset,
            transform = KgmV3Transform(ByteArray(16) { it.toByte() }),
        )
        val middle = ByteArray(9)
        val earlier = ByteArray(7)
        val nearEnd = ByteArray(5)

        assertEquals(9, dataSource.readAt(11L, middle, 0, middle.size))
        assertEquals(7, dataSource.readAt(2L, earlier, 0, earlier.size))
        assertEquals(5, dataSource.readAt(27L, nearEnd, 0, nearEnd.size))

        assertArrayEquals(expectedDecoded.copyOfRange(11, 20), middle)
        assertArrayEquals(expectedDecoded.copyOfRange(2, 9), earlier)
        assertArrayEquals(expectedDecoded.copyOfRange(27, 32), nearEnd)
        assertEquals(
            listOf(75L to 9, 66L to 7, 91L to 5),
            source.reads,
        )
        assertEquals(expectedDecoded.size.toLong(), dataSource.size)
    }

    @Test
    fun repeatedReadHitsOriginalCiphertextSourceAgainRatherThanAPlaintextCache() {
        val source = ByteArrayRandomAccessSource(ByteArray(80) { it.toByte() })
        val dataSource = KgmRandomAccessMediaDataSource(
            source = source,
            audioOffset = 64L,
            transform = KgmV3Transform(ByteArray(16) { it.toByte() }),
        )
        val first = ByteArray(4)
        val second = ByteArray(4)

        dataSource.readAt(3L, first, 0, first.size)
        dataSource.readAt(3L, second, 0, second.size)

        assertArrayEquals(first, second)
        assertEquals(listOf(67L to 4, 67L to 4), source.reads)
    }

    @Test
    fun eofBoundsAndCloseAreTruthful() {
        val source = ByteArrayRandomAccessSource(ByteArray(68))
        val dataSource = KgmRandomAccessMediaDataSource(
            source = source,
            audioOffset = 64L,
            transform = KgmV3Transform(ByteArray(16)),
        )

        assertEquals(-1, dataSource.readAt(4L, ByteArray(2), 0, 2))
        assertEquals(0, dataSource.readAt(0L, ByteArray(2), 0, 0))
        assertThrows(IllegalArgumentException::class.java) {
            dataSource.readAt(-1L, ByteArray(2), 0, 2)
        }

        dataSource.close()
        assertTrue(source.closed)
    }

    private class ByteArrayRandomAccessSource(
        private val bytes: ByteArray,
    ) : KgmRandomAccessSource {
        override val size: Long = bytes.size.toLong()
        val reads = mutableListOf<Pair<Long, Int>>()
        var closed = false

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= bytes.size) return -1
            val count = minOf(size, bytes.size - position.toInt())
            bytes.copyInto(buffer, destinationOffset = offset, startIndex = position.toInt(), endIndex = position.toInt() + count)
            reads += position to count
            return count
        }

        override fun close() {
            closed = true
        }
    }
}
