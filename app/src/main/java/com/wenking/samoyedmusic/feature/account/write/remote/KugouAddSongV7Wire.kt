package com.wenking.samoyedmusic.feature.account.write.remote

internal data class AddSongV7Rsp(
    val status: Long = 0L,
    val errorCode: Long = 0L,
    val data: AddSongV7Data? = null,
)

internal object AddSongV7Data

internal object KugouAddSongV7WireDecoder {
    fun decode(bytes: ByteArray): AddSongV7Rsp = KugouProtobufReader(bytes).let(::decodeRsp)

    private fun decodeRsp(reader: KugouProtobufReader): AddSongV7Rsp {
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

    private fun decodeData(reader: KugouProtobufReader): AddSongV7Data {
        while (reader.hasNext()) {
            reader.nextField()
            reader.skip(reader.wireType())
        }
        return AddSongV7Data
    }
}
