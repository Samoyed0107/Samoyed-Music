package com.wenking.samoyedmusic.feature.player.remote

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouAnonymousContext
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpResponse
import com.wenking.samoyedmusic.data.remote.kugou.KugouLyricFormat
import com.wenking.samoyedmusic.data.remote.kugou.KugouLyricsDownloadRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.KugouLyricsSearchRequestFactory
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.ParsedLyricDocument
import com.wenking.samoyedmusic.feature.player.ParsedLyricLine
import com.wenking.samoyedmusic.feature.player.ParsedLyricWord
import com.wenking.samoyedmusic.feature.player.PlayerLyricsRepository
import com.wenking.samoyedmusic.feature.player.toPlayerLyrics
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.InflaterInputStream
import okhttp3.Request

internal data class KugouLyricCandidate(
    val id: String,
    val accessKey: String,
    val providerOrder: Int,
)

internal data class KugouLyricDownloadPayload(
    val format: KugouLyricFormat,
    val base64Content: String,
)

private data class KugouLyricSearchEnvelopeDto(
    val status: Int?,
    val errcode: Int?,
    val errmsg: String?,
    val info: String?,
    val candidates: List<KugouLyricCandidateDto?>?,
)

private data class KugouLyricCandidateDto(
    val id: String?,
    val accesskey: String?,
)

private data class KugouLyricDownloadEnvelopeDto(
    val status: Int?,
    val errcode: Int?,
    @SerializedName("error_code") val errorCode: Int?,
    val errmsg: String?,
    val info: String?,
    val fmt: String?,
    val content: String?,
)

internal class KugouLyricSearchResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String): RemoteDataResult<List<KugouLyricCandidate>> {
        val envelope = parseJson<KugouLyricSearchEnvelopeDto>(body) ?: return invalid()
        val status = envelope.status ?: return invalid()
        val errorCode = envelope.errcode ?: return invalid()
        if (status != KUGOU_LYRIC_SEARCH_SUCCESS_STATUS || errorCode != KUGOU_LYRIC_SEARCH_SUCCESS_ERRCODE) {
            return providerFailure(
                code = errorCode,
                message = envelope.errmsg ?: envelope.info,
            )
        }
        val candidates = envelope.candidates ?: return invalid()
        val parsed = ArrayList<KugouLyricCandidate>(candidates.size)
        candidates.forEachIndexed { index, candidate ->
            val id = candidate?.id?.trim()?.takeIf(String::isNotEmpty) ?: return invalid()
            val accessKey = candidate.accesskey?.trim()?.takeIf(String::isNotEmpty) ?: return invalid()
            parsed += KugouLyricCandidate(id, accessKey, providerOrder = index)
        }
        return RemoteDataResult.Success(parsed)
    }

    private inline fun <reified T> parseJson(body: String): T? = try {
        gson.fromJson(body, T::class.java)
    } catch (_: JsonParseException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}

internal class KugouLyricDownloadResponseParser(
    private val gson: Gson = Gson(),
) {
    fun parse(body: String): RemoteDataResult<KugouLyricDownloadPayload> {
        val envelope = try {
            gson.fromJson(body, KugouLyricDownloadEnvelopeDto::class.java)
        } catch (_: JsonParseException) {
            null
        } catch (_: RuntimeException) {
            null
        } ?: return invalid()

        val status = envelope.status ?: return invalid()
        if (status != KUGOU_LYRIC_DOWNLOAD_SUCCESS_STATUS) {
            return providerFailure(
                code = envelope.errorCode?.takeIf { it != KUGOU_LYRIC_DOWNLOAD_SUCCESS_ERROR_CODE } ?: status,
                message = envelope.errmsg ?: envelope.info,
            )
        }
        val errorCode = envelope.errorCode ?: return invalid()
        if (errorCode != KUGOU_LYRIC_DOWNLOAD_SUCCESS_ERROR_CODE) {
            return providerFailure(
                code = errorCode,
                message = envelope.errmsg ?: envelope.info,
            )
        }
        val format = when (envelope.fmt?.trim()?.lowercase()) {
            KugouLyricFormat.Krc.queryValue -> KugouLyricFormat.Krc
            KugouLyricFormat.Lrc.queryValue -> KugouLyricFormat.Lrc
            else -> return invalid()
        }
        val content = envelope.content?.trim()?.takeIf(String::isNotEmpty) ?: return invalid()
        return RemoteDataResult.Success(KugouLyricDownloadPayload(format, content))
    }
}

internal fun selectKugouLyricCandidate(candidates: List<KugouLyricCandidate>): KugouLyricCandidate? =
    candidates.minByOrNull(KugouLyricCandidate::providerOrder)

internal class KugouLyricPayloadDecoder(
    private val documentParser: KugouLyricDocumentParser = KugouLyricDocumentParser(),
) {
    fun decode(payload: KugouLyricDownloadPayload): RemoteDataResult<ParsedLyricDocument> {
        val decodedBytes = try {
            Base64.getDecoder().decode(payload.base64Content)
        } catch (_: IllegalArgumentException) {
            return invalid()
        }

        val text = when (payload.format) {
            KugouLyricFormat.Krc -> decodeKrcBytes(decodedBytes) ?: return invalid()
            KugouLyricFormat.Lrc -> decodeUtf8(decodedBytes) ?: return invalid()
        }
        val document = when (payload.format) {
            KugouLyricFormat.Krc -> documentParser.parseKrc(text)
            KugouLyricFormat.Lrc -> documentParser.parseLrc(text)
        } ?: return invalid()
        if (document.lines.none { it.text.isNotBlank() }) return invalid()
        return RemoteDataResult.Success(document)
    }

    private fun decodeKrcBytes(bytes: ByteArray): String? {
        if (bytes.size <= KRC_HEADER.size || !bytes.copyOfRange(0, KRC_HEADER.size).contentEquals(KRC_HEADER)) {
            return null
        }
        val encrypted = bytes.copyOfRange(KRC_HEADER.size, bytes.size)
        val compressed = ByteArray(encrypted.size) { index ->
            (encrypted[index].toInt() xor KRC_XOR_KEY[index % KRC_XOR_KEY.size].toInt()).toByte()
        }
        val inflated = inflateBounded(compressed) ?: return null
        return decodeUtf8(inflated)
    }

    private fun inflateBounded(compressed: ByteArray): ByteArray? = try {
        InflaterInputStream(ByteArrayInputStream(compressed)).use { input ->
            ByteArrayOutputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_DECODED_LYRIC_BYTES) return null
                    output.write(buffer, 0, read)
                }
                output.toByteArray()
            }
        }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    private fun decodeUtf8(bytes: ByteArray): String? = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}

internal class KugouLyricDocumentParser(
    private val gson: Gson = Gson(),
) {
    fun parseKrc(text: String): ParsedLyricDocument? {
        val rawLines = mutableListOf<ParsedLyricLine>()
        var languagePayload: String? = null
        var providerOrder = 0

        text.lineSequence().forEach { rawPhysicalLine ->
            val line = rawPhysicalLine.removePrefix("\uFEFF").trimEnd('\r')
            when {
                line.startsWith(KRC_LANGUAGE_PREFIX) && line.endsWith(']') -> {
                    languagePayload = line.substring(KRC_LANGUAGE_PREFIX.length, line.lastIndex)
                }
                KRC_LINE_REGEX.matches(line) -> {
                    val parsed = parseKrcTimedLine(line, providerOrder++) ?: return null
                    rawLines += parsed
                }
                isMetadataLine(line) || line.isBlank() -> Unit
                KRC_TIMING_PREFIX_REGEX.containsMatchIn(line) -> return null
                else -> rawLines += ParsedLyricLine(text = line, startPositionMs = null, providerOrder = providerOrder++)
            }
        }

        val extensions = parseLanguageExtensions(languagePayload)
        return ParsedLyricDocument(alignLanguageExtensions(rawLines, extensions))
    }

    fun parseLrc(text: String): ParsedLyricDocument? {
        val lines = mutableListOf<ParsedLyricLine>()
        var providerOrder = 0
        text.lineSequence().forEach { rawPhysicalLine ->
            val line = rawPhysicalLine.removePrefix("\uFEFF").trimEnd('\r')
            val timestamps = LRC_TIMESTAMP_REGEX.findAll(line).toList()
            if (timestamps.isNotEmpty() && timestamps.first().range.first == 0) {
                val textStart = timestamps.last().range.last + 1
                val lyricText = line.substring(textStart)
                timestamps.forEach { match ->
                    val startMs = parseLrcTimestamp(match) ?: return null
                    lines += ParsedLyricLine(
                        text = lyricText,
                        startPositionMs = startMs,
                        providerOrder = providerOrder++,
                    )
                }
            } else if (LRC_TIMING_PREFIX_REGEX.containsMatchIn(line)) {
                return null
            } else if (!isMetadataLine(line) && line.isNotBlank()) {
                lines += ParsedLyricLine(text = line, startPositionMs = null, providerOrder = providerOrder++)
            }
        }
        return ParsedLyricDocument(lines)
    }

    private fun parseKrcTimedLine(line: String, providerOrder: Int): ParsedLyricLine? {
        val lineMatch = KRC_LINE_REGEX.matchEntire(line) ?: return null
        val startMs = lineMatch.groupValues[1].toLongOrNull() ?: return null
        val lineDurationMs = lineMatch.groupValues[2].toLongOrNull() ?: return null
        val body = lineMatch.groupValues[3]
        val wordMatches = KRC_WORD_REGEX.findAll(body).toList()
        if (wordMatches.isEmpty()) {
            if ('<' in body || '>' in body) return null
            return ParsedLyricLine(
                text = body,
                startPositionMs = startMs,
                lineDurationMs = lineDurationMs,
                words = emptyList(),
                providerOrder = providerOrder,
            )
        }
        if (wordMatches.first().range.first != 0) return null

        val words = wordMatches.mapIndexed { index, match ->
            val textStart = match.range.last + 1
            val textEnd = wordMatches.getOrNull(index + 1)?.range?.first ?: body.length
            val wordText = body.substring(textStart, textEnd)
            if ('<' in wordText || '>' in wordText) return null
            ParsedLyricWord(
                text = wordText,
                offsetMs = match.groupValues[1].toLongOrNull() ?: return null,
                durationMs = match.groupValues[2].toLongOrNull() ?: return null,
            )
        }
        return ParsedLyricLine(
            text = words.joinToString(separator = "", transform = ParsedLyricWord::text),
            startPositionMs = startMs,
            lineDurationMs = lineDurationMs,
            words = words,
            providerOrder = providerOrder,
        )
    }

    private fun parseLanguageExtensions(payload: String?): KugouLanguageExtensions {
        val encoded = payload?.trim()?.takeIf(String::isNotEmpty) ?: return KugouLanguageExtensions()
        val json = try {
            decodeOptionalUtf8(Base64.getDecoder().decode(encoded))
        } catch (_: IllegalArgumentException) {
            null
        } ?: return KugouLanguageExtensions()
        val envelope = try {
            gson.fromJson(json, KugouLanguageEnvelopeDto::class.java)
        } catch (_: JsonParseException) {
            null
        } catch (_: RuntimeException) {
            null
        } ?: return KugouLanguageExtensions()

        var translation: List<List<String>>? = null
        var romanization: List<List<String>>? = null
        envelope.content.orEmpty().forEach { track ->
            when (track?.type) {
                KUGOU_LANGUAGE_TRANSLATION -> if (translation == null) {
                    translation = normalizeLanguageRows(track.lyricContent)
                }
                KUGOU_LANGUAGE_ROMANIZATION -> if (romanization == null) {
                    romanization = normalizeLanguageRows(track.lyricContent)
                }
            }
        }
        return KugouLanguageExtensions(
            translation = translation,
            romanization = romanization,
        )
    }

    private fun alignLanguageExtensions(
        lines: List<ParsedLyricLine>,
        extensions: KugouLanguageExtensions,
    ): List<ParsedLyricLine> {
        val translation = alignedRows(lines, extensions.translation)
        val romanization = alignedRows(lines, extensions.romanization)
        return lines.mapIndexed { index, line ->
            line.copy(
                translation = translation[index]?.coalescedOptionalText(),
                romanization = romanization[index].orEmpty().map(String::trim).filter(String::isNotEmpty),
            )
        }
    }

    private fun alignedRows(
        lines: List<ParsedLyricLine>,
        rows: List<List<String>>?,
    ): Map<Int, List<String>> {
        if (rows == null) return emptyMap()
        if (rows.size != lines.size) return emptyMap()
        return rows.indices.associateWith(rows::get)
    }

    private fun parseLrcTimestamp(match: MatchResult): Long? {
        val minutes = match.groupValues[1].toLongOrNull() ?: return null
        val seconds = match.groupValues[2].toLongOrNull()?.takeIf { it in 0L..59L } ?: return null
        val fraction = match.groupValues[3]
        val fractionMs = when (fraction.length) {
            0 -> 0L
            1 -> fraction.toLongOrNull()?.times(100L)
            2 -> fraction.toLongOrNull()?.times(10L)
            3 -> fraction.toLongOrNull()
            else -> null
        } ?: return null
        return minutes * 60_000L + seconds * 1_000L + fractionMs
    }

    private fun decodeOptionalUtf8(bytes: ByteArray): String? = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    } catch (_: RuntimeException) {
        null
    }
}

internal class KugouRemoteLyricsRepository(
    private val searchRequestFactory: KugouLyricsSearchRequestFactory,
    private val downloadRequestFactory: KugouLyricsDownloadRequestFactory,
    private val executeRequest: suspend (Request) -> RemoteDataResult<KugouHttpResponse>,
    private val searchParser: KugouLyricSearchResponseParser = KugouLyricSearchResponseParser(),
    private val downloadParser: KugouLyricDownloadResponseParser = KugouLyricDownloadResponseParser(),
    private val decoder: KugouLyricPayloadDecoder = KugouLyricPayloadDecoder(),
) : PlayerLyricsRepository {
    override suspend fun load(song: Song): RemoteDataResult<LyricsContent> {
        val songRef = RemoteCatalogRef.parseCanonicalId(song.id)
            ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Song }
            ?: return invalid()
        val fileHash = song.hash?.trim()?.takeIf(String::isNotEmpty) ?: return invalid()
        val durationMs = song.durationMs?.takeIf { it >= 0L } ?: return invalid()

        val searchRequest = try {
            searchRequestFactory.create(songRef, fileHash, durationMs)
        } catch (_: IllegalArgumentException) {
            return invalid()
        }
        val candidates = when (val search = executeAndParse(searchRequest, searchParser::parse)) {
            is RemoteDataResult.Failure -> return search
            is RemoteDataResult.Success -> search.value
        }
        val candidate = selectKugouLyricCandidate(candidates)
            ?: return RemoteDataResult.Success(LyricsContent.None)

        val downloadRequest = try {
            downloadRequestFactory.create(candidate.id, candidate.accessKey)
        } catch (_: IllegalArgumentException) {
            return invalid()
        }
        val payload = when (val download = executeAndParse(downloadRequest, downloadParser::parse)) {
            is RemoteDataResult.Failure -> return download
            is RemoteDataResult.Success -> download.value
        }
        return when (val decoded = decoder.decode(payload)) {
            is RemoteDataResult.Failure -> decoded
            is RemoteDataResult.Success -> RemoteDataResult.Success(decoded.value.toPlayerLyrics())
        }
    }

    private suspend fun <T> executeAndParse(
        request: Request,
        parser: (String) -> RemoteDataResult<T>,
    ): RemoteDataResult<T> = when (val transport = executeRequest(request)) {
        is RemoteDataResult.Failure -> transport
        is RemoteDataResult.Success -> mapHttp(transport.value, parser)
    }
}

internal fun defaultPlayerLyricsRepository(): PlayerLyricsRepository {
    val context = KugouAnonymousContext()
    val httpClient = KugouHttpClient()
    return KugouRemoteLyricsRepository(
        searchRequestFactory = KugouLyricsSearchRequestFactory(context),
        downloadRequestFactory = KugouLyricsDownloadRequestFactory(context),
        executeRequest = httpClient::execute,
    )
}

private inline fun <T> mapHttp(
    response: KugouHttpResponse,
    parser: (String) -> RemoteDataResult<T>,
): RemoteDataResult<T> = when (response.statusCode) {
    in 200..299 -> parser(response.body)
    401 -> RemoteDataResult.Failure(RemoteDataError.AuthRequired)
    403 -> RemoteDataResult.Failure(RemoteDataError.AccessDenied)
    404 -> RemoteDataResult.Failure(RemoteDataError.NotFound)
    429 -> RemoteDataResult.Failure(RemoteDataError.RateLimited)
    else -> RemoteDataResult.Failure(RemoteDataError.Unknown("HTTP ${response.statusCode}"))
}

private data class KugouLanguageEnvelopeDto(
    val content: List<KugouLanguageTrackDto?>?,
)

private data class KugouLanguageTrackDto(
    val type: Int?,
    val lyricContent: List<List<String?>?>?,
)

private data class KugouLanguageExtensions(
    val translation: List<List<String>>? = null,
    val romanization: List<List<String>>? = null,
)

private fun normalizeLanguageRows(rows: List<List<String?>?>?): List<List<String>>? {
    if (rows == null) return null
    return buildList {
        rows.forEach { row ->
            val values = row ?: return null
            if (values.any { it == null }) return null
            add(values.filterNotNull())
        }
    }
}

private fun List<String>.coalescedOptionalText(): String? = asSequence()
    .map(String::trim)
    .filter(String::isNotEmpty)
    .distinct()
    .toList()
    .takeIf { it.isNotEmpty() }
    ?.joinToString(separator = "\n")

private fun isMetadataLine(line: String): Boolean = KRC_METADATA_REGEX.matches(line)

private fun <T> invalid(): RemoteDataResult<T> = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)

private fun <T> providerFailure(code: Int?, message: String?): RemoteDataResult<T> =
    RemoteDataResult.Failure(RemoteDataError.ProviderFailure(code, message?.takeIf(String::isNotBlank)))

private const val KUGOU_LYRIC_SEARCH_SUCCESS_STATUS = 200
private const val KUGOU_LYRIC_SEARCH_SUCCESS_ERRCODE = 200
private const val KUGOU_LYRIC_DOWNLOAD_SUCCESS_STATUS = 200
private const val KUGOU_LYRIC_DOWNLOAD_SUCCESS_ERROR_CODE = 0
private const val KUGOU_LANGUAGE_ROMANIZATION = 0
private const val KUGOU_LANGUAGE_TRANSLATION = 1
private const val KRC_LANGUAGE_PREFIX = "[language:"
private const val MAX_DECODED_LYRIC_BYTES = 2 * 1024 * 1024
private val KRC_HEADER = byteArrayOf(0x6b, 0x72, 0x63, 0x31)
private val KRC_XOR_KEY = byteArrayOf(
    0x40, 0x47, 0x61, 0x77, 0x5E, 0x32, 0x74, 0x47,
    0x51, 0x36, 0x31, 0x2D, 0xCE.toByte(), 0xD2.toByte(), 0x6E, 0x69,
)
private val KRC_LINE_REGEX = Regex("^\\[(\\d+),(\\d+)](.*)$")
private val KRC_TIMING_PREFIX_REGEX = Regex("^\\[\\d+,")
private val KRC_WORD_REGEX = Regex("<(\\d+),(\\d+),-?\\d+>")
private val KRC_METADATA_REGEX = Regex("^\\[[A-Za-z][A-Za-z0-9_-]*:.*]$")
private val LRC_TIMESTAMP_REGEX = Regex("\\[(\\d{1,6}):(\\d{2})(?:[.:](\\d{1,3}))?]")
private val LRC_TIMING_PREFIX_REGEX = Regex("^\\[\\d{1,6}:")
