package com.wenking.samoyedmusic.feature.recent

import android.content.Context
import android.util.AtomicFile
import com.google.gson.Gson
import com.google.gson.JsonParser
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.charset.StandardCharsets

private const val STATE_DIRECTORY = "recent_playback"
private const val STATE_FILE = "playback_history_v1.json"

class PlaybackHistoryStorageException(message: String, cause: Throwable? = null) : IOException(message, cause)

internal fun playbackHistoryStorageFile(context: Context): File =
    File(File(context.noBackupFilesDir, STATE_DIRECTORY), STATE_FILE)

internal interface PlaybackHistoryStateFile {
    fun read(): String?
    fun write(payload: String)
}

internal class AndroidAtomicPlaybackHistoryStateFile(
    private val baseFile: File,
) : PlaybackHistoryStateFile {
    private val atomicFile = AtomicFile(baseFile)

    override fun read(): String? = try {
        atomicFile.openRead().bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
    } catch (_: FileNotFoundException) {
        null
    } catch (error: IOException) {
        throw PlaybackHistoryStorageException("Unable to read playback history", error)
    }

    override fun write(payload: String) {
        baseFile.parentFile?.let { parent ->
            if (!parent.exists() && !parent.mkdirs() && !parent.exists()) {
                throw PlaybackHistoryStorageException("Unable to create playback-history directory")
            }
        }
        val stream = try {
            atomicFile.startWrite()
        } catch (error: IOException) {
            throw PlaybackHistoryStorageException("Unable to start playback-history write", error)
        }
        try {
            stream.write(payload.toByteArray(StandardCharsets.UTF_8))
            stream.flush()
            atomicFile.finishWrite(stream)
        } catch (error: Throwable) {
            runCatching { atomicFile.failWrite(stream) }
            if (error is Error) throw error
            throw PlaybackHistoryStorageException("Unable to commit playback history", error)
        }
    }
}

internal class PlaybackHistoryDiskCodec(
    private val gson: Gson = Gson(),
) {
    fun encode(state: PlaybackHistoryPersistentState): String {
        require(state.schemaVersion == PLAYBACK_HISTORY_SCHEMA_VERSION)
        return gson.toJson(state)
    }

    fun decode(payload: String): PlaybackHistoryPersistentState {
        val root = try {
            JsonParser.parseString(payload).asJsonObject
        } catch (error: RuntimeException) {
            throw PlaybackHistoryStorageException("Playback-history state is malformed", error)
        }
        val schemaVersion = try {
            root.get("schemaVersion")?.asInt
        } catch (error: RuntimeException) {
            throw PlaybackHistoryStorageException("Playback-history schemaVersion is malformed", error)
        } ?: throw PlaybackHistoryStorageException("Playback-history schemaVersion is missing")
        if (schemaVersion != PLAYBACK_HISTORY_SCHEMA_VERSION) {
            throw PlaybackHistoryStorageException("Unsupported playback-history schema version: $schemaVersion")
        }
        return try {
            gson.fromJson(root, PlaybackHistoryPersistentState::class.java)
                ?: throw PlaybackHistoryStorageException("Playback-history state is malformed")
        } catch (error: PlaybackHistoryStorageException) {
            throw error
        } catch (error: RuntimeException) {
            throw PlaybackHistoryStorageException("Playback-history state is malformed", error)
        }
    }
}
