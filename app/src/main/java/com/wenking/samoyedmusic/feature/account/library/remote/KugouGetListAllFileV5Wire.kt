package com.wenking.samoyedmusic.feature.account.library.remote

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class GetListAllFileV5Rsp(
    val status: Long,
    val errorCode: Long,
    val data: GetListAllFileV5Data?,
)

internal data class GetListAllFileV5Data(
    val userid: Long?,
    val listid: Int?,
    val listVer: Int?,
    val cursor: String?,
    val count: Int?,
    val page: Int?,
    val pageSize: Int?,
    val info: List<GetListAllSongInfo>,
    val snap: String?,
)

internal data class GetListAllSongInfo(
    val fileid: Int?,
    val mixsongid: Long?,
    val extid: String?,
    val hash: String?,
    val fsort: Double,
    val flags: Long?,
    val collecttime: Long?,
    val song: GetListAllPbResp?,
)

internal data class GetListAllPbResp(
    val base: GetListAllSongBase?,
    val albumInfo: GetListAllAlbumInfo? = null,
)

internal data class GetListAllAlbumInfo(val cover: String?)

internal data class GetListAllSongBase(
    val albumAudioId: Long?,
    val audioId: Long?,
    val albumId: Long?,
    val songName: String?,
    val authorName: String?,
    val albumName: String?,
)

internal object KugouGetListAllFileV5WireDecoder {
    fun decode(bytes: ByteArray): GetListAllFileV5Rsp = Reader(bytes).let(::decodeRsp)

    private fun decodeRsp(reader: Reader): GetListAllFileV5Rsp {
        var status = 0L
        var errorCode = 0L
        var data: GetListAllFileV5Data? = null
        while (reader.hasNext()) {
            when (val field = reader.nextField().number) {
                1 -> status = reader.int64()
                2 -> errorCode = reader.int64()
                3 -> data = reader.message(::decodeData)
                else -> reader.skip(reader.wireType())
            }
        }
        return GetListAllFileV5Rsp(status, errorCode, data)
    }

    private fun decodeData(reader: Reader): GetListAllFileV5Data {
        var userid: Long? = null
        var listid: Int? = null
        var listVer: Int? = null
        var cursor: String? = null
        var count: Int? = null
        var page: Int? = null
        var pageSize: Int? = null
        var snap: String? = null
        val info = ArrayList<GetListAllSongInfo>()
        while (reader.hasNext()) {
            when (val field = reader.nextField().number) {
                1 -> userid = reader.int64()
                2 -> listid = reader.int32()
                3 -> listVer = reader.int32()
                4 -> cursor = reader.string()
                5 -> count = reader.int32()
                6 -> page = reader.int32()
                7 -> pageSize = reader.int32()
                8 -> info += reader.message(::decodeInfo)
                9 -> snap = reader.string()
                else -> reader.skip(reader.wireType())
            }
        }
        return GetListAllFileV5Data(userid, listid, listVer, cursor, count, page, pageSize, info, snap)
    }

    private fun decodeInfo(reader: Reader): GetListAllSongInfo {
        var fileid: Int? = null
        var mixsongid: Long? = null
        var extid: String? = null
        var hash: String? = null
        var fsort: Double = 0.0
        var flags: Long? = null
        var collecttime: Long? = null
        var song: GetListAllPbResp? = null
        while (reader.hasNext()) {
            when (val field = reader.nextField().number) {
                1 -> fileid = reader.int32()
                2 -> mixsongid = reader.int64()
                3 -> extid = reader.string()
                4 -> hash = reader.string()
                5 -> fsort = reader.double()
                6 -> flags = reader.int64()
                7 -> collecttime = reader.int64()
                8 -> song = reader.message(::decodePbResp)
                else -> reader.skip(reader.wireType())
            }
        }
        return GetListAllSongInfo(fileid, mixsongid, extid, hash, fsort, flags, collecttime, song)
    }

    private fun decodePbResp(reader: Reader): GetListAllPbResp {
        var base: GetListAllSongBase? = null
        var albumInfo: GetListAllAlbumInfo? = null
        while (reader.hasNext()) {
            when (val field = reader.nextField().number) {
                1 -> base = reader.message(::decodeBase)
                // Official PbResp.albumInfo, v2AudioEntity_PbKmrMixAlbumV2ViewAlbumInfo.
                5 -> if (reader.wireType() == 2) {
                    reader.optionalMessage(::decodeAlbumInfo)?.let { albumInfo = it }
                } else reader.skip(reader.wireType())
                else -> reader.skip(reader.wireType())
            }
        }
        return GetListAllPbResp(base, albumInfo)
    }

    private fun decodeAlbumInfo(reader: Reader): GetListAllAlbumInfo {
        var cover: String? = null
        while (reader.hasNext()) {
            when (reader.nextField().number) {
                // Official albumInfo.cover: STRING tag 5, not a V3 JSON field inference.
                5 -> cover = reader.string()
                else -> reader.skip(reader.wireType())
            }
        }
        return GetListAllAlbumInfo(cover)
    }

    private fun decodeBase(reader: Reader): GetListAllSongBase {
        var albumAudioId: Long? = null
        var audioId: Long? = null
        var albumId: Long? = null
        var songName: String? = null
        var authorName: String? = null
        var albumName: String? = null
        while (reader.hasNext()) {
            when (val field = reader.nextField().number) {
                1 -> albumAudioId = reader.int64()
                3 -> audioId = reader.int64()
                4 -> albumId = reader.int64()
                5 -> songName = reader.string()
                6 -> authorName = reader.string()
                7 -> albumName = reader.string()
                else -> reader.skip(reader.wireType())
            }
        }
        return GetListAllSongBase(albumAudioId, audioId, albumId, songName, authorName, albumName)
    }

    private class Reader(private val bytes: ByteArray, private var position: Int = 0, private val limit: Int = bytes.size) {
        data class Field(val number: Int, val wireType: Int)

        companion object {
            private const val MAX_GROUP_NESTING_DEPTH = 64
        }

        fun hasNext(): Boolean = position < limit

        fun nextField(allowEndGroup: Boolean = false): Field {
            val key = varint()
            val number = (key ushr 3).toInt()
            val wireType = (key and 7).toInt()
            if (number <= 0 || (wireType == 4 && !allowEndGroup)) fail()
            lastKey = key
            lastWireType = wireType
            return Field(number, wireType)
        }

        fun int64(): Long {
            if (currentWireType() != 0) fail()
            return varint()
        }

        fun int32(): Int {
            val value = int64()
            if (value != value.toInt().toLong()) fail()
            return value.toInt()
        }

        fun string(): String {
            if (currentWireType() != 2) fail()
            val raw = lengthDelimited()
            return raw.toString(Charsets.UTF_8)
        }

        fun double(): Double {
            if (currentWireType() != 1) fail()
            return Double.fromBits(fixed64())
        }

        fun <T> message(decode: (Reader) -> T): T {
            if (currentWireType() != 2) fail()
            val length = varint().toIntChecked()
            val end = position.checkedAdd(length)
            if (end > limit) fail()
            val child = Reader(bytes, position, end)
            val result = decode(child)
            if (child.position != end) fail()
            position = end
            return result
        }

        // Validate the outer frame before isolating a malformed optional child.
        fun <T> optionalMessage(decode: (Reader) -> T): T? {
            if (currentWireType() != 2) fail()
            val length = varint().toIntChecked()
            val end = position.checkedAdd(length)
            if (end > limit) fail()
            val child = Reader(bytes, position, end)
            position = end
            return try {
                decode(child).takeIf { child.position == end }
            } catch (_: IllegalArgumentException) {
                null
            }
        }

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

        private var lastWireType: Int = 0
        private var lastKey: Long = 0L
        fun wireType(): Int = lastWireType
        private fun currentWireType(): Int = lastWireType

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

        private fun lengthDelimited(): ByteArray {
            val length = varint().toIntChecked()
            return take(length)
        }

        private fun take(length: Int): ByteArray {
            if (length < 0 || position > limit - length) fail()
            return bytes.copyOfRange(position, position + length).also { position += length }
        }

        private fun fixed64(): Long = ByteBuffer.wrap(take(8)).order(ByteOrder.LITTLE_ENDIAN).long
        private fun fixed32(): Int = ByteBuffer.wrap(take(4)).order(ByteOrder.LITTLE_ENDIAN).int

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

        private fun Int.checkedAdd(other: Int): Int = if (other < 0 || this > Int.MAX_VALUE - other) fail() else this + other
        private fun Long.toIntChecked(): Int = if (this < 0 || this > Int.MAX_VALUE) fail() else toInt()
        private fun fail(): Nothing = throw IllegalArgumentException("Malformed GetListAllFileV5 protobuf")
    }
}
