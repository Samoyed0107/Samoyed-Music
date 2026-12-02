package com.wenking.samoyedmusic.feature.player.remote

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.toPlayerLyrics
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Lightweight read-only loader for a sibling `.lrc` sidecar file next to a local audio file.
 * Never requests new runtime permissions and never fails playback on IO errors.
 */
internal object LocalSidecarLyricsReader {
    private const val MAX_SIDECAR_BYTES = 2 * 1024 * 1024
    private val documentParser = KugouLyricDocumentParser()

    fun load(
        localMediaLocation: String?,
        context: Context? = null,
    ): LyricsContent.Timed? {
        val audioFile = resolveAudioFile(localMediaLocation, context) ?: return null
        val lrcFile = resolveSiblingLrcFile(audioFile) ?: return null
        val bytes = readBytesBounded(lrcFile) ?: return null
        return decodeTimedLrc(bytes)
    }

    internal fun resolveSiblingLrcFile(audioFile: File): File? {
        val parent = audioFile.parentFile ?: return null
        val fileName = audioFile.name.takeIf(String::isNotBlank) ?: return null
        val baseName = fileName.substringBeforeLast('.', missingDelimiterValue = fileName)
        if (baseName.isEmpty()) return null
        val lower = File(parent, "$baseName.lrc")
        if (lower.isFile && lower.canRead()) return lower
        val upper = File(parent, "$baseName.LRC")
        if (upper.isFile && upper.canRead()) return upper
        return null
    }

    private fun resolveAudioFile(
        localMediaLocation: String?,
        context: Context?,
    ): File? {
        val trimmed = localMediaLocation?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val lower = trimmed.lowercase()
        return when {
            lower.startsWith("file:") -> resolveFileUri(trimmed)
            lower.startsWith("content:") -> resolveContentUri(trimmed, context)
            lower.startsWith("http:") || lower.startsWith("https:") || lower.startsWith("android.resource:") -> null
            else -> File(trimmed)
        }
    }

    private fun resolveFileUri(rawUri: String): File? {
        val parsed = runCatching { File(URI(rawUri)) }.getOrNull()
        if (parsed != null) return parsed
        val uriPath = runCatching { Uri.parse(rawUri).path }.getOrNull()?.takeIf(String::isNotBlank)
        if (uriPath != null) return File(uriPath)
        val schemePrefix = "file://"
        val stripped = if (rawUri.startsWith(schemePrefix, ignoreCase = true)) {
            rawUri.substring(schemePrefix.length)
        } else {
            return null
        }
        return stripped.takeIf(String::isNotBlank)?.let(::File)
    }

    private fun resolveContentUri(
        rawUri: String,
        context: Context?,
    ): File? {
        if (context == null) return null
        val uri = runCatching { Uri.parse(rawUri) }.getOrNull() ?: return null
        if (uri.authority != MediaStore.AUTHORITY) return null
        val dataPath = queryMediaStoreDataPath(context, uri)
        if (!dataPath.isNullOrBlank()) {
            return File(dataPath)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relativeFile = queryMediaStoreRelativeFile(context, uri)
            if (relativeFile != null) return relativeFile
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun queryMediaStoreDataPath(
        context: Context,
        uri: Uri,
    ): String? = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(MediaStore.Audio.Media.DATA),
            null,
            null,
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val index = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
            if (index < 0 || cursor.isNull(index)) return@use null
            cursor.getString(index)?.trim()?.takeIf(String::isNotEmpty)
        }
    }.getOrNull()

    private fun queryMediaStoreRelativeFile(
        context: Context,
        uri: Uri,
    ): File? = runCatching {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@runCatching null
        context.contentResolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val relIndex = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            val nameIndex = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            if (relIndex < 0 || nameIndex < 0 || cursor.isNull(relIndex) || cursor.isNull(nameIndex)) {
                return@use null
            }
            val relPath = cursor.getString(relIndex)?.trim()?.takeIf(String::isNotEmpty) ?: return@use null
            val displayName = cursor.getString(nameIndex)?.trim()?.takeIf(String::isNotEmpty) ?: return@use null
            if (!isSafeRelativeMediaPath(relPath) || !isSafeDisplayName(displayName)) return@use null
            val root = Environment.getExternalStorageDirectory()?.canonicalFile ?: return@use null
            val candidate = File(File(root, relPath), displayName).canonicalFile
            val rootPrefix = root.path.trimEnd(File.separatorChar) + File.separator
            candidate.takeIf { it.path.startsWith(rootPrefix) }
        }
    }.getOrNull()

    private fun isSafeDisplayName(name: String): Boolean =
        '\u0000' !in name && '/' !in name && '\\' !in name && name != "." && name != ".."

    private fun isSafeRelativeMediaPath(relPath: String): Boolean =
        '\u0000' !in relPath &&
            !relPath.startsWith('/') &&
            !relPath.startsWith('\\') &&
            relPath.split('/', '\\').none { segment -> segment == ".." }

    private fun readBytesBounded(file: File): ByteArray? = runCatching {
        if (!file.isFile || !file.canRead()) return@runCatching null
        val length = file.length()
        if (length <= 0L || length > MAX_SIDECAR_BYTES) return@runCatching null
        file.inputStream().use { input ->
            val output = ByteArrayOutputStream(length.toInt().coerceAtMost(64 * 1024))
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_SIDECAR_BYTES) return@runCatching null
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    }.getOrNull()

    internal fun decodeTimedLrc(bytes: ByteArray): LyricsContent.Timed? {
        if (bytes.isEmpty() || bytes.size > MAX_SIDECAR_BYTES) return null
        val utf8Text = try {
            decodeStrict(bytes, StandardCharsets.UTF_8)
        } catch (_: CharacterCodingException) {
            null
        } catch (_: RuntimeException) {
            return null
        }
        if (utf8Text != null) {
            return parseTimedLrc(utf8Text)
        }
        val gb18030 = runCatching { Charset.forName("GB18030") }.getOrNull() ?: return null
        val gbText = try {
            decodeStrict(bytes, gb18030)
        } catch (_: CharacterCodingException) {
            return null
        } catch (_: RuntimeException) {
            return null
        }
        return parseTimedLrc(gbText)
    }

    private fun decodeStrict(bytes: ByteArray, charset: Charset): String =
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()

    private fun parseTimedLrc(rawText: String): LyricsContent.Timed? {
        val cleaned = rawText.removePrefix("\uFEFF")
        val document = documentParser.parseLrc(cleaned) ?: return null
        return document.toPlayerLyrics() as? LyricsContent.Timed
    }
}
