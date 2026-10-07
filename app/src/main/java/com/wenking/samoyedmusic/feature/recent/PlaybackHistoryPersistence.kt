package com.wenking.samoyedmusic.feature.recent

import android.content.Context
import android.util.AtomicFile
import com.google.gson.Gson
import com.google.gson.JsonDeserializationContext
import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonSerializationContext
import com.google.gson.JsonSerializer
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.lang.reflect.Type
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
    private val codecGson: Gson = gson.newBuilder()
        .registerTypeAdapter(PlaybackHistoryRemoteAuthority::class.java, PlaybackHistoryRemoteAuthorityJsonAdapter)
        .create()

    fun encode(state: PlaybackHistoryPersistentState): String {
        require(state.schemaVersion == PLAYBACK_HISTORY_SCHEMA_VERSION)
        validatePlaybackHistoryPersistentState(state)
        return codecGson.toJson(state)
    }

    fun decode(payload: String): PlaybackHistoryPersistentState {
        val root = try {
            JsonParser.parseString(payload).asJsonObject
        } catch (error: RuntimeException) {
            throw PlaybackHistoryStorageException("Playback-history state is malformed", error)
        }
        val schemaVersion = root.requiredInt("schemaVersion")
        val v2Root = when (schemaVersion) {
            PLAYBACK_HISTORY_SCHEMA_VERSION -> root
            PLAYBACK_HISTORY_LEGACY_SCHEMA_VERSION -> migrateV1ToV2(root)
            else -> throw PlaybackHistoryStorageException(
                "Unsupported playback-history schema version: $schemaVersion",
            )
        }
        validateJsonEnumShape(v2Root)

        return try {
            codecGson.fromJson(v2Root, PlaybackHistoryPersistentState::class.java)
                ?.also(::validatePlaybackHistoryPersistentState)
                ?: throw PlaybackHistoryStorageException("Playback-history state is malformed")
        } catch (error: PlaybackHistoryStorageException) {
            throw error
        } catch (error: Exception) {
            throw PlaybackHistoryStorageException("Playback-history state is malformed", error)
        }
    }

    /**
     * V1 lacked backend/native authority. Migration therefore preserves the old key/canonical alias
     * but marks provenance UnknownLegacy and deliberately leaves native identity absent.
     */
    private fun migrateV1ToV2(root: JsonObject): JsonObject {
        val migrated = root.deepCopy()
        migrated.addProperty("schemaVersion", PLAYBACK_HISTORY_SCHEMA_VERSION)
        val songs = migrated.requiredObject("songsByKey")
        songs.entrySet().forEach { (mapKey, element) ->
            val row = element.asObjectOrStorageFailure("V1 song row '$mapKey' is malformed")
            val key = row.requiredString("key")
            val identityKind = row.requiredString("identityKind")
            if (identityKind == PlaybackHistorySongIdentityKind.REMOTE_CATALOG.name) {
                row.addProperty("canonicalSongId", key)
                row.add(
                    "remoteAuthority",
                    JsonObject().apply { addProperty("provenance", PROVENANCE_UNKNOWN_LEGACY) },
                )
                row.add(
                    "legacyKeyAliases",
                    com.google.gson.JsonArray().apply { add(key) },
                )
            } else {
                row.add("canonicalSongId", JsonNull.INSTANCE)
                row.add("remoteAuthority", JsonNull.INSTANCE)
                row.add("legacyKeyAliases", com.google.gson.JsonArray())
            }
            row.add("metadataEvidence", JsonNull.INSTANCE)
        }
        return migrated
    }

    private fun validateJsonEnumShape(root: JsonObject) {
        root.requiredObject("songsByKey").entrySet().forEach { (mapKey, element) ->
            val row = element.asObjectOrStorageFailure("Song row '$mapKey' is malformed")
            val identityKind = row.requiredString("identityKind")
            runCatching { PlaybackHistorySongIdentityKind.valueOf(identityKind) }
                .getOrElse {
                    throw PlaybackHistoryStorageException(
                        "Unsupported playback-history Song identity kind: $identityKind",
                        it,
                    )
                }
            val quality = row.requiredString("quality")
            runCatching { AudioQuality.valueOf(quality) }
                .getOrElse {
                    throw PlaybackHistoryStorageException(
                        "Unsupported playback-history audio quality: $quality",
                        it,
                    )
                }
        }
        root.requiredObject("albumsByKey").entrySet().forEach { (mapKey, element) ->
            val row = element.asObjectOrStorageFailure("Album row '$mapKey' is malformed")
            val routeKind = row.requiredString("routeKind")
            runCatching { PlaybackHistoryAlbumRouteKind.valueOf(routeKind) }
                .getOrElse {
                    throw PlaybackHistoryStorageException(
                        "Unsupported playback-history Album route kind: $routeKind",
                        it,
                    )
                }
        }
        root.requiredObject("playlistsByKey")
        root.requiredObject("videosByKey")
    }
}

private const val PROVENANCE_KNOWN = "KNOWN"
private const val PROVENANCE_UNKNOWN_LEGACY = "UNKNOWN_LEGACY"

private object PlaybackHistoryRemoteAuthorityJsonAdapter :
    JsonSerializer<PlaybackHistoryRemoteAuthority>,
    JsonDeserializer<PlaybackHistoryRemoteAuthority> {
    override fun serialize(
        src: PlaybackHistoryRemoteAuthority,
        typeOfSrc: Type,
        context: JsonSerializationContext,
    ): JsonElement = JsonObject().apply {
        when (val provenance = src.provenance) {
            is KugouBackendProvenance.Known -> {
                addProperty("provenance", PROVENANCE_KNOWN)
                addProperty("backend", provenance.backend.name)
            }
            KugouBackendProvenance.UnknownLegacy -> addProperty("provenance", PROVENANCE_UNKNOWN_LEGACY)
        }
        src.nativeIdentity?.let { native ->
            addProperty("nativeRole", native.role.name)
            addProperty("nativeValue", native.value)
        }
    }

    override fun deserialize(
        json: JsonElement,
        typeOfT: Type,
        context: JsonDeserializationContext,
    ): PlaybackHistoryRemoteAuthority {
        val root = json.asObjectOrJsonParse("Remote history authority must be an object")
        val provenanceToken = root.requiredJsonString("provenance")
        val provenance = when (provenanceToken) {
            PROVENANCE_KNOWN -> {
                val backendToken = root.requiredJsonString("backend")
                val backend = runCatching { KugouBackend.valueOf(backendToken) }
                    .getOrElse { throw JsonParseException("Unknown Kugou backend '$backendToken'") }
                KugouBackendProvenance.Known(backend)
            }
            PROVENANCE_UNKNOWN_LEGACY -> {
                if (root.hasNonNull("backend")) {
                    throw JsonParseException("UnknownLegacy history authority cannot carry a backend")
                }
                KugouBackendProvenance.UnknownLegacy
            }
            else -> throw JsonParseException("Unknown history provenance '$provenanceToken'")
        }

        val roleToken = root.optionalJsonString("nativeRole")
        val value = root.optionalJsonString("nativeValue")
        if ((roleToken == null) != (value == null)) {
            throw JsonParseException("Native history role/value must be supplied together")
        }
        val nativeIdentity = if (roleToken != null) {
            val role = runCatching { KugouNativeIdentityRole.valueOf(roleToken) }
                .getOrElse { throw JsonParseException("Unknown native identity role '$roleToken'") }
            try {
                KugouNativeIdentity(role, requireNotNull(value))
            } catch (error: IllegalArgumentException) {
                throw JsonParseException("Native history identity is malformed", error)
            }
        } else {
            null
        }
        return PlaybackHistoryRemoteAuthority(provenance, nativeIdentity)
    }
}

private fun JsonObject.requiredInt(name: String): Int = try {
    get(name)?.takeUnless { it.isJsonNull }?.asInt
        ?: throw PlaybackHistoryStorageException("Playback-history $name is missing")
} catch (error: PlaybackHistoryStorageException) {
    throw error
} catch (error: RuntimeException) {
    throw PlaybackHistoryStorageException("Playback-history $name is malformed", error)
}

private fun JsonObject.requiredString(name: String): String = try {
    get(name)?.takeUnless { it.isJsonNull }?.asString
        ?: throw PlaybackHistoryStorageException("Playback-history $name is missing")
} catch (error: PlaybackHistoryStorageException) {
    throw error
} catch (error: RuntimeException) {
    throw PlaybackHistoryStorageException("Playback-history $name is malformed", error)
}

private fun JsonObject.requiredObject(name: String): JsonObject = try {
    get(name)?.takeUnless { it.isJsonNull }?.asJsonObject
        ?: throw PlaybackHistoryStorageException("Playback-history $name is missing")
} catch (error: PlaybackHistoryStorageException) {
    throw error
} catch (error: RuntimeException) {
    throw PlaybackHistoryStorageException("Playback-history $name is malformed", error)
}

private fun JsonElement.asObjectOrStorageFailure(message: String): JsonObject = try {
    asJsonObject
} catch (error: RuntimeException) {
    throw PlaybackHistoryStorageException(message, error)
}

private fun JsonElement.asObjectOrJsonParse(message: String): JsonObject = try {
    asJsonObject
} catch (error: RuntimeException) {
    throw JsonParseException(message, error)
}

private fun JsonObject.requiredJsonString(name: String): String =
    optionalJsonString(name) ?: throw JsonParseException("Missing '$name'")

private fun JsonObject.optionalJsonString(name: String): String? = try {
    get(name)?.takeUnless { it.isJsonNull }?.asString
} catch (error: RuntimeException) {
    throw JsonParseException("'$name' is malformed", error)
}

private fun JsonObject.hasNonNull(name: String): Boolean = get(name)?.isJsonNull == false
