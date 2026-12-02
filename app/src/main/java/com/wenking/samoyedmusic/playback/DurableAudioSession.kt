package com.wenking.samoyedmusic.playback

import android.content.Context
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

internal data class DurableAudioSession(
    val entries: List<PlaybackQueueEntry>,
    val shuffleOrder: List<PlaybackQueueEntryId>,
    val currentOccurrenceId: PlaybackQueueEntryId?,
    val positionMs: Long,
)

internal interface AudioSessionStore {
    fun read(): DurableAudioSession?
    fun save(session: DurableAudioSession)
    fun clear()
}

internal class AtomicAudioSessionStore(private val directory: File) : AudioSessionStore {
    private val queueFile = AtomicFile(File(directory, "queue.json"))
    private val cursorFile = AtomicFile(File(directory, "cursor.json"))
    private val codec = DurableAudioSessionCodec()
    private var savedEntries: List<PlaybackQueueEntry>? = null
    private var savedShuffle: List<PlaybackQueueEntryId>? = null
    private var revision: String? = null

    override fun read(): DurableAudioSession? = runCatching {
        val root = readJson(queueFile) ?: return null
        if (root.get("schema")?.asInt != 1) return null
        val entries = root.getAsJsonArray("entries").mapNotNull { codec.decodeEntry(it) }
        // Duplicate occurrence identities are corruption, not duplicate songs. Keep each valid occurrence once.
            .distinctBy { it.occurrenceId }
        if (entries.isEmpty()) return null
        val ids = entries.map { it.occurrenceId }
        val shuffle = runCatching {
            root.getAsJsonArray("shuffle").map { PlaybackQueueEntryId(it.asString) }
        }.getOrDefault(emptyList()).filter { it in ids }
        val validShuffle = if (shuffle.size == ids.size && shuffle.toSet().size == ids.size) shuffle else RandomShuffleOrderGenerator.generate(ids)
        val queueRevision = root.get("revision").asString
        val cursor = runCatching { readJson(cursorFile)
            ?.takeIf { it.get("schema")?.asInt == 1 && it.get("revision")?.asString == queueRevision } }.getOrNull()
            ?: root.getAsJsonObject("cursor")
        val current = runCatching { PlaybackQueueEntryId(cursor.get("current").asString) }.getOrNull()?.takeIf { it in ids }
        val duration = entries.firstOrNull { it.occurrenceId == current }?.presentation?.durationMs?.takeIf { it > 0L }
        val position = if (current == null) 0L else runCatching { cursor.get("positionMs").asLong }.getOrDefault(0L)
            .coerceAtLeast(0L).let { if (duration != null) it.coerceAtMost(duration) else it }
        savedEntries = entries
        savedShuffle = validShuffle
        revision = queueRevision
        DurableAudioSession(entries, validShuffle, current, position)
    }.getOrNull()

    override fun save(session: DurableAudioSession) {
        if (session.entries.isEmpty()) return clear()
        if (savedEntries != session.entries || savedShuffle != session.shuffleOrder || revision == null) {
            val nextRevision = UUID.randomUUID().toString()
            val root = JsonObject().apply {
                addProperty("schema", 1)
                addProperty("revision", nextRevision)
                add("entries", JsonArray().apply { session.entries.forEach { add(codec.encodeEntry(it)) } })
                add("shuffle", JsonArray().apply { session.shuffleOrder.forEach { add(it.value) } })
                // A torn queue/cursor pair still has a matching cursor from this atomic queue commit.
                add("cursor", encodeCursor(session, nextRevision))
            }
            writeJson(queueFile, root)
            revision = nextRevision
            savedEntries = session.entries
            savedShuffle = session.shuffleOrder
        }
        writeJson(cursorFile, encodeCursor(session, requireNotNull(revision)))
    }

    override fun clear() {
        // Commit the empty tombstone first: a crash or stale cursor cannot resurrect the old queue.
        writeJson(queueFile, JsonObject().apply {
            addProperty("schema", 1)
            addProperty("revision", UUID.randomUUID().toString())
            add("entries", JsonArray())
        })
        cursorFile.delete()
        savedEntries = null
        savedShuffle = null
        revision = null
    }

    private fun encodeCursor(session: DurableAudioSession, revision: String) = JsonObject().apply {
        addProperty("schema", 1)
        addProperty("revision", revision)
        addProperty("current", session.currentOccurrenceId?.value)
        addProperty("positionMs", session.positionMs.coerceAtLeast(0L))
    }

    private fun readJson(file: AtomicFile): JsonObject? = try {
        file.openRead().bufferedReader(Charsets.UTF_8).use { JsonParser.parseReader(it).asJsonObject }
    } catch (_: FileNotFoundException) { null }

    private fun writeJson(file: AtomicFile, value: JsonObject) {
        check(directory.exists() || directory.mkdirs()) { "Cannot create audio-session directory" }
        val stream = file.startWrite()
        try {
            stream.write(value.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (failure: Throwable) {
            file.failWrite(stream)
            throw failure
        }
    }
}

/** One process-wide IO lane survives service recreation and orders reads, writes and clear. */
internal class AudioSessionPersistence(
    private val store: AudioSessionStore,
    scope: CoroutineScope,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private val operations = Channel<() -> Unit>(Channel.UNLIMITED)
    private var previous: DurableAudioSession? = null
    private var previouslyPlaying = false
    private var lastSaveMs = Long.MIN_VALUE

    init {
        scope.launch {
            for (operation in operations) try { operation() } catch (_: Exception) {
                // Do not persist exception messages: they can contain provider/URI details.
                Log.w("AudioSession", "Unable to persist audio session")
            }
        }
    }

    suspend fun read(): DurableAudioSession? {
        val result = CompletableDeferred<DurableAudioSession?>()
        operations.send { result.complete(runCatching { store.read() }.getOrNull()) }
        return result.await()
    }

    fun record(session: DurableAudioSession, isPlaying: Boolean, force: Boolean = false) {
        val previous = previous
        val now = nowMs()
        val changed = previous == null || previous.entries !== session.entries || previous.shuffleOrder !== session.shuffleOrder ||
            previous.currentOccurrenceId != session.currentOccurrenceId || previouslyPlaying != isPlaying
        if (!force && !changed && (lastSaveMs != Long.MIN_VALUE && now - lastSaveMs < 5_000L)) return
        if (!force && !changed && previous.positionMs == session.positionMs) return
        this.previous = session
        previouslyPlaying = isPlaying
        lastSaveMs = now
        operations.trySend { if (session.entries.isEmpty()) store.clear() else store.save(session) }
    }

    suspend fun flush() {
        val result = CompletableDeferred<Unit>()
        operations.send { result.complete(Unit) }
        result.await()
    }

    companion object {
        @Volatile private var instance: AudioSessionPersistence? = null
        fun production(context: Context): AudioSessionPersistence = instance ?: synchronized(this) {
            instance ?: AudioSessionPersistence(
                AtomicAudioSessionStore(File(context.applicationContext.noBackupFilesDir, "audio_session_v1")),
                CoroutineScope(SupervisorJob() + Dispatchers.IO),
            ).also { instance = it }
        }
    }
}
