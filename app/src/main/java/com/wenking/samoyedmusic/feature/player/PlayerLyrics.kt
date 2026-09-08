package com.wenking.samoyedmusic.feature.player

import androidx.compose.runtime.Immutable

@Immutable
data class TimedLyricLine(
    val text: String,
    val startPositionMs: Long,
    val translation: String? = null,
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
