package com.wenking.samoyedmusic.feature.video

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max

internal object LocalH264Mp4FixtureGenerator {
    private const val MIME = "video/avc"

    fun generate(
        context: Context,
        name: String,
        width: Int,
        height: Int,
        durationMs: Long,
        frameRate: Int = 15,
    ): File {
        require(width % 2 == 0 && height % 2 == 0)
        require(durationMs > 1_000L)
        val directory = File(context.cacheDir, "media3-local-runtime").apply { mkdirs() }
        val target = File(directory, "$name.mp4")
        target.delete()

        val codec = MediaCodec.createEncoderByType(MIME)
        val codecName = codec.name
        val colorFormat = selectYuv420ColorFormat(codec)
        val format = MediaFormat.createVideoFormat(MIME, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat)
            setInteger(MediaFormat.KEY_BIT_RATE, max(250_000, width * height * frameRate * 2))
            setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val muxer = MediaMuxer(target.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        var trackIndex = -1
        val info = MediaCodec.BufferInfo()

        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            fun drain(waitForEos: Boolean): Boolean {
                var emptyPolls = 0
                while (true) {
                    val index = codec.dequeueOutputBuffer(info, if (waitForEos) 10_000L else 0L)
                    when {
                        index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!waitForEos) return false
                            emptyPolls += 1
                            check(emptyPolls < 200) { "Timed out draining local H.264 fixture encoder." }
                        }
                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(!muxerStarted)
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        index >= 0 -> {
                            val output = requireNotNull(codec.getOutputBuffer(index))
                            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                                info.size = 0
                            }
                            if (info.size > 0) {
                                check(muxerStarted) { "Encoder emitted media before output format." }
                                output.position(info.offset)
                                output.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIndex, output, info)
                            }
                            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            codec.releaseOutputBuffer(index, false)
                            if (eos) return true
                        }
                    }
                }
            }

            val totalFrames = ((durationMs * frameRate + 999L) / 1_000L).toInt()
            val frameBytes = width * height * 3 / 2
            repeat(totalFrames) { frameIndex ->
                var inputIndex = codec.dequeueInputBuffer(10_000L)
                while (inputIndex < 0) {
                    drain(waitForEos = false)
                    inputIndex = codec.dequeueInputBuffer(10_000L)
                }
                val input = requireNotNull(codec.getInputBuffer(inputIndex))
                input.clear()
                check(input.capacity() >= frameBytes) {
                    "Encoder input capacity ${input.capacity()} < required $frameBytes."
                }
                fillNeutralYuv420(input, width, height, frameIndex)
                val ptsUs = frameIndex * 1_000_000L / frameRate
                codec.queueInputBuffer(inputIndex, 0, frameBytes, ptsUs, 0)
                drain(waitForEos = false)
            }

            var eosInput = codec.dequeueInputBuffer(10_000L)
            while (eosInput < 0) {
                drain(waitForEos = false)
                eosInput = codec.dequeueInputBuffer(10_000L)
            }
            val eosPtsUs = totalFrames * 1_000_000L / frameRate
            codec.queueInputBuffer(
                eosInput,
                0,
                0,
                eosPtsUs,
                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
            )
            check(drain(waitForEos = true))
        } finally {
            runCatching { codec.stop() }
            codec.release()
            if (muxerStarted) runCatching { muxer.stop() }
            muxer.release()
        }

        check(target.isFile && target.length() > 0L)
        Log.i(
            MEDIA3_LOCAL_RUNTIME_LOG_TAG,
            "FIXTURE_GENERATED name=$name container=mp4 codec=$MIME " +
                "encoder=$codecName colorFormat=$colorFormat durationMs=$durationMs " +
                "dimensions=${width}x$height bytes=${target.length()} provenance=task-generated-on-device",
        )
        return target
    }

    private fun selectYuv420ColorFormat(codec: MediaCodec): Int {
        val supported = codec.codecInfo.getCapabilitiesForType(MIME).colorFormats.toSet()
        return listOf(
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
        ).firstOrNull(supported::contains)
            ?: error("No standard YUV420 byte-buffer AVC encoder color format: $supported")
    }

    private fun fillNeutralYuv420(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        frameIndex: Int,
    ) {
        val ySize = width * height
        repeat(ySize) { index ->
            val x = index % width
            val y = index / width
            val luma = 16 + ((x / 4 + y / 4 + frameIndex * 3) % 200)
            buffer.put(luma.toByte())
        }
        repeat(ySize / 2) {
            buffer.put(128.toByte())
        }
    }
}
