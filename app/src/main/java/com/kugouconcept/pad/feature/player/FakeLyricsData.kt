package com.kugouconcept.pad.feature.player

import androidx.compose.runtime.Immutable

@Immutable
data class LyricPreview(
    val lines: List<String>,
    val currentLineIndex: Int,
) {
    init {
        require(lines.isNotEmpty()) { "Lyric preview must contain at least one line" }
        require(currentLineIndex in lines.indices) { "Current lyric line must be in range" }
    }
}

object FakeLyricsData {
    private val previews = mapOf(
        "song-001" to LyricPreview(
            lines = listOf(
                "风经过的地方 留下一点微光",
                "我们沿着安静街道慢慢走",
                "把今天收进温柔的晚风",
                "等城市的灯一盏一盏亮起",
                "明天也会有新的方向",
            ),
            currentLineIndex = 2,
        ),
        "song-002" to LyricPreview(
            lines = listOf(
                "夜色沿着海岸慢慢降落",
                "远处的船灯回应着星河",
                "我们在风里听见同一首歌",
                "让未说完的话随浪漂泊",
                "天亮以前都不必告别",
            ),
            currentLineIndex = 2,
        ),
        "song-003" to LyricPreview(
            lines = listOf(
                "云层让出一束清晨的光",
                "白色海岸线延伸到远方",
                "潮汐把旧日的脚印收藏",
                "我们并肩迎着风的方向",
                "听见夏天再次回响",
            ),
            currentLineIndex = 2,
        ),
    )

    private val fallback = LyricPreview(
        lines = listOf(
            "怎么去形容这一刻的脆弱",
            "我们紧紧拥抱着",
            "日落前的天空慢慢变色",
            "映出我们舍不得的轮廓",
            "回忆在风里轻轻诉说",
        ),
        currentLineIndex = 2,
    )

    fun forSong(songId: String): LyricPreview = previews[songId] ?: fallback
}
