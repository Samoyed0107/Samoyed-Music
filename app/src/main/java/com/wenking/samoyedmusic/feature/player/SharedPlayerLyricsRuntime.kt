package com.wenking.samoyedmusic.feature.player

import com.wenking.samoyedmusic.feature.player.remote.defaultPlayerLyricsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

internal object SharedPlayerLyricsRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val playerLyrics: PlayerLyrics by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        PlayerLyrics(
            repository = defaultPlayerLyricsRepository(),
            requestScope = scope,
        )
    }
}
