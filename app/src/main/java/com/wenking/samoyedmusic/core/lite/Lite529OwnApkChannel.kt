package com.wenking.samoyedmusic.core.lite

import com.google.gson.JsonParser
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * SystemUtils.p0 -> es.b.b/o -> a5.c -> yg0.c: own APK signing-block channel,
 * ID 1903654775, fallback "201" when absent. Samoyed has no active_lite.ca override.
 * A malformed/unreadable APK is an error, never a fabricated fallback channel.
 */
internal object Lite529OwnApkChannel {
    fun read(path: String): String? = RandomAccessFile(path, "r").use { file ->
        val tailSize = minOf(file.length(), 65557L).toInt()
        require(tailSize >= 22) { "APK ZIP end is absent" }
        val tail = ByteArray(tailSize)
        file.seek(file.length() - tailSize); file.readFully(tail)
        val buf = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
        val end = (tailSize - 22 downTo 0).firstOrNull {
            buf.getInt(it) == 0x06054b50 && it + 22 + (buf.getShort(it + 20).toInt() and 65535) == tailSize
        } ?: error("APK ZIP end is invalid")
        val directory = buf.getInt(end + 16).toLong() and 0xffffffffL
        require(directory >= 24 && directory <= file.length() - 22)
        file.seek(directory - 24)
        val footer = ByteArray(24); file.readFully(footer)
        if (!footer.copyOfRange(8, 24).contentEquals("APK Sig Block 42".toByteArray(Charsets.US_ASCII)))
            return@use "201"
        val size = ByteBuffer.wrap(footer).order(ByteOrder.LITTLE_ENDIAN).long
        require(size in 24..(directory - 8))
        val start = directory - size - 8
        file.seek(start)
        val header = ByteArray(8); file.readFully(header)
        require(ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN).long == size)
        var position = start + 8
        var channel: String? = "201"
        var found = false
        while (position < directory - 24) {
            file.seek(position)
            val entryHeader = ByteArray(12); file.readFully(entryHeader)
            val entry = ByteBuffer.wrap(entryHeader).order(ByteOrder.LITTLE_ENDIAN)
            val length = entry.long
            require(length >= 4 && length <= directory - 24 - position - 8)
            if (entry.int == 1903654775) {
                check(!found) { "Duplicate APK channel entry" }; found = true
                require(length <= 65540) { "APK channel metadata exceeds cap" }
                val bytes = ByteArray((length - 4).toInt()); file.readFully(bytes)
                val json = JsonParser.parseString(bytes.toString(Charsets.UTF_8)).asJsonObject
                channel = json.get("channel")?.takeUnless { it.isJsonNull }?.asString
            }
            position += 8 + length
        }
        require(position == directory - 24)
        channel
    }
}
