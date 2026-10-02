package com.wenking.samoyedmusic.feature.account.write.remote

internal data class AddSongV7Rsp(
    val status: Long = 0L,
    val errorCode: Long = 0L,
    val data: AddSongV7Data? = null,
)

internal object AddSongV7Data

internal object KugouAddSongV7WireDecoder {
    fun decode(bytes: ByteArray): AddSongV7Rsp = Reader(bytes).let(::decodeRsp)

    private fun decodeRsp(reader: Reader): AddSongV7Rsp {
        var status = 0L
        var errorCode = 0L
        var data: AddSongV7Data? = null
        while (reader.hasNext()) {
            when (reader.nextField().number) {
                1 -> status = reader.int64()
                2 -> errorCode = reader.int64()
                3 -> data = reader.message(::decodeData)
                else -> reader.skip(reader.wireType())
            }
        }
        return AddSongV7Rsp(status = status, errorCode = errorCode, data = data)
    }

    private fun decodeData(reader: Reader): AddSongV7Data {
        while (reader.hasNext()) {
            reader.nextField()
            reader.skip(reader.wireType())
        }
        return AddSongV7Data
    }

    private class Reader(
        private val bytes: ByteArray,
        private var position: Int = 0,
        private val limit: Int = bytes.size,
    ) {
        data class Field(val number: Int, val wireType: Int)

        companion object {
            private const val MAX_GROUP_NESTING_DEPTH = 64
            private const val MAX_PROTOBUF_FIELD_NUMBER = 0x1FFFFFFFL
        }

        private var lastKey: Long = 0L
        private var lastWireType: Int = 0

        fun hasNext(): Boolean = position < limit

        fun nextField(allowEndGroup: Boolean = false): Field {
            val key = varint()
            val numberLong = key ushr 3
            val wireType = (key and 7).toInt()
            if (
                numberLong == 0L ||
                numberLong > MAX_PROTOBUF_FIELD_NUMBER ||
                (wireType == 4 && !allowEndGroup)
            ) fail()
            val number = numberLong.toInt()
            lastKey = key
            lastWireType = wireType
            return Field(number, wireType)
        }

        fun int64(): Long {
            if (lastWireType != 0) fail()
            return varint()
        }

        fun <T> message(decode: (Reader) -> T): T {
            if (lastWireType != 2) fail()
            val length = varint().toIntChecked()
            val end = position.checkedAdd(length)
            if (end > limit) fail()
            val child = Reader(bytes, position, end)
            val result = decode(child)
            if (child.position != end) fail()
            position = end
            return result
        }

        fun wireType(): Int = lastWireType

        fun skip(wireType: Int) {
            when (wireType) {
                0 -> varint()
                1 -> take(8)
                2 -> take(varint().toIntChecked())
                3 -> skipGroup()
                4 -> Unit
                5 -> take(4)
                else -> fail()
            }
        }

        private fun varint(): Long {
            var result = 0L
            for (shift in 0..63 step 7) {
                if (position >= limit) fail()
                val value = bytes[position++].toInt() and 0xff
                if (shift == 63 && value > 1) fail()
                result = result or ((value and 0x7f).toLong() shl shift)
                if (value and 0x80 == 0) return result
            }
            fail()
        }

        private fun take(length: Int) {
            if (length < 0 || position > limit - length) fail()
            position += length
        }

        private fun skipGroup() {
            val groups = ArrayDeque<Int>()
            groups.addLast((lastKey ushr 3).toInt())
            while (groups.isNotEmpty()) {
                val nested = nextField(allowEndGroup = true)
                when (nested.wireType) {
                    4 -> {
                        val expectedField = groups.removeLast()
                        if (nested.number != expectedField) fail()
                    }
                    3 -> {
                        if (groups.size >= MAX_GROUP_NESTING_DEPTH) fail()
                        groups.addLast(nested.number)
                    }
                    else -> skip(nested.wireType)
                }
            }
        }

        private fun Int.checkedAdd(other: Int): Int =
            if (other < 0 || this > Int.MAX_VALUE - other) fail() else this + other

        private fun Long.toIntChecked(): Int =
            if (this < 0 || this > Int.MAX_VALUE) fail() else toInt()

        private fun fail(): Nothing = throw IllegalArgumentException("Malformed AddSongV7Rsp protobuf")
    }
}
