package com.wenking.samoyedmusic.feature.player

import android.content.Context
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.player.remote.LocalSidecarLyricsReader
import com.wenking.samoyedmusic.feature.player.remote.defaultPlayerLyricsRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext

internal object SharedPlayerLyricsRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var appContext: Context? = null

    fun attachContext(context: Context) {
        appContext = context.applicationContext
    }

    val playerLyrics: PlayerLyrics by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        PlayerLyrics(
            repository = localFirstLyricsRepository(
                remoteRepository = defaultPlayerLyricsRepository(),
                contextProvider = { appContext },
            ),
            requestScope = scope,
        )
    }
}

internal fun localFirstLyricsRepository(
    remoteRepository: PlayerLyricsRepository,
    contextProvider: () -> Context? = { null },
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
): PlayerLyricsRepository = PlayerLyricsRepository { evidence ->
    val localLocation = evidence.localMediaLocation?.trim()?.takeIf(String::isNotEmpty)
    if (localLocation != null) {
        val localLrc = withContext(ioDispatcher) {
            LocalSidecarLyricsReader.load(localLocation, contextProvider())
        }
        if (localLrc != null) {
            return@PlayerLyricsRepository RemoteDataResult.Success(localLrc)
        }
        val hasRemoteLookupIdentity = !evidence.hash.isNullOrBlank() || !evidence.keyword.isNullOrBlank()
        if (!hasRemoteLookupIdentity) {
            return@PlayerLyricsRepository RemoteDataResult.Success(LyricsContent.None)
        }
    }
    remoteRepository.load(evidence)
}
