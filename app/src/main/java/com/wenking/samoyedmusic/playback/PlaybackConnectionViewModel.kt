package com.wenking.samoyedmusic.playback

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.feature.player.PlayerLyrics
import com.wenking.samoyedmusic.feature.player.remote.defaultPlayerLyricsRepository

/** Retains the single app-side Media3 connection across Activity configuration recreation. */
internal class PlaybackConnectionViewModel(application: Application) : AndroidViewModel(application) {
    private val connectionHolder = PlaybackConnectionHolder(
        controllerFactory = { Media3PlaybackController(application) },
        releaseController = { controller -> controller.close() },
    )

    val playerController: PlayerController
        get() = connectionHolder.playerController

    val playerLyrics = PlayerLyrics(
        repository = defaultPlayerLyricsRepository(),
        requestScope = viewModelScope,
    )

    override fun onCleared() {
        connectionHolder.close()
        super.onCleared()
    }
}

/** Small testable lifetime primitive used by the retained root owner. */
internal class PlaybackConnectionHolder<T : PlayerController>(
    controllerFactory: () -> T,
    private val releaseController: (T) -> Unit,
) : AutoCloseable {
    val playerController: T = controllerFactory()
    private var released = false

    override fun close() {
        if (released) return
        released = true
        releaseController(playerController)
    }
}
