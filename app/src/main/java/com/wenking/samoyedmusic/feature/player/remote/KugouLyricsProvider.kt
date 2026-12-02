package com.wenking.samoyedmusic.feature.player.remote

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import com.wenking.samoyedmusic.core.model.LyricsLookupEvidence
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
import java.text.Normalizer
import java.util.Base64
import java.util.Locale
import java.util.zip.InflaterInputStream
import kotlin.math.abs
import okhttp3.Request

internal data class KugouLyricCandidate(
    val id: String,
    val accessKey: String,
    val providerOrder: Int,
    val song: String? = null,
    val singer: String? = null,
    val duration: Long? = null,
    val score: Int? = null,
)

internal data class KugouLyricDownloadPayload(
    val format: KugouLyricFormat,
    val base64Content: String,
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
    @Suppress("unused") private val gson: Gson = Gson(),
) {
    fun parse(body: String): RemoteDataResult<List<KugouLyricCandidate>> {
        val root = try {
            JsonParser.parseString(body)
        } catch (_: JsonParseException) {
            return invalid()
        } catch (_: RuntimeException) {
            return invalid()
        }
        if (!root.isJsonObject) return invalid()
        val envelope = root.asJsonObject
        val status = envelope.strictIntField("status") ?: return invalid()
        val errorCode = envelope.strictIntField("errcode") ?: return invalid()
        if (status != KUGOU_LYRIC_SEARCH_SUCCESS_STATUS || errorCode != KUGOU_LYRIC_SEARCH_SUCCESS_ERRCODE) {
            return providerFailure(
                code = errorCode,
                message = envelope.optionalStringField("errmsg") ?: envelope.optionalStringField("info"),
            )
        }
        val candidates = envelope.get("candidates")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
            ?: return invalid()
        val parsed = ArrayList<KugouLyricCandidate>(candidates.size())
        candidates.forEachIndexed { index, element ->
            if (!element.isJsonObject) return@forEachIndexed
            val candidate = element.asJsonObject
            val id = candidate.identifierField("id") ?: return@forEachIndexed
            val accessKey = candidate.identifierField("accesskey") ?: return@forEachIndexed
            parsed += KugouLyricCandidate(
                id = id,
                accessKey = accessKey,
                providerOrder = index,
                song = candidate.optionalStringField("song"),
                singer = candidate.optionalStringField("singer"),
                duration = candidate.optionalLongField("duration")?.takeIf { it > 0L },
                score = candidate.optionalIntField("score"),
            )
        }
        return RemoteDataResult.Success(parsed)
    }

    private fun JsonObject.strictIntField(name: String): Int? {
        val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
        return when {
            primitive.isNumber -> try {
                primitive.asBigDecimal.intValueExact()
            } catch (_: ArithmeticException) {
                null
            } catch (_: NumberFormatException) {
                null
            }
            primitive.isString -> primitive.asString.trim().toIntOrNull()
            else -> null
        }
    }

    private fun JsonObject.identifierField(name: String): String? {
        val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
        if (!primitive.isString && !primitive.isNumber) return null
        return primitive.asString.trim().takeIf(String::isNotEmpty)
    }

    private fun JsonObject.optionalStringField(name: String): String? {
        val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
        if (!primitive.isString) return null
        return primitive.asString.trim().takeIf(String::isNotEmpty)
    }

    private fun JsonObject.optionalLongField(name: String): Long? {
        val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
        return when {
            primitive.isNumber -> try {
                primitive.asBigDecimal.longValueExact()
            } catch (_: ArithmeticException) {
                null
            } catch (_: NumberFormatException) {
                null
            }
            primitive.isString -> primitive.asString.trim().toLongOrNull()
            else -> null
        }
    }

    private fun JsonObject.optionalIntField(name: String): Int? = strictIntField(name)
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

internal data class ParsedKeywordQuery(
    val rawKeyword: String,
    val queryArtist: String?,
    val queryTitle: String,
)

internal fun orderKugouLyricCandidates(
    candidates: List<KugouLyricCandidate>,
    evidence: LyricsLookupEvidence,
): List<KugouLyricCandidate> {
    val base = candidates.sortedBy(KugouLyricCandidate::providerOrder)
    val keywordOnly = evidence.hash.isNullOrBlank() && evidence.providerAlbumAudioId.isNullOrBlank()
    val targetDurationMs = evidence.durationMs?.takeIf { it > 0L }
    if (!keywordOnly) {
        if (targetDurationMs == null || base.none { it.duration?.takeIf { duration -> duration > 0L } != null }) {
            return base
        }
        return base.sortedWith(
            compareBy<KugouLyricCandidate>(
                { candidate ->
                    val candidateDuration = candidate.duration?.takeIf { it > 0L }
                    when {
                        candidateDuration == null -> 1
                        abs(candidateDuration - targetDurationMs) <= CLOSE_DURATION_TOLERANCE_MS -> 0
                        else -> 2
                    }
                },
                { candidate ->
                    val candidateDuration = candidate.duration?.takeIf { it > 0L }
                    when {
                        candidateDuration == null -> Long.MAX_VALUE
                        abs(candidateDuration - targetDurationMs) > CLOSE_DURATION_TOLERANCE_MS ->
                            abs(candidateDuration - targetDurationMs)
                        else -> 0L
                    }
                },
                { it.providerOrder },
            ),
        )
    }

    val parsedQuery = parseKeywordQuery(evidence.keyword)
    return base
        .map { candidate -> candidate to scoreKeywordCandidate(candidate, parsedQuery, targetDurationMs) }
        .sortedWith(
            compareBy<Pair<KugouLyricCandidate, Int>>(
                { (candidate, _) ->
                    if (targetDurationMs == null) {
                        0
                    } else {
                        val candidateDuration = candidate.duration?.takeIf { it > 0L }
                        when {
                            candidateDuration == null -> 1
                            abs(candidateDuration - targetDurationMs) <= CLOSE_DURATION_TOLERANCE_MS -> 0
                            else -> 2
                        }
                    }
                },
                { (_, score) -> -score },
                { (candidate, _) ->
                    val candidateDuration = candidate.duration?.takeIf { it > 0L }
                    if (targetDurationMs == null || candidateDuration == null) {
                        Long.MAX_VALUE
                    } else {
                        abs(candidateDuration - targetDurationMs)
                    }
                },
                { (candidate, _) -> candidate.providerOrder },
            ),
        )
        .map { it.first }
}

internal fun parseKeywordQuery(keyword: String?): ParsedKeywordQuery? {
    val trimmed = keyword?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val separatorIndex = trimmed.indexOf(" - ")
    if (separatorIndex >= 0) {
        val left = trimmed.substring(0, separatorIndex).trim()
        val right = trimmed.substring(separatorIndex + 3).trim()
        if (left.isNotEmpty() && right.isNotEmpty()) {
            return ParsedKeywordQuery(
                rawKeyword = trimmed,
                queryArtist = left,
                queryTitle = right,
            )
        }
    }
    return ParsedKeywordQuery(
        rawKeyword = trimmed,
        queryArtist = null,
        queryTitle = trimmed,
    )
}

internal fun scoreKeywordCandidate(
    candidate: KugouLyricCandidate,
    query: ParsedKeywordQuery?,
    targetDurationMs: Long?,
): Int {
    var total = 0
    if (query != null) {
        total += scoreCandidateTitle(candidate.song, query.queryTitle)
        total += scoreCandidateArtist(candidate.singer, query.queryArtist)
        val queryVariantTags = extractVariantTags(query.rawKeyword)
        val candidateVariantTags = extractVariantTags(candidate.song) + extractVariantTags(candidate.singer)
        if (candidateVariantTags.any { it !in queryVariantTags }) {
            total -= KEYWORD_VARIANT_MISMATCH_PENALTY
        }
    }
    total += candidate.score?.coerceIn(0, 100)?.div(5) ?: 0
    val candidateDuration = candidate.duration?.takeIf { it > 0L }
    if (targetDurationMs != null && candidateDuration != null) {
        val diffMs = abs(candidateDuration - targetDurationMs)
        total += when {
            diffMs <= 2_000L -> 15
            diffMs <= 5_000L -> 8
            diffMs <= CLOSE_DURATION_TOLERANCE_MS -> 2
            else -> 0
        }
    }
    return total
}

private fun scoreCandidateTitle(candidateSong: String?, queryTitle: String): Int {
    val rawCandidate = candidateSong?.trim()?.takeIf(String::isNotEmpty) ?: return 0
    val normalizedQuery = normalizeMatchText(queryTitle)
    if (normalizedQuery.isEmpty()) return 0
    val normalizedCandidate = normalizeMatchText(rawCandidate)
    if (normalizedCandidate.isEmpty()) return -KEYWORD_TITLE_MISMATCH_PENALTY
    if (normalizedCandidate == normalizedQuery) return KEYWORD_TITLE_EXACT_SCORE

    val strippedQuery = normalizeMatchText(stripParentheticals(queryTitle))
    val strippedCandidate = normalizeMatchText(stripParentheticals(rawCandidate))
    if (
        strippedCandidate.isNotEmpty() &&
        (strippedCandidate == normalizedQuery ||
            (strippedQuery.isNotEmpty() && strippedCandidate == strippedQuery))
    ) {
        return KEYWORD_TITLE_STRIPPED_EXACT_SCORE
    }

    if (
        normalizedCandidate.contains(normalizedQuery) ||
        normalizedQuery.contains(normalizedCandidate) ||
        (strippedQuery.isNotEmpty() && strippedCandidate.isNotEmpty() &&
            (strippedCandidate.contains(strippedQuery) || strippedQuery.contains(strippedCandidate)))
    ) {
        return KEYWORD_TITLE_CONTAINMENT_SCORE
    }

    return -KEYWORD_TITLE_MISMATCH_PENALTY
}

private fun scoreCandidateArtist(candidateSinger: String?, queryArtist: String?): Int {
    val rawQueryArtist = queryArtist?.trim()?.takeIf(String::isNotEmpty) ?: return 0
    val rawCandidateSinger = candidateSinger?.trim()?.takeIf(String::isNotEmpty) ?: return 0
    val normalizedQuery = normalizeMatchText(rawQueryArtist)
    if (normalizedQuery.isEmpty()) return 0
    val normalizedCandidate = normalizeMatchText(rawCandidateSinger)
    if (normalizedCandidate.isEmpty()) return -KEYWORD_ARTIST_MISMATCH_PENALTY
    if (normalizedCandidate == normalizedQuery) return KEYWORD_ARTIST_EXACT_SCORE

    val queryTokens = splitArtistTokens(rawQueryArtist)
    val candidateTokens = splitArtistTokens(rawCandidateSinger)
    if (queryTokens.isNotEmpty() && candidateTokens.any { it in queryTokens }) {
        return KEYWORD_ARTIST_OVERLAP_SCORE
    }
    return -KEYWORD_ARTIST_MISMATCH_PENALTY
}

private fun splitArtistTokens(raw: String): Set<String> {
    val normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC)
    return ARTIST_DELIMITER_REGEX.split(normalized)
        .asSequence()
        .map(::normalizeMatchText)
        .filter(String::isNotEmpty)
        .toSet()
}

private fun stripParentheticals(raw: String): String {
    val normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC)
    return PARENTHETICAL_REGEX.replace(normalized, " ")
}

private fun normalizeMatchText(raw: String): String {
    val normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC)
    val sb = StringBuilder(normalized.length)
    var lastWasSpace = true
    for (ch in normalized) {
        if (ch.isLetterOrDigit()) {
            sb.append(ch.lowercaseChar())
            lastWasSpace = false
        } else if (!lastWasSpace) {
            sb.append(' ')
            lastWasSpace = true
        }
    }
    if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
        sb.setLength(sb.length - 1)
    }
    return sb.toString()
}

private fun extractVariantTags(raw: String?): Set<String> {
    val text = raw?.trim()?.takeIf(String::isNotEmpty) ?: return emptySet()
    val normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
    val tags = mutableSetOf<String>()
    ASCII_VARIANT_TAG_REGEX.findAll(normalized).forEach { match ->
        tags += match.groupValues[1]
    }
    for (tag in CJK_VARIANT_TAGS) {
        if (normalized.contains(tag)) {
            tags += tag
        }
    }
    return tags
}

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
            KugouLyricFormat.Lrc -> {
                if (decodedBytes.size > MAX_DECODED_LYRIC_BYTES) return invalid()
                decodeUtf8(decodedBytes, KugouLyricFormat.Lrc) ?: return invalid()
            }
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
        return decodeUtf8(inflated, KugouLyricFormat.Krc)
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

    private fun decodeUtf8(bytes: ByteArray, format: KugouLyricFormat): String? = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        val replaced = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: RuntimeException) {
            return null
        }
        replaced.takeIf { hasValidTimestampLine(it, format) }
    } catch (_: RuntimeException) {
        null
    }

    private fun hasValidTimestampLine(text: String, format: KugouLyricFormat): Boolean =
        text.lineSequence().any { rawPhysicalLine ->
            val line = rawPhysicalLine.removePrefix("\uFEFF").trimEnd('\r')
            when (format) {
                KugouLyricFormat.Krc -> {
                    val match = KRC_LINE_REGEX.matchEntire(line) ?: return@any false
                    if (match.groupValues[1].toLongOrNull() == null ||
                        match.groupValues[2].toLongOrNull() == null
                    ) return@any false
                    val body = KRC_WORD_REGEX.replace(match.groupValues[3], "")
                    body.any { ch -> !ch.isWhitespace() && ch != '\uFFFD' }
                }
                KugouLyricFormat.Lrc -> {
                    val timestamps = leadingLrcTimestamps(line)
                    val hasValidStamp = timestamps.any { match -> parseLrcTimestamp(match) != null }
                    if (!hasValidStamp) return@any false
                    val body = line.substring(timestamps.last().range.last + 1)
                    body.any { ch -> !ch.isWhitespace() && ch != '\uFFFD' }
                }
            }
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
                    val parsed = parseKrcTimedLine(line, providerOrder) ?: return@forEach
                    rawLines += parsed
                    providerOrder++
                }
                isMetadataLine(line) || line.isBlank() -> Unit
                KRC_TIMING_PREFIX_REGEX.containsMatchIn(line) -> Unit
                else -> rawLines += ParsedLyricLine(text = line, startPositionMs = null, providerOrder = providerOrder++)
            }
        }

        if (rawLines.isEmpty()) return null
        val extensions = parseLanguageExtensions(languagePayload)
        return ParsedLyricDocument(alignLanguageExtensions(rawLines, extensions))
    }

    fun parseLrc(text: String): ParsedLyricDocument? {
        val lines = mutableListOf<ParsedLyricLine>()
        var providerOrder = 0
        text.lineSequence().forEach { rawPhysicalLine ->
            val line = rawPhysicalLine.removePrefix("\uFEFF").trimEnd('\r')
            val timestamps = leadingLrcTimestamps(line)
            if (timestamps.isNotEmpty()) {
                val textStart = timestamps.last().range.last + 1
                val lyricText = line.substring(textStart)
                timestamps.forEach { match ->
                    val startMs = parseLrcTimestamp(match) ?: return@forEach
                    lines += ParsedLyricLine(
                        text = lyricText,
                        startPositionMs = startMs,
                        providerOrder = providerOrder++,
                    )
                }
            } else if (LRC_TIMING_PREFIX_REGEX.containsMatchIn(line)) {
                Unit
            } else if (!isMetadataLine(line) && line.isNotBlank()) {
                lines += ParsedLyricLine(text = line, startPositionMs = null, providerOrder = providerOrder++)
            }
        }
        if (lines.isEmpty()) return null
        return ParsedLyricDocument(lines)
    }

    private fun parseKrcTimedLine(line: String, providerOrder: Int): ParsedLyricLine? {
        val lineMatch = KRC_LINE_REGEX.matchEntire(line) ?: return null
        val startMs = lineMatch.groupValues[1].toLongOrNull() ?: return null
        val lineDurationMs = lineMatch.groupValues[2].toLongOrNull() ?: return null
        val body = lineMatch.groupValues[3]
        val wordMatches = KRC_WORD_REGEX.findAll(body).toList()
        if (wordMatches.isEmpty()) {
            return ParsedLyricLine(
                text = body,
                startPositionMs = startMs,
                lineDurationMs = lineDurationMs,
                words = emptyList(),
                providerOrder = providerOrder,
            )
        }
        val words = extractKrcWords(body, wordMatches)
        return if (words != null) {
            ParsedLyricLine(
                text = words.joinToString(separator = "", transform = ParsedLyricWord::text),
                startPositionMs = startMs,
                lineDurationMs = lineDurationMs,
                words = words,
                providerOrder = providerOrder,
            )
        } else {
            ParsedLyricLine(
                text = KRC_WORD_REGEX.replace(body, ""),
                startPositionMs = startMs,
                lineDurationMs = lineDurationMs,
                words = emptyList(),
                providerOrder = providerOrder,
            )
        }
    }

    private fun extractKrcWords(
        body: String,
        wordMatches: List<MatchResult>,
    ): List<ParsedLyricWord>? {
        if (wordMatches.first().range.first != 0) return null
        return wordMatches.mapIndexed { index, match ->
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
        if (rows == null || rows.isEmpty() || lines.isEmpty()) return emptyMap()
        val allIndices = lines.indices.toList()
        val timedIndices = lines.indices.filter { lines[it].startPositionMs != null }
        if (timedIndices.isNotEmpty() && timedIndices.size < allIndices.size) {
            if (rows.size == timedIndices.size) {
                return timedIndices.indices.associate { idx -> timedIndices[idx] to rows[idx] }
            }
            tryAlignWithTrailingBlankTrim(lines, timedIndices, rows)?.let { return it }
        }
        if (rows.size == allIndices.size) {
            return allIndices.indices.associate { idx -> allIndices[idx] to rows[idx] }
        }
        tryAlignWithTrailingBlankTrim(lines, allIndices, rows)?.let { return it }
        return emptyMap()
    }

    private fun tryAlignWithTrailingBlankTrim(
        lines: List<ParsedLyricLine>,
        targetIndices: List<Int>,
        rows: List<List<String>>,
    ): Map<Int, List<String>>? {
        if (targetIndices.isEmpty() || rows.isEmpty()) return null
        return when {
            rows.size == targetIndices.size ->
                targetIndices.indices.associate { idx -> targetIndices[idx] to rows[idx] }
            rows.size > targetIndices.size -> {
                if (rows.subList(targetIndices.size, rows.size).all { row -> row.all(String::isBlank) }) {
                    targetIndices.indices.associate { idx -> targetIndices[idx] to rows[idx] }
                } else {
                    null
                }
            }
            else -> {
                val trailingAllBlank =
                    targetIndices.subList(rows.size, targetIndices.size).all { lineIdx -> lines[lineIdx].text.isBlank() }
                val alignsBlankLineWithNonBlankRow = rows.indices.any { idx ->
                    lines[targetIndices[idx]].text.isBlank() && rows[idx].any(String::isNotBlank)
                }
                if (trailingAllBlank && !alignsBlankLineWithNonBlankRow) {
                    rows.indices.associate { idx -> targetIndices[idx] to rows[idx] }
                } else {
                    null
                }
            }
        }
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
    override suspend fun load(evidence: LyricsLookupEvidence): RemoteDataResult<LyricsContent> {
        val searchRequest = try {
            searchRequestFactory.create(evidence)
        } catch (_: IllegalArgumentException) {
            return invalid()
        }
        val candidates = when (val search = executeAndParse(searchRequest, searchParser::parse)) {
            is RemoteDataResult.Failure -> return search
            is RemoteDataResult.Success -> search.value
        }
        val orderedCandidates = orderKugouLyricCandidates(candidates, evidence)
            .take(MAX_LYRIC_CANDIDATE_ATTEMPTS)
        if (orderedCandidates.isEmpty()) {
            return RemoteDataResult.Success(LyricsContent.None)
        }

        var lastFailure: RemoteDataResult.Failure? = null
        for (candidate in orderedCandidates) {
            for (format in CANDIDATE_DOWNLOAD_FORMATS) {
                val downloadRequest = try {
                    downloadRequestFactory.create(
                        lyricId = candidate.id,
                        accessKey = candidate.accessKey,
                        format = format,
                        backend = evidence.backend,
                    )
                } catch (_: IllegalArgumentException) {
                    lastFailure = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
                    continue
                }
                val payload = when (val download = executeAndParse(downloadRequest, downloadParser::parse)) {
                    is RemoteDataResult.Failure -> {
                        lastFailure = download
                        continue
                    }
                    is RemoteDataResult.Success -> download.value
                }
                when (val decoded = decoder.decode(payload)) {
                    is RemoteDataResult.Success -> {
                        val lyrics = decoded.value.toPlayerLyrics()
                        if (lyrics != LyricsContent.None) {
                            return RemoteDataResult.Success(lyrics)
                        }
                        lastFailure = RemoteDataResult.Failure(RemoteDataError.InvalidResponse)
                    }
                    is RemoteDataResult.Failure -> {
                        lastFailure = decoded
                    }
                }
            }
        }
        return lastFailure ?: RemoteDataResult.Success(LyricsContent.None)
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
    return rows.map { row -> row?.filterNotNull().orEmpty() }
}

private fun leadingLrcTimestamps(line: String): List<MatchResult> {
    val matches = mutableListOf<MatchResult>()
    var cursor = 0
    while (cursor < line.length) {
        val match = LRC_TIMESTAMP_REGEX.find(line, cursor)?.takeIf { it.range.first == cursor } ?: break
        matches += match
        cursor = match.range.last + 1
    }
    return matches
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
private const val CLOSE_DURATION_TOLERANCE_MS = 15_000L
private const val KEYWORD_TITLE_EXACT_SCORE = 100
private const val KEYWORD_TITLE_STRIPPED_EXACT_SCORE = 80
private const val KEYWORD_TITLE_CONTAINMENT_SCORE = 35
private const val KEYWORD_TITLE_MISMATCH_PENALTY = 40
private const val KEYWORD_ARTIST_EXACT_SCORE = 80
private const val KEYWORD_ARTIST_OVERLAP_SCORE = 55
private const val KEYWORD_ARTIST_MISMATCH_PENALTY = 35
private const val KEYWORD_VARIANT_MISMATCH_PENALTY = 60
private const val MAX_LYRIC_CANDIDATE_ATTEMPTS = 3
private val PARENTHETICAL_REGEX = Regex("""[\(\[【（][^\)\]】）]*[\)\]】）]""")
private val ARTIST_DELIMITER_REGEX = Regex("""(?i)(?:\s*[/、,&]\s*|\s+(?:feat\.?|featuring|ft\.?)\s+)""")
private val ASCII_VARIANT_TAG_REGEX = Regex("""(?<![a-z])(dj|remix|live|cover|karaoke|ktv)(?![a-z])""")
private val CJK_VARIANT_TAGS = listOf("翻唱", "伴奏", "纯音乐", "变速", "加速", "降调")
private val CANDIDATE_DOWNLOAD_FORMATS = listOf(KugouLyricFormat.Krc, KugouLyricFormat.Lrc)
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
