package com.wenking.samoyedmusic.feature.localmusic.data.mediastore

import com.wenking.samoyedmusic.feature.localmusic.domain.FolderCategory
import com.wenking.samoyedmusic.feature.localmusic.domain.FormatEligibility
import java.util.Locale

internal fun classifyFolderCategory(row: MediaStoreAudioRow): FolderCategory {
    when {
        row.isRingtone == true -> return FolderCategory.Ringtones
        row.isNotification == true -> return FolderCategory.Notifications
        row.isAlarm == true -> return FolderCategory.Alarms
        row.isRecording == true -> return FolderCategory.Recordings
        row.isAudiobook == true -> return FolderCategory.Audiobooks
        row.isPodcast == true -> return FolderCategory.Podcasts
    }

    val pathCategory = categoryFromRelativePath(row.relativePath)
    if (pathCategory != null && pathCategory != FolderCategory.Music) return pathCategory
    if (row.isMusic == true) return FolderCategory.Music
    return pathCategory ?: FolderCategory.Other
}

private fun categoryFromRelativePath(relativePath: String?): FolderCategory? {
    val topLevelFolder = relativePath
        ?.replace('\\', '/')
        ?.trim('/')
        ?.substringBefore('/')
        ?.lowercase(Locale.ROOT)
        ?: return null
    return when (topLevelFolder) {
        "music" -> FolderCategory.Music
        "download", "downloads" -> FolderCategory.Download
        "ringtones" -> FolderCategory.Ringtones
        "notifications" -> FolderCategory.Notifications
        "alarms" -> FolderCategory.Alarms
        "recordings", "record" -> FolderCategory.Recordings
        "audiobooks" -> FolderCategory.Audiobooks
        "podcasts" -> FolderCategory.Podcasts
        else -> null
    }
}

internal fun classifyFormatCapability(
    mimeType: String?,
    displayName: String?,
    decoderEvidence: (String) -> DecoderEvidence,
): FormatEligibility {
    val normalizedMime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
    val extension = displayName?.substringAfterLast('.', missingDelimiterValue = "")
        ?.lowercase(Locale.ROOT)
        ?.takeIf(String::isNotBlank)

    if (normalizedMime in WMA_MIME_TYPES || extension == "wma") {
        // Decoder presence alone cannot establish Media3 ASF/WMA container support or file validity.
        return FormatEligibility.Unknown
    }
    if (normalizedMime in UNSUPPORTED_MIME_TYPES || extension in UNSUPPORTED_EXTENSIONS) {
        return FormatEligibility.Unsupported
    }

    val expectation = when {
        normalizedMime in SUPPORTED_MIME_TYPES -> ContainerExpectation.Supported
        normalizedMime == null || normalizedMime == "application/octet-stream" -> ContainerExpectation.Unknown
        else -> ContainerExpectation.Unknown
    }
    if (expectation == ContainerExpectation.Unknown) return FormatEligibility.Unknown

    val codecMime = normalizedMime?.let(CODEC_MIME_ALIASES::get)
        ?: extension?.let(EXTENSION_CODEC_MIME::get)
        ?: return FormatEligibility.Supported
    return classifyCodecCapability(codecMime, decoderEvidence)
}

internal enum class StandardAudioFormat(
    val codecMime: String?,
) {
    Mp3("audio/mpeg"),
    Flac("audio/flac"),
    M4a("audio/mp4a-latm"),
    Aac("audio/mp4a-latm"),
    Vorbis("audio/vorbis"),
    Opus("audio/opus"),
    Wav(null),
}

internal fun classifySniffedStandardFormat(
    prefix: ByteArray,
    decoderEvidence: (String) -> DecoderEvidence,
): FormatEligibility {
    val format = sniffStandardAudioFormat(prefix) ?: return FormatEligibility.Unknown
    return format.codecMime?.let { classifyCodecCapability(it, decoderEvidence) }
        ?: FormatEligibility.Supported
}

internal fun sniffStandardAudioFormat(prefix: ByteArray): StandardAudioFormat? = when {
    prefix.startsWithAscii("ID3") || prefix.hasMpegAudioFrameSync() -> StandardAudioFormat.Mp3
    prefix.hasAdtsAacFrameSync() -> StandardAudioFormat.Aac
    prefix.size >= 8 && prefix.matchesAsciiAt(4, "ftyp") -> StandardAudioFormat.M4a
    prefix.startsWithAscii("fLaC") -> StandardAudioFormat.Flac
    prefix.startsWithAscii("OggS") && prefix.containsAscii("OpusHead") -> StandardAudioFormat.Opus
    prefix.startsWithAscii("OggS") && prefix.containsAscii("\u0001vorbis") -> StandardAudioFormat.Vorbis
    prefix.size >= 12 && prefix.startsWithAscii("RIFF") && prefix.matchesAsciiAt(8, "WAVE") ->
        StandardAudioFormat.Wav
    else -> null
}

private fun classifyCodecCapability(
    codecMime: String,
    decoderEvidence: (String) -> DecoderEvidence,
): FormatEligibility = when (decoderEvidence(codecMime)) {
        DecoderEvidence.Available -> FormatEligibility.Supported
        DecoderEvidence.Unavailable -> FormatEligibility.Unsupported
        DecoderEvidence.Unknown -> FormatEligibility.Unknown
    }

private fun ByteArray.hasMpegAudioFrameSync(): Boolean =
    size >= 2 &&
        (this[0].toInt() and 0xff) == 0xff &&
        (this[1].toInt() and 0xe0) == 0xe0 &&
        (this[1].toInt() and 0x06) != 0

private fun ByteArray.hasAdtsAacFrameSync(): Boolean =
    size >= 7 &&
        (this[0].toInt() and 0xff) == 0xff &&
        (this[1].toInt() and 0xf6) == 0xf0

private fun ByteArray.startsWithAscii(value: String): Boolean = matchesAsciiAt(0, value)

private fun ByteArray.containsAscii(value: String): Boolean =
    value.isNotEmpty() && (0..size - value.length).any { index -> matchesAsciiAt(index, value) }

private fun ByteArray.matchesAsciiAt(offset: Int, value: String): Boolean =
    offset >= 0 && offset <= size - value.length && value.indices.all { index ->
        this[offset + index] == value[index].code.toByte()
    }

internal enum class DecoderEvidence { Available, Unavailable, Unknown }
private enum class ContainerExpectation { Supported, Unknown }

private val WMA_MIME_TYPES = setOf("audio/x-ms-wma", "audio/wma")
private val UNSUPPORTED_MIME_TYPES = setOf("audio/midi", "audio/x-midi", "audio/sp-midi")
private val UNSUPPORTED_EXTENSIONS = setOf("mid", "midi")
private val SUPPORTED_MIME_TYPES = setOf(
    "audio/mpeg", "audio/mp4", "audio/mp4a-latm", "audio/aac", "audio/aacp",
    "audio/flac", "audio/x-flac", "audio/vorbis",
    "audio/ogg", "application/ogg", "audio/opus", "audio/wav", "audio/x-wav",
    "audio/vnd.wave", "audio/amr", "audio/amr-wb", "audio/3gpp", "audio/ac3",
    "audio/eac3", "audio/ac4", "audio/webm",
)
private val SUPPORTED_EXTENSIONS = setOf(
    "mp3", "mp4", "m4a", "aac", "flac", "ogg", "opus", "wav", "amr", "3gp",
    "ac3", "ec3", "webm", "mka",
)
private val CODEC_MIME_ALIASES = mapOf(
    "audio/mpeg" to "audio/mpeg",
    "audio/aac" to "audio/mp4a-latm",
    "audio/aacp" to "audio/mp4a-latm",
    "audio/mp4a-latm" to "audio/mp4a-latm",
    "audio/flac" to "audio/flac",
    "audio/x-flac" to "audio/flac",
    "audio/opus" to "audio/opus",
    "audio/vorbis" to "audio/vorbis",
    "audio/amr" to "audio/3gpp",
    "audio/amr-wb" to "audio/amr-wb",
    "audio/ac3" to "audio/ac3",
    "audio/eac3" to "audio/eac3",
    "audio/ac4" to "audio/ac4",
)
private val EXTENSION_CODEC_MIME = mapOf(
    "mp3" to "audio/mpeg",
    "aac" to "audio/mp4a-latm",
    "flac" to "audio/flac",
    "opus" to "audio/opus",
    "amr" to "audio/3gpp",
    "ac3" to "audio/ac3",
    "ec3" to "audio/eac3",
)
