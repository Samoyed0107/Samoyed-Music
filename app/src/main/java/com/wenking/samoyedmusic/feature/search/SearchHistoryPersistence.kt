package com.wenking.samoyedmusic.feature.search

import android.content.Context
import android.util.AtomicFile
import com.google.gson.Gson
import com.google.gson.JsonParser
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.charset.StandardCharsets

private const val SEARCH_HISTORY_SCHEMA_VERSION = 1
private const val STATE_DIRECTORY = "search_history"
private const val STATE_FILE = "search_history_v1.json"

internal data class SearchHistoryPersistentState(
    val schemaVersion: Int = SEARCH_HISTORY_SCHEMA_VERSION,
    val queries: List<String> = emptyList(),
)

class SearchHistoryStorageException(message: String, cause: Throwable? = null) : IOException(message, cause)

interface SearchHistoryRepository {
    fun load(): List<String>
    fun replace(queries: List<String>)
    fun clear()
}

internal fun searchHistoryStorageFile(context: Context): File =
    File(File(context.noBackupFilesDir, STATE_DIRECTORY), STATE_FILE)

internal interface SearchHistoryStateFile {
    fun read(): String?
    fun write(payload: String)
    fun delete()
}

internal class AndroidAtomicSearchHistoryStateFile(
    private val baseFile: File,
) : SearchHistoryStateFile {
    private val atomicFile = AtomicFile(baseFile)

    override fun read(): String? = try {
        atomicFile.openRead().bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
    } catch (_: FileNotFoundException) {
        null
    } catch (error: IOException) {
        throw SearchHistoryStorageException("Unable to read search history", error)
    }

    override fun write(payload: String) {
        baseFile.parentFile?.let { parent ->
            if (!parent.exists() && !parent.mkdirs() && !parent.exists()) {
                throw SearchHistoryStorageException("Unable to create search-history directory")
            }
        }

        val output = try {
            atomicFile.startWrite()
        } catch (error: IOException) {
            throw SearchHistoryStorageException("Unable to start search-history write", error)
        }

        try {
            output.write(payload.toByteArray(StandardCharsets.UTF_8))
            output.flush()
            atomicFile.finishWrite(output)
        } catch (error: Throwable) {
            runCatching { atomicFile.failWrite(output) }
            if (error is Error) throw error
            throw SearchHistoryStorageException("Unable to commit search history", error)
        }
    }

    override fun delete() {
        atomicFile.delete()
    }
}

internal class SearchHistoryDiskCodec(
    private val gson: Gson = Gson(),
) {
    fun encode(queries: List<String>): String {
        requireCanonicalQueries(queries)
        return gson.toJson(SearchHistoryPersistentState(queries = queries))
    }

    fun decode(payload: String): List<String> {
        val root = try {
            JsonParser.parseString(payload).asJsonObject
        } catch (error: RuntimeException) {
            throw SearchHistoryStorageException("Search-history state is malformed", error)
        }

        val schemaVersion = try {
            root.get("schemaVersion")?.asInt
        } catch (error: RuntimeException) {
            throw SearchHistoryStorageException("Search-history schemaVersion is malformed", error)
        } ?: throw SearchHistoryStorageException("Search-history schemaVersion is missing")

        if (schemaVersion != SEARCH_HISTORY_SCHEMA_VERSION) {
            throw SearchHistoryStorageException("Unsupported search-history schema version: $schemaVersion")
        }

        val queries = try {
            val array = root.getAsJsonArray("queries")
                ?: throw SearchHistoryStorageException("Search-history queries are missing")
            array.map { element ->
                if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) {
                    throw SearchHistoryStorageException("Search-history query is malformed")
                }
                element.asString
            }
        } catch (error: SearchHistoryStorageException) {
            throw error
        } catch (error: RuntimeException) {
            throw SearchHistoryStorageException("Search-history queries are malformed", error)
        }

        try {
            requireCanonicalQueries(queries)
        } catch (error: IllegalArgumentException) {
            throw SearchHistoryStorageException("Search-history queries are not canonical", error)
        }
        return queries
    }

    private fun requireCanonicalQueries(queries: List<String>) {
        require(queries.all { query -> query.isNotEmpty() && query == query.trim() })
        require(queries.distinct().size == queries.size)
    }
}

class AtomicFileSearchHistoryRepository private constructor(
    private val stateFile: SearchHistoryStateFile,
    private val codec: SearchHistoryDiskCodec,
) : SearchHistoryRepository {
    constructor(context: Context, gson: Gson = Gson()) : this(
        stateFile = AndroidAtomicSearchHistoryStateFile(searchHistoryStorageFile(context)),
        codec = SearchHistoryDiskCodec(gson),
    )

    internal constructor(stateFile: SearchHistoryStateFile, gson: Gson = Gson()) : this(
        stateFile = stateFile,
        codec = SearchHistoryDiskCodec(gson),
    )

    override fun load(): List<String> = try {
        stateFile.read()?.let(codec::decode).orEmpty()
    } catch (_: Exception) {
        emptyList()
    }

    override fun replace(queries: List<String>) {
        val expectedPayload = codec.encode(queries)
        stateFile.write(expectedPayload)
        val committedPayload = stateFile.read()
        if (committedPayload != expectedPayload) {
            throw SearchHistoryStorageException("Search-history write was not durably committed")
        }
    }

    override fun clear() {
        stateFile.delete()
        if (stateFile.read() != null) {
            throw SearchHistoryStorageException("Search-history delete was not durably committed")
        }
    }
}

internal class InMemorySearchHistoryRepository(
    initial: List<String> = emptyList(),
) : SearchHistoryRepository {
    private var queries: List<String> = initial.toList()

    override fun load(): List<String> = queries

    override fun replace(queries: List<String>) {
        this.queries = queries.toList()
    }

    override fun clear() {
        queries = emptyList()
    }
}
