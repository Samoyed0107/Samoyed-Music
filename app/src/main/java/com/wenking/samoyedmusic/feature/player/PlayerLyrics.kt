package com.wenking.samoyedmusic.feature.player

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wenking.samoyedmusic.core.model.LyricsLookupEvidence
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.playback.PlaybackQueueEntry
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.PlaybackQueueSource
import com.wenking.samoyedmusic.playback.PlaybackSourceContext
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A timed KRC word. Offsets are relative to the parent line's startPositionMs. */
@Immutable
data class TimedLyricWord(
    val text: String,
    val offsetMs: Long,
    val durationMs: Long,
)

@Immutable
data class TimedLyricLine(
    val text: String,
    val startPositionMs: Long,
    val translation: String? = null,
    val romanization: String? = null,
    val lineDurationMs: Long? = null,
    val words: List<TimedLyricWord> = emptyList(),
)

@Immutable
sealed interface LyricsContent {
    @Immutable
    data class Timed(val lines: List<TimedLyricLine>) : LyricsContent {
        init {
            require(lines.isNotEmpty()) { "Timed lyrics must contain at least one line" }
            require(lines.all { it.text.isNotBlank() }) { "Lyric text must not be blank" }
            require(lines.zipWithNext().all { (first, second) ->
                first.startPositionMs <= second.startPositionMs
            }) { "Timed lyrics must be ordered by start position" }
        }

        fun currentLineIndex(positionMs: Long): Int = lines.indexOfLast { line ->
            line.startPositionMs <= positionMs.coerceAtLeast(0L)
        }.coerceAtLeast(0)
    }

    @Immutable
    data class PlainText(val lines: List<String>) : LyricsContent {
        init {
            require(lines.isNotEmpty()) { "Plain-text lyrics must contain at least one line" }
            require(lines.all(String::isNotBlank)) { "Lyric text must not be blank" }
        }
    }

    data object None : LyricsContent
}

@Immutable
data class PresentedLyricLine(
    val sourceIndex: Int,
    val text: String,
    val startPositionMs: Long? = null,
    val translation: String? = null,
    val romanization: String? = null,
    val lineDurationMs: Long? = null,
    val words: List<TimedLyricWord> = emptyList(),
)

@Immutable
data class LyricPresentation(
    val lines: List<PresentedLyricLine>,
    val currentLineIndex: Int?,
)

fun LyricsContent.standardPreview(
    positionMs: Long,
    maximumVisibleLines: Int,
): LyricPresentation {
    require(maximumVisibleLines in 3..5) { "Standard lyric preview must use three to five lines" }
    return when (this) {
        is LyricsContent.Timed -> {
            val currentSourceIndex = currentLineIndex(positionMs)
            val indices = lyricWindowIndices(lines.size, currentSourceIndex, maximumVisibleLines)
            LyricPresentation(
                lines = indices.map { sourceIndex -> lines[sourceIndex].toPresented(sourceIndex) },
                currentLineIndex = currentSourceIndex - indices.first,
            )
        }

        is LyricsContent.PlainText -> LyricPresentation(
            lines = lines.take(maximumVisibleLines).mapIndexed { index, text ->
                PresentedLyricLine(sourceIndex = index, text = text)
            },
            currentLineIndex = null,
        )

        LyricsContent.None -> LyricPresentation(emptyList(), currentLineIndex = null)
    }
}

fun TimedLyricLine.toPresented(sourceIndex: Int): PresentedLyricLine = PresentedLyricLine(
    sourceIndex = sourceIndex,
    text = text,
    startPositionMs = startPositionMs,
    translation = translation,
    romanization = romanization,
    lineDurationMs = lineDurationMs,
    words = words,
)

@Immutable
data class LyricsBrowseSession(
    val isBrowsing: Boolean = false,
    val candidateLineIndex: Int? = null,
) {
    fun browse(candidateLineIndex: Int, lineCount: Int): LyricsBrowseSession {
        if (candidateLineIndex !in 0 until lineCount) return this
        return copy(isBrowsing = true, candidateLineIndex = candidateLineIndex)
    }

    fun returnToRealtime(): LyricsBrowseSession = LyricsBrowseSession()

    fun activateCandidate(lyrics: LyricsContent.Timed): LyricsSeekRequest? {
        if (!isBrowsing) return null
        val index = candidateLineIndex ?: return null
        val line = lyrics.lines.getOrNull(index) ?: return null
        return LyricsSeekRequest(index, line.startPositionMs)
    }
}

@Immutable
data class LyricsSeekRequest(
    val lineIndex: Int,
    val positionMs: Long,
)

internal data class ParsedLyricWord(
    val text: String,
    val offsetMs: Long,
    val durationMs: Long,
)

internal data class ParsedLyricLine(
    val text: String,
    val startPositionMs: Long?,
    val lineDurationMs: Long? = null,
    val words: List<ParsedLyricWord> = emptyList(),
    val translation: String? = null,
    val romanization: List<String> = emptyList(),
    val providerOrder: Int,
)

internal data class ParsedLyricDocument(
    val lines: List<ParsedLyricLine>,
)

internal fun ParsedLyricDocument.toPlayerLyrics(): LyricsContent {
    val timedRows = lines
        .filter { line -> line.startPositionMs != null && line.text.isNotBlank() }
        .sortedWith(compareBy<ParsedLyricLine> { it.startPositionMs }.thenBy { it.providerOrder })

    if (timedRows.isNotEmpty()) {
        val projected = timedRows
            .groupBy(ParsedLyricLine::startPositionMs)
            .map { (startPositionMs, equalTimestampRows) ->
                val displayText = equalTimestampRows.map(ParsedLyricLine::text)
                    .coalescedDisplayValue()!!
                // If distinct source texts are merged for one timestamp, word
                // offsets are no longer reliably aligned to the resulting text.
                val timedSource = equalTimestampRows.firstOrNull { it.text.trim() == displayText }
                val timedWords = timedSource?.words.orEmpty()
                    .filter { word ->
                        word.text.isNotBlank() && word.offsetMs >= 0L &&
                            word.durationMs > 0L && word.offsetMs <= Long.MAX_VALUE - word.durationMs
                    }
                    .map { word -> TimedLyricWord(word.text, word.offsetMs, word.durationMs) }
                TimedLyricLine(
                    text = displayText,
                    startPositionMs = checkNotNull(startPositionMs),
                    translation = equalTimestampRows.mapNotNull(ParsedLyricLine::translation)
                        .coalescedDisplayValue(),
                    romanization = equalTimestampRows
                        .mapNotNull { line -> line.romanization.coalescedRomanizationValue() }
                        .coalescedDisplayValue(),
                    lineDurationMs = timedSource?.lineDurationMs?.takeIf { it >= 0L },
                    words = timedWords,
                )
            }
        return LyricsContent.Timed(projected)
    }

    val plainLines = lines.map(ParsedLyricLine::text).map(String::trim).filter(String::isNotEmpty)
    return if (plainLines.isNotEmpty()) LyricsContent.PlainText(plainLines) else LyricsContent.None
}

private fun List<String>.coalescedDisplayValue(): String? = asSequence()
    .map(String::trim)
    .filter(String::isNotEmpty)
    .distinct()
    .toList()
    .takeIf(List<String>::isNotEmpty)
    ?.joinToString(separator = "\n")

private fun List<String>.coalescedRomanizationValue(): String? = asSequence()
    .map(String::trim)
    .filter(String::isNotEmpty)
    .joinToString(separator = " ")
    .takeIf(String::isNotEmpty)

internal fun interface PlayerLyricsRepository {
    suspend fun load(evidence: LyricsLookupEvidence): RemoteDataResult<LyricsContent>
}

internal fun Song.lyricsLookupEvidence(): LyricsLookupEvidence? {
    if (PlayerLyricsCatalog.contains(id)) return null
    val canonicalSongRef = RemoteCatalogRef.parseCanonicalId(id)
        ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Song }
    val normalizedAlbumAudioId = providerAlbumAudioId?.trim()?.takeIf(String::isNotEmpty)
    val normalizedHash = hash?.trim()?.takeIf(String::isNotEmpty)
    val keyword = usableLyricsKeyword(title = title, artist = artist)
    if (canonicalSongRef == null && normalizedAlbumAudioId == null && normalizedHash == null && keyword == null) {
        return null
    }
    return LyricsLookupEvidence(
        canonicalSongRef = canonicalSongRef,
        providerAlbumAudioId = normalizedAlbumAudioId,
        hash = normalizedHash,
        durationMs = durationMs?.takeIf { it >= 0L },
        keyword = keyword,
    )
}

internal fun PlaybackQueueEntry.lyricsLookupEvidence(): LyricsLookupEvidence? {
    if (sourceContext is PlaybackSourceContext.DeterministicDemo) return null
    if (song != null && PlayerLyricsCatalog.contains(song.id)) return null

    val backend = (remoteBinding?.provenance as? KugouBackendProvenance.Known)?.backend
        ?: when (val context = sourceContext) {
            is PlaybackSourceContext.PrivateMusicCloudResolution -> when (context.membershipId.sessionNamespace) {
                KugouSessionNamespace.LITE -> KugouBackend.LITE
                else -> KugouBackend.STANDARD
            }
            else -> KugouBackend.STANDARD
        }

    val canonicalSongRef = song?.id?.let(RemoteCatalogRef::parseCanonicalId)
        ?.takeIf { it.provider == RemoteCatalogProvider.Kugou && it.entityKind == RemoteCatalogEntityKind.Song }
    val providerAlbumAudioId = when (val context = sourceContext) {
        is PlaybackSourceContext.KugouProviderNativeResolution ->
            context.providerAlbumAudioId.trim().takeIf(String::isNotEmpty)
        is PlaybackSourceContext.PrivateMusicCloudResolution ->
            context.sourceRef.albumAudioId?.trim()?.takeIf(String::isNotEmpty)
                ?: song?.providerAlbumAudioId?.trim()?.takeIf(String::isNotEmpty)
        else -> song?.providerAlbumAudioId?.trim()?.takeIf(String::isNotEmpty)
    }
    val hash = when (val context = sourceContext) {
        is PlaybackSourceContext.KugouProviderNativeResolution ->
            context.providerHash.trim().takeIf(String::isNotEmpty)
        is PlaybackSourceContext.PrivateMusicCloudResolution ->
            context.sourceRef.providerHash.trim().takeIf(String::isNotEmpty)
                ?: song?.hash?.trim()?.takeIf(String::isNotEmpty)
        else -> song?.hash?.trim()?.takeIf(String::isNotEmpty)
    }
    val localMediaLocation = (sourceContext as? PlaybackSourceContext.LocalMediaLocation)
        ?.location?.trim()?.takeIf(String::isNotEmpty)

    val (keyword, durationMs) = when (val context = sourceContext) {
        is PlaybackSourceContext.PrivateMusicCloudResolution -> {
            val rawFileName = context.sourceRef.fileName
            val cleanedPresentationTitle =
                if (rawFileName != null && presentation.title.trim() == rawFileName.trim()) {
                    cleanFileNameTitle(rawFileName)
                } else {
                    presentation.title
                }
            val resolvedTitle = usableTitle(cleanedPresentationTitle)
                ?: usableTitle(song?.title)
                ?: usableTitle(cleanFileNameTitle(rawFileName))
            val resolvedArtist = usableArtist(presentation.artist)
                ?: usableArtist(song?.artist)
            val resolvedKeyword = resolvedTitle?.let { usableTitle ->
                resolvedArtist?.let { usableArtist -> "$usableArtist - $usableTitle" } ?: usableTitle
            }
            val resolvedDuration = presentation.durationMs?.takeIf { it >= 0L }
                ?: song?.durationMs?.takeIf { it >= 0L }
            resolvedKeyword to resolvedDuration
        }
        is PlaybackSourceContext.KugouProviderNativeResolution -> {
            usableLyricsKeyword(title = presentation.title, artist = presentation.artist) to
                presentation.durationMs?.takeIf { it >= 0L }
        }
        else -> {
            val titleSource = song?.title ?: presentation.title
            val artistSource = song?.artist ?: presentation.artist
            usableLyricsKeyword(title = titleSource, artist = artistSource) to
                (song?.durationMs ?: presentation.durationMs)?.takeIf { it >= 0L }
        }
    }

    if (
        canonicalSongRef == null &&
        hash == null &&
        localMediaLocation == null &&
        keyword == null
    ) {
        return null
    }
    return LyricsLookupEvidence(
        canonicalSongRef = canonicalSongRef,
        providerAlbumAudioId = providerAlbumAudioId,
        hash = hash,
        durationMs = durationMs,
        keyword = keyword,
        backend = backend,
        localMediaLocation = localMediaLocation,
    )
}

private fun cleanFileNameTitle(fileName: String?): String? {
    val trimmed = fileName?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return trimmed.replace(AUDIO_FILE_EXTENSION_REGEX, "").trim().takeIf(String::isNotEmpty)
}

private fun usableTitle(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return trimmed.takeUnless { it.lowercase() in PLACEHOLDER_LYRIC_TITLES }
}

private fun usableArtist(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    return trimmed.takeUnless { it.lowercase() in PLACEHOLDER_LYRIC_ARTISTS }
}

private fun usableLyricsKeyword(title: String?, artist: String?): String? {
    val cleanTitle = usableTitle(title) ?: return null
    val cleanArtist = usableArtist(artist)
    return if (cleanArtist != null) "$cleanArtist - $cleanTitle" else cleanTitle
}

private val PLACEHOLDER_LYRIC_TITLES = setOf("未知歌曲", "云盘歌曲", "unknown", "unknown song", "<unknown>")
private val PLACEHOLDER_LYRIC_ARTISTS = setOf("未知歌手", "unknown", "unknown artist", "<unknown>")
private val AUDIO_FILE_EXTENSION_REGEX =
    Regex("\\.(?:mp3|flac|m4a|aac|ogg|wav|wma|opus|ape|alac|kgm|kgma|vpr|ncm)$", RegexOption.IGNORE_CASE)

@Immutable
internal data class QualifiedLyricsNotificationIdentity(
    val occurrenceId: PlaybackQueueEntryId,
    val source: PlaybackQueueSource,
    val remoteBinding: KugouRemoteBinding?,
    val lookupEvidence: LyricsLookupEvidence?,
    val unavailable: Boolean,
)

internal fun PlaybackQueueEntry.qualifiedLyricsNotificationIdentity(): QualifiedLyricsNotificationIdentity =
    QualifiedLyricsNotificationIdentity(
        occurrenceId = occurrenceId,
        source = source,
        remoteBinding = remoteBinding,
        lookupEvidence = lyricsLookupEvidence(),
        unavailable = isProviderLyricsUnavailable(),
    )

@Immutable
sealed interface PlayerLyricsLoadState {
    val songId: String?

    data object Idle : PlayerLyricsLoadState {
        override val songId: String? = null
    }

    data class Loading(override val songId: String) : PlayerLyricsLoadState
    data class Content(
        override val songId: String,
        val lyrics: LyricsContent,
    ) : PlayerLyricsLoadState
    data class Error(
        override val songId: String,
        val error: RemoteDataError,
    ) : PlayerLyricsLoadState
    data class Unavailable(override val songId: String) : PlayerLyricsLoadState
}

@Immutable
internal data class PlayerLyricsMaterializationSnapshot(
    val identity: QualifiedLyricsNotificationIdentity?,
    val generation: Long,
    val state: PlayerLyricsLoadState,
)

/**
 * The one shared PlayerLyrics materialization authority retained by process scope and observed by UI/service.
 * Playback position remains owned by PlayerUiState and seek requests remain PlayerController calls.
 *
 * Currentness contract: the Kugou lyrics transport is anonymous (userid=0, no account token), so
 * account/session changes alone intentionally do not invalidate an otherwise identical qualified
 * playback occurrence. Occurrence, backend provenance, or provider identity/evidence changes do
 * change [QualifiedLyricsNotificationIdentity] and therefore cancel/restart the request.
 */
@Stable
class PlayerLyrics internal constructor(
    private val repository: PlayerLyricsRepository,
    private val requestScope: CoroutineScope,
) {
    private val generation = AtomicLong(0L)
    private var currentSong: Song? = null
    private var currentPlaybackKey: String? = null
    private var currentLookupEvidence: LyricsLookupEvidence? = null
    private var currentQualifiedLyricsIdentity: QualifiedLyricsNotificationIdentity? = null
    private var requestJob: Job? = null

    // Raw provider layers never escape through the visible state until the
    // user explicitly chooses a supported mode. System/OEM publishers observe this raw holder.
    private val sourceStateHolder = mutableStateOf<PlayerLyricsLoadState>(PlayerLyricsLoadState.Idle)
    private var materializationObserver: ((PlayerLyricsMaterializationSnapshot) -> Unit)? = null
    private var sourceState: PlayerLyricsLoadState
        get() = sourceStateHolder.value
        set(value) {
            sourceStateHolder.value = value
            materializationObserver?.invoke(materializationSnapshot())
        }

    var displaySelection: LyricsDisplaySelection by mutableStateOf(LyricsDisplaySelection())
        private set

    val displayCapabilities: LyricsDisplayCapabilities
        get() = (sourceState as? PlayerLyricsLoadState.Content)
            ?.lyrics?.displayCapabilities() ?: LyricsDisplayCapabilities()

    val displayMode: LyricsDisplayMode
        get() = displaySelection.resolved(displayCapabilities)

    val state: PlayerLyricsLoadState
        get() = when (val loaded = sourceState) {
            is PlayerLyricsLoadState.Content -> loaded.copy(
                lyrics = loaded.lyrics.forDisplayMode(displayMode),
            )
            else -> loaded
        }

    /** Called by player UI controls, never by the Provider or the audio engine. */
    fun toggleDisplayMode(requested: LyricsDisplayMode) {
        displaySelection = displaySelection.toggle(requested, displayCapabilities)
    }

    val content: LyricsContent?
        get() = (state as? PlayerLyricsLoadState.Content)?.lyrics

    internal fun setMaterializationObserver(observer: ((PlayerLyricsMaterializationSnapshot) -> Unit)?) {
        materializationObserver = observer
        observer?.invoke(materializationSnapshot())
    }

    internal fun materializationSnapshot(): PlayerLyricsMaterializationSnapshot =
        PlayerLyricsMaterializationSnapshot(
            identity = currentQualifiedLyricsIdentity,
            generation = generation.get(),
            state = sourceState,
        )

    internal fun acceptCurrentSong(song: Song?) {
        acceptCurrentPlaybackIdentity(
            playbackKey = song?.id,
            song = song,
            lookupEvidence = song?.lyricsLookupEvidence(),
            unavailable = false,
            qualifiedIdentity = null,
        )
    }

    internal fun acceptCurrentPlayback(entry: PlaybackQueueEntry?) {
        val song = entry?.song
        val playbackKey = entry?.lyricsPlaybackKey()
        val qualifiedIdentity = entry?.qualifiedLyricsNotificationIdentity()
        acceptCurrentPlaybackIdentity(
            playbackKey = playbackKey,
            song = song,
            lookupEvidence = qualifiedIdentity?.lookupEvidence,
            unavailable = qualifiedIdentity?.unavailable == true,
            qualifiedIdentity = qualifiedIdentity,
        )
    }

    private fun acceptCurrentPlaybackIdentity(
        playbackKey: String?,
        song: Song?,
        lookupEvidence: LyricsLookupEvidence?,
        unavailable: Boolean,
        qualifiedIdentity: QualifiedLyricsNotificationIdentity?,
    ) {
        if (
            currentPlaybackKey == playbackKey &&
            currentLookupEvidence == lookupEvidence &&
            currentQualifiedLyricsIdentity == qualifiedIdentity
        ) {
            currentSong = song
            return
        }
        requestJob?.cancel()
        requestJob = null
        generation.incrementAndGet()
        displaySelection = LyricsDisplaySelection()
        currentSong = song
        currentPlaybackKey = playbackKey
        currentLookupEvidence = lookupEvidence
        currentQualifiedLyricsIdentity = qualifiedIdentity

        if (playbackKey == null) {
            sourceState = PlayerLyricsLoadState.Idle
            return
        }

        if (unavailable) {
            sourceState = PlayerLyricsLoadState.Unavailable(playbackKey)
            return
        }

        if (lookupEvidence == null) {
            sourceState = PlayerLyricsLoadState.Content(
                playbackKey,
                song?.let { PlayerLyricsCatalog.forSong(it.id) } ?: LyricsContent.None,
            )
            return
        }

        startRemoteRequest(playbackKey, lookupEvidence, qualifiedIdentity)
    }

    internal fun retryCurrentSong() {
        val playbackKey = currentPlaybackKey ?: return
        val lookupEvidence = currentLookupEvidence ?: return
        val currentState = sourceState
        if (currentState !is PlayerLyricsLoadState.Error || currentState.songId != playbackKey) return
        startRemoteRequest(playbackKey, lookupEvidence, currentQualifiedLyricsIdentity)
    }

    private fun startRemoteRequest(
        playbackKey: String,
        lookupEvidence: LyricsLookupEvidence,
        qualifiedIdentity: QualifiedLyricsNotificationIdentity?,
    ) {
        requestJob?.cancel()
        val requestGeneration = generation.incrementAndGet()
        sourceState = PlayerLyricsLoadState.Loading(playbackKey)
        requestJob = requestScope.launch {
            val result = repository.load(lookupEvidence)
            if (
                generation.get() != requestGeneration ||
                currentPlaybackKey != playbackKey ||
                currentLookupEvidence != lookupEvidence ||
                currentQualifiedLyricsIdentity != qualifiedIdentity
            ) return@launch

            sourceState = when (result) {
                is RemoteDataResult.Success -> PlayerLyricsLoadState.Content(playbackKey, result.value)
                is RemoteDataResult.Failure -> PlayerLyricsLoadState.Error(playbackKey, result.error)
            }
        }
    }
}

internal fun PlayerLyricsLoadState.presentationMessage(): String? = when (this) {
    PlayerLyricsLoadState.Idle -> "暂无歌词"
    is PlayerLyricsLoadState.Loading -> "歌词加载中…"
    is PlayerLyricsLoadState.Error -> "歌词加载失败，请稍后重试"
    is PlayerLyricsLoadState.Unavailable -> "当前播放来源暂不支持歌词"
    is PlayerLyricsLoadState.Content -> if (lyrics == LyricsContent.None) "暂无歌词" else null
}

private fun PlaybackQueueEntry.lyricsPlaybackKey(): String = buildString {
    append("occ=")
    append(occurrenceId.value)
    append("|source=")
    append(source.name)
    remoteBinding?.let { binding ->
        append("|backend=")
        append(
            when (val provenance = binding.provenance) {
                is KugouBackendProvenance.Known -> provenance.backend.name
                KugouBackendProvenance.UnknownLegacy -> "LEGACY_UNKNOWN"
            },
        )
        append("|native=")
        append(binding.nativeIdentity.role.name)
        append(':')
        append(binding.nativeIdentity.value)
    }
}

private fun PlaybackQueueEntry.isProviderLyricsUnavailable(): Boolean = false

object PlayerLyricsCatalog {
    private val lyricsBySongId: Map<String, LyricsContent> = mapOf(
        "song-001" to timedLyricsOf(
            "风经过的地方 留下一点微光",
            "我们沿着安静街道慢慢走",
            "把今天收进温柔的晚风",
            "等城市的灯一盏一盏亮起",
            "明天也会有新的方向",
            "云散开以后 看见远方",
            "这一程有你就不慌张",
            translationAt = 3 to "We keep today's memories in the gentle evening breeze",
        ),
        "song-002" to timedLyricsOf(
            "夜色沿着海岸慢慢降落",
            "远处的船灯回应着星河",
            "我们在风里听见同一首歌",
            "让未说完的话随浪漂泊",
            "天亮以前都不必告别",
            "航线穿过沉睡的岛屿",
            "微光会带我们回到这里",
        ),
        "song-003" to timedLyricsOf(
            "云层让出一束清晨的光",
            "白色海岸线延伸到远方",
            "潮汐把旧日的脚印收藏",
            "我们并肩迎着风的方向",
            "听见夏天再次回响",
            "浪花写下透明的愿望",
            "等下一次晴朗",
        ),
        "song-004" to timedLyricsOf(
            "长街还亮着昨夜的灯",
            "行囊里装着未寄出的信",
            "走过四季才懂得安静",
            "每一次相逢都值得珍惜",
            "人间有风也有好光景",
            "把疲惫交给远方的云",
            "再慢慢走向新的黎明",
        ),
        "song-005" to timedLyricsOf(
            "如果时间愿意停在这里",
            "我会把答案写进风里",
            "绕过人海再与你相遇",
            "所有错过都有了意义",
            "如果可以就别再远离",
            "让星光照亮沉默的心",
            "明天醒来仍然是你",
        ),
        "song-006" to timedLyricsOf(
            "晚风轻轻吹过旧窗台",
            "熟悉旋律从巷口传来",
            "月光落在你的衣摆",
            "心事像花一样盛开",
            "不说告别也不必等待",
            "沿着灯火慢慢回来",
            "今夜的温柔一直都在",
        ),
        "song-007" to LyricsContent.PlainText(
            listOf(
                "夏夜把最后的云点亮",
                "烟火在远处写下愿望",
                "我们抬头看同一片光",
                "短暂也能成为漫长",
                "风把笑声带去远方",
                "故事仍留在这条街上",
                "等下一颗星重新登场",
            ),
        ),
        "song-008" to LyricsContent.None,
    )

    internal fun contains(songId: String): Boolean = songId in lyricsBySongId

    fun forSong(songId: String): LyricsContent = lyricsBySongId[songId] ?: LyricsContent.None
}

private fun timedLyricsOf(
    vararg text: String,
    translationAt: Pair<Int, String>? = null,
): LyricsContent.Timed = LyricsContent.Timed(
    lines = text.mapIndexed { index, line ->
        TimedLyricLine(
            text = line,
            startPositionMs = index * 30_000L,
            translation = translationAt
                ?.takeIf { (translationIndex, _) -> translationIndex == index }
                ?.second,
        )
    },
)
