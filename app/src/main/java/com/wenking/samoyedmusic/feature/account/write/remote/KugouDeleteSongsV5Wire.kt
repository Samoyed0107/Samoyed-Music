package com.wenking.samoyedmusic.feature.account.write.remote

internal data class DeleteSongsV5Rsp(
    val status: Long = 0L,
    val errorCode: Long = 0L,
)

internal object KugouDeleteSongsV5WireDecoder {
    fun decode(bytes: ByteArray): DeleteSongsV5Rsp = KugouProtobufReader(bytes).let(::decodeRsp)

    private fun decodeRsp(reader: KugouProtobufReader): DeleteSongsV5Rsp {
        var status = 0L
        var errorCode = 0L
        while (reader.hasNext()) {
            when (reader.nextField().number) {
                1 -> status = reader.int64()
                2 -> errorCode = reader.int64()
                3 -> reader.message(::skipMessage)
                else -> reader.skip(reader.wireType())
            }
        }
        return DeleteSongsV5Rsp(status = status, errorCode = errorCode)
    }

    private fun skipMessage(reader: KugouProtobufReader) {
        while (reader.hasNext()) {
            reader.nextField()
            reader.skip(reader.wireType())
        }
    }
}
