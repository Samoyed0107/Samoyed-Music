package com.kugouconcept.pad.feature.player

import androidx.compose.runtime.Immutable

@Immutable
data class FakeLyricLine(
    val text: String,
    val startPositionMs: Long,
    val translation: String? = null,
)

@Immutable
data class LyricPreview(
    val lines: List<FakeLyricLine>,
    val currentLineIndex: Int,
) {
    init {
        require(lines.isNotEmpty()) { "Lyric preview must contain at least one line" }
        require(currentLineIndex in lines.indices) { "Current lyric line must be in range" }
    }
}

@Immutable
data class FakeLyrics(
    val lines: List<FakeLyricLine>,
) {
    init {
        require(lines.isNotEmpty()) { "Fake lyrics must contain at least one line" }
        require(lines.all { it.text.isNotBlank() }) { "Lyric text must not be blank" }
        require(lines.zipWithNext().all { (first, second) ->
            first.startPositionMs <= second.startPositionMs
        }) { "Lyric lines must be ordered by start position" }
    }

    fun selectionAt(positionMs: Long): LyricPreview {
        val currentLineIndex = lines.indexOfLast { line ->
            line.startPositionMs <= positionMs.coerceAtLeast(0L)
        }.coerceAtLeast(0)
        return LyricPreview(lines = lines, currentLineIndex = currentLineIndex)
    }
}

object FakeLyricsData {
    private val lyricsBySongId = mapOf(
        "song-001" to lyricsOf(
            "风经过的地方 留下一点微光",
            "我们沿着安静街道慢慢走",
            "把今天收进温柔的晚风",
            "等城市的灯一盏一盏亮起",
            "明天也会有新的方向",
            "云散开以后 看见远方",
            "这一程有你就不慌张",
            translationAt = 3 to "We keep today's memories in the gentle evening breeze",
        ),
        "song-002" to lyricsOf(
            "夜色沿着海岸慢慢降落",
            "远处的船灯回应着星河",
            "我们在风里听见同一首歌",
            "让未说完的话随浪漂泊",
            "天亮以前都不必告别",
            "航线穿过沉睡的岛屿",
            "微光会带我们回到这里",
            translationAt = 4 to "Let the unspoken words drift with the waves",
        ),
        "song-003" to lyricsOf(
            "云层让出一束清晨的光",
            "白色海岸线延伸到远方",
            "潮汐把旧日的脚印收藏",
            "我们并肩迎着风的方向",
            "听见夏天再次回响",
            "浪花写下透明的愿望",
            "等下一次晴朗",
        ),
        "song-004" to lyricsOf(
            "长街还亮着昨夜的灯",
            "行囊里装着未寄出的信",
            "走过四季才懂得安静",
            "每一次相逢都值得珍惜",
            "人间有风也有好光景",
            "把疲惫交给远方的云",
            "再慢慢走向新的黎明",
        ),
        "song-005" to lyricsOf(
            "如果时间愿意停在这里",
            "我会把答案写进风里",
            "绕过人海再与你相遇",
            "所有错过都有了意义",
            "如果可以就别再远离",
            "让星光照亮沉默的心",
            "明天醒来仍然是你",
            translationAt = 2 to "If time could pause here for a while",
        ),
        "song-006" to lyricsOf(
            "晚风轻轻吹过旧窗台",
            "熟悉旋律从巷口传来",
            "月光落在你的衣摆",
            "心事像花一样盛开",
            "不说告别也不必等待",
            "沿着灯火慢慢回来",
            "今夜的温柔一直都在",
        ),
        "song-007" to lyricsOf(
            "夏夜把最后的云点亮",
            "烟火在远处写下愿望",
            "我们抬头看同一片光",
            "短暂也能成为漫长",
            "风把笑声带去远方",
            "故事仍留在这条街上",
            "等下一颗星重新登场",
        ),
        "song-008" to lyricsOf(
            "灯光落在安静舞台",
            "熟悉前奏缓缓醒来",
            "人海之中听见你的期待",
            "至少还有歌声没有离开",
            "每次合唱都像初次相爱",
            "让这一晚留在记忆之外",
            "掌声之后我们仍会回来",
        ),
    )

    private val fallback = lyricsOf(
        "怎么去形容这一刻的脆弱",
        "我们紧紧拥抱着",
        "日落前的天空慢慢变色",
        "映出我们舍不得的轮廓",
        "回忆在风里轻轻诉说",
        "远处的灯火渐渐亮了",
        "下一段旋律还在等候",
    )

    fun forSong(songId: String): FakeLyrics = lyricsBySongId[songId] ?: fallback

    fun hasLyricsFor(songId: String): Boolean = songId in lyricsBySongId

    private fun lyricsOf(
        vararg text: String,
        translationAt: Pair<Int, String>? = null,
    ): FakeLyrics = FakeLyrics(
        lines = text.mapIndexed { index, line ->
            FakeLyricLine(
                text = line,
                startPositionMs = index * 30_000L,
                translation = translationAt
                    ?.takeIf { (translationIndex, _) -> translationIndex == index }
                    ?.second,
            )
        },
    )
}
