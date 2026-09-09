package com.wenking.samoyedmusic.playback

import android.app.Application
import androidx.lifecycle.AndroidViewModel

/** Retains the single app-side Media3 connection across Activity configuration recreation. */
internal class PlaybackConnectionViewModel(application: Application) : AndroidViewModel(application) {
    private val connectionHolder = PlaybackConnectionHolder(
        controllerFactory = { Media3PlaybackController(application) },
        releaseController = { controller -> controller.close() },
    )

    val playerController: PlayerController
        get() = connectionHolder.playerController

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
