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
    val fsort: Double?,
    val flags: Long?,
    val collecttime: Long?,
    val song: GetListAllSong?,
    val aik: String?,
)

internal data class GetListAllSong(
    val base: GetListAllSongBase?,
    val authors: List<GetListAllAuthor>,
    val albumInfo: GetListAllAlbumInfo?,
    val qualityInfos: List<GetListAllQualityInfo>,
)

internal data class GetListAllSongBase(
    val songName: String?,
    val authorName: String?,
    val albumName: String?,
    val timelen: Long?,
    val cover: String?,
)

internal data class GetListAllAuthor(val id: String?, val name: String?)
internal data class GetListAllAlbumInfo(val name: String?, val cover: String?)
internal data class GetListAllQualityInfo(
    val hash: String?,
    val timelen: Long?,
    val size: Long?,
    val bitrate: Long?,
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
        var fsort: Double? = null
        var flags: Long? = null
        var collecttime: Long? = null
        var song: GetListAllSong? = null
        var aik: String? = null
        while (reader.hasNext()) {
            when (val field = reader.nextField().number) {
                1 -> fileid = reader.int32()
                2 -> mixsongid = reader.int64()
                3 -> extid = reader.string()
                4 -> hash = reader.string()
                5 -> fsort = reader.double()
                6 -> flags = reader.int64()
                7 -> collecttime = reader.int64()
                8 -> song = reader.message(::decodeSong)
                9 -> aik = reader.string()
                else -> reader.skip(reader.wireType())
            }
        }
        return GetListAllSongInfo(fileid, mixsongid, extid, hash, fsort, flags, collecttime, song, aik)
    }

    private fun decodeSong(reader: Reader): GetListAllSong {
        var base: GetListAllSongBase? = null
        var albumInfo: GetListAllAlbumInfo? = null
        val authors = ArrayList<GetListAllAuthor>()
        val qualityInfos = ArrayList<GetListAllQualityInfo>()
        while (reader.hasNext()) {
            when (val field = reader.nextField().number) {
                1 -> base = reader.message(::decodeBase)
                2 -> authors += reader.message(::decodeAuthor)
                3 -> albumInfo = reader.message(::decodeAlbumInfo)
                4 -> qualityInfos += reader.message(::decodeQualityInfo)
                else -> reader.skip(reader.wireType())
            }
        }
        return GetListAllSong(base, authors, albumInfo, qualityInfos)
    }

    private fun decodeBase(reader: Reader): GetListAllSongBase {
        var songName: String? = null
        var authorName: String? = null
        var albumName: String? = null
        var timelen: Long? = null
        var cover: String? = null
        while (reader.hasNext()) {
            when (val field = reader.nextField().number) {
                1 -> songName = reader.string()
                2 -> authorName = reader.string()
                3 -> albumName = reader.string()
                4 -> timelen = reader.int64()
                5 -> cover = reader.string()
                else -> reader.skip(reader.wireType())
            }
        }
        return GetListAllSongBase(songName, authorName, albumName, timelen, cover)
    }

    private fun decodeAuthor(reader: Reader): GetListAllAuthor {
        var id: String? = null
        var name: String? = null
        while (reader.hasNext()) {
            when (val field = reader.nextField().number) {
                1 -> id = reader.string()
                2 -> name = reader.string()
                else -> reader.skip(reader.wireType())
            }
        }
        return GetListAllAuthor(id, name)
    }

    private fun decodeAlbumInfo(reader: Reader): GetListAllAlbumInfo {
        var name: String? = null
        var cover: String? = null
        while (reader.hasNext()) {
            when (val field = reader.nextField().number) {
                1 -> name = reader.string()
                2 -> cover = reader.string()
                else -> reader.skip(reader.wireType())
            }
        }
        return GetListAllAlbumInfo(name, cover)
    }

    private fun decodeQualityInfo(reader: Reader): GetListAllQualityInfo {
        var hash: String? = null
        var timelen: Long? = null
        var size: Long? = null
        var bitrate: Long? = null
        while (reader.hasNext()) {
            when (val field = reader.nextField().number) {
                1 -> hash = reader.string()
                2 -> timelen = reader.int64()
                3 -> size = reader.int64()
                4 -> bitrate = reader.int64()
                else -> reader.skip(reader.wireType())
            }
        }
        return GetListAllQualityInfo(hash, timelen, size, bitrate)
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
