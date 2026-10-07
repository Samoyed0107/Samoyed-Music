package com.wenking.samoyedmusic.feature.recent

import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.feature.localmusic.domain.MediaStoreAssetKey
import com.wenking.samoyedmusic.feature.localmusic.domain.canonicalLocalSongId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Every case goes through the real repository read/mutation fence, with untouched UTF-8 bytes. */
@RunWith(Parameterized::class)
class PlaybackHistoryStrictDecodingTest(private val caseName: String, private val payload: String) {
    @Test
    fun malformedDurableShapeBlocksMutationAndPreservesOriginalBytes() {
        val file = StrictHistoryStateFile(payload)
        val repository = AtomicFilePlaybackHistoryRepository(file)
        val condition = repository.snapshot().storageCondition
        val result = repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(strictRemoteSong()))
        // Captures the complete pre-repair acceptance/rewrite chain in the RED JUnit evidence.
        println("$caseName: condition=$condition result=$result writes=${file.writes} changed=${payload != file.payload}")
        assertTrue("$caseName: expected ReadFailure, got $condition; mutation=$result; writes=${file.writes}",
            condition is PlaybackHistoryStorageCondition.ReadFailure)
        assertTrue(result is PlaybackHistoryWriteResult.StorageFailure)
        assertTrue((result as PlaybackHistoryWriteResult.StorageFailure).condition is PlaybackHistoryStorageCondition.ReadFailure)
        assertEquals(0, file.writes)
        assertEquals(payload, file.payload)
        assertArrayEquals(payload.toByteArray(Charsets.UTF_8), file.payload.toByteArray(Charsets.UTF_8))
        assertTrue(repository.snapshot().storageCondition is PlaybackHistoryStorageCondition.ReadFailure)
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun cases(): List<Array<Any>> = buildList {
            fun addCase(name: String, root: JsonObject, change: (JsonObject) -> Unit) {
                val mutated = root.deepCopy().apply(change)
                add(arrayOf(name, mutated.toString()))
            }
            fun set(target: JsonObject, field: String, raw: String) { target.add(field, JsonParser.parseString(raw)) }
            fun song(root: JsonObject) = root.getAsJsonObject("songsByKey").entrySet().first().value.asJsonObject
            fun local(root: JsonObject) = root.getAsJsonObject("songsByKey").entrySet().last().value.asJsonObject
            val v2 = strictFixtureRoot()
            val v1 = strictV1FixtureRoot()
            val empty = JsonParser.parseString(PlaybackHistoryDiskCodec().encode(PlaybackHistoryPersistentState())).asJsonObject

            addCase("R1-01 V2 schema fractional", v2) { set(it, "schemaVersion", "2.5") }
            addCase("R1-02 V2 schema numeric string", v2) { set(it, "schemaVersion", "\"2\"") }
            addCase("R1-03 V1 schema fractional", v1) { set(it, "schemaVersion", "1.5") }
            addCase("R1-04 global sequence missing", empty) { it.remove("lastAssignedSequence") }
            addCase("R1-05 global sequence null", empty) { set(it, "lastAssignedSequence", "null") }
            addCase("R1-06 global sequence fractional", v2) { set(it, "lastAssignedSequence", "1.5") }
            addCase("R1-07 row sequence fractional", v2) { set(song(it), "lastPlayedSequence", "1.5") }
            addCase("R1-08 numeric nativeValue", v2) { set(song(it).getAsJsonObject("remoteAuthority"), "nativeValue", "123") }
            addCase("R1-09 fractional MediaStore ID", v2) { set(local(it), "localMediaStoreId", "77.5") }
            addCase("R1-10 scalar metadata", v2) { set(song(it), "metadataEvidence", "123") }
            addCase("R1-11 metadata revision missing", v2) { song(it).getAsJsonObject("metadataEvidence").remove("revision") }
            addCase("R1-12 metadata revision null", v2) { set(song(it).getAsJsonObject("metadataEvidence"), "revision", "null") }
            addCase("R1-13 metadata revision fractional", v2) { set(song(it).getAsJsonObject("metadataEvidence"), "revision", "1.9") }

            for ((version, root) in listOf(1 to v1, 2 to v2)) {
                for (raw in listOf("true", "null", "[]", "{}", "2147483648", "-2147483649", "99", "\"$version\"")) {
                    addCase("V$version schema $raw", root) { set(it, "schemaVersion", raw) }
                }
                addCase("V$version schema missing", root) { it.remove("schemaVersion") }
                for (field in listOf("songsByKey", "playlistsByKey", "albumsByKey", "videosByKey")) {
                    for (raw in listOf("null", "[]", "true", "123", "\"map\"")) {
                        addCase("V$version $field $raw", root) { set(it, field, raw) }
                    }
                    addCase("V$version $field missing", root) { it.remove(field) }
                    for (raw in listOf("null", "[]", "123")) {
                        addCase("V$version $field row $raw", root) {
                            val map = it.getAsJsonObject(field)
                            set(map, map.keySet().first(), raw)
                        }
                    }
                }
                val rowFields = mapOf(
                    "songsByKey" to listOf("key", "identityKind", "title", "artist", "quality"),
                    "playlistsByKey" to listOf("key", "title"),
                    "albumsByKey" to listOf("key", "routeKind", "title"),
                    "videosByKey" to listOf("key", "relationSongKey", "title", "artistDisplayName"),
                )
                for ((mapName, fields) in rowFields) {
                    for (field in fields) {
                        for (raw in listOf("123", "true", "null", "[]", "{}")) {
                            addCase("V$version $mapName.$field $raw", root) {
                                set(it.getAsJsonObject(mapName).entrySet().first().value.asJsonObject, field, raw)
                            }
                        }
                        addCase("V$version $mapName.$field missing", root) {
                            it.getAsJsonObject(mapName).entrySet().first().value.asJsonObject.remove(field)
                        }
                    }
                }
                val optionalStrings = mapOf(
                    "songsByKey" to listOf("localVolumeName", "hash", "album", "artworkUrl", "artistRefId", "artistRefName"),
                    "playlistsByKey" to listOf("creator", "artworkUrl"),
                    "albumsByKey" to listOf("artist", "artworkUrl"),
                    "videosByKey" to listOf("artworkUrl"),
                )
                for ((mapName, fields) in optionalStrings) {
                    for (field in fields) {
                        // One wrong primitive per field, all structural types on representative hash.
                        addCase("V$version $mapName.$field numeric", root) {
                            set(it.getAsJsonObject(mapName).entrySet().first().value.asJsonObject, field, "123")
                        }
                    }
                }
                for (raw in listOf("true", "[]", "{}")) {
                    addCase("V$version hash $raw", root) { set(song(it), "hash", raw) }
                }
                val longFields = mapOf(
                    "songsByKey" to listOf("lastPlayedSequence", "durationMs", "localMediaStoreId"),
                    "playlistsByKey" to listOf("lastPlayedSequence"),
                    "albumsByKey" to listOf("lastPlayedSequence"),
                    "videosByKey" to listOf("lastPlayedSequence", "durationMs"),
                )
                val invalidLongs = listOf("1.5", "\"4\"", "true", "[]", "{}", "9223372036854775808", "-9223372036854775809")
                for (raw in invalidLongs + listOf("null")) {
                    addCase("V$version global sequence $raw", root) { set(it, "lastAssignedSequence", raw) }
                }
                addCase("V$version global sequence missing", root) { it.remove("lastAssignedSequence") }
                for ((mapName, fields) in longFields) {
                    for (field in fields) {
                        for (raw in invalidLongs + if (field == "lastPlayedSequence") listOf("null") else emptyList()) {
                            addCase("V$version $mapName.$field $raw", root) {
                                val row = if (field == "localMediaStoreId") local(it)
                                    else it.getAsJsonObject(mapName).entrySet().first().value.asJsonObject
                                set(row, field, raw)
                            }
                        }
                        if (field == "lastPlayedSequence") addCase("V$version $mapName.$field missing", root) {
                            it.getAsJsonObject(mapName).entrySet().first().value.asJsonObject.remove(field)
                        }
                    }
                }
                for (mapName in listOf("playlistsByKey", "albumsByKey")) {
                    for (raw in listOf("1.5", "\"12\"", "true", "[]", "{}", "2147483648", "-2147483649")) {
                        addCase("V$version $mapName.songCount $raw", root) {
                            set(it.getAsJsonObject(mapName).entrySet().first().value.asJsonObject, "songCount", raw)
                        }
                    }
                }
            }
            for (field in listOf("canonicalSongId")) {
                for (raw in listOf("123", "true", "[]", "{}")) {
                    addCase("V2 $field $raw", v2) { set(song(it), field, raw) }
                }
            }
            for (raw in listOf("null", "123", "true", "\"alias\"", "{}", "[123]", "[true]", "[null]", "[{}]", "[[]]")) {
                addCase("V2 aliases $raw", v2) { set(song(it), "legacyKeyAliases", raw) }
            }
            addCase("V2 aliases missing", v2) { song(it).remove("legacyKeyAliases") }
            for (raw in listOf("123", "true", "\"authority\"", "[]")) {
                addCase("V2 authority $raw", v2) { set(song(it), "remoteAuthority", raw) }
            }
            for (field in listOf("provenance", "backend", "nativeRole", "nativeValue")) {
                for (raw in listOf("123", "true", "[]", "{}", "\"FUTURE\"")) {
                    addCase("V2 authority.$field $raw", v2) { set(song(it).getAsJsonObject("remoteAuthority"), field, raw) }
                }
            }
            for (raw in listOf("123", "true", "\"evidence\"", "[]")) {
                addCase("V2 metadata $raw", v2) { set(song(it), "metadataEvidence", raw) }
            }
            for (raw in listOf("\"1\"", "true", "[]", "{}", "2147483648", "-2147483649", "99")) {
                addCase("V2 metadata revision $raw", v2) { set(song(it).getAsJsonObject("metadataEvidence"), "revision", raw) }
            }
            for (field in listOf("albumAudioId", "audioId")) {
                for (raw in listOf("123", "true", "[]", "{}", "\"\"")) {
                    addCase("V2 metadata.$field $raw", v2) { set(song(it).getAsJsonObject("metadataEvidence"), field, raw) }
                }
            }
        }
    }
}

class PlaybackHistoryStrictDecodingControlsTest {
    @Test
    fun actualV2WriterRoundTripsAllCategoriesAndProvenances() {
        val expected = strictFixtureState()
        val codec = PlaybackHistoryDiskCodec()
        assertEquals(expected, codec.decode(codec.encode(expected)))
    }

    @Test
    fun optionalMetadataAcceptsAbsentAndNullAndExplicitSupportedEnvelope() {
        val codec = PlaybackHistoryDiskCodec()
        for (mode in listOf("absent", "null", "present")) {
            val root = strictFixtureRoot()
            val row = root.getAsJsonObject("songsByKey").entrySet().first().value.asJsonObject
            if (mode == "absent") row.remove("metadataEvidence")
            if (mode == "null") row.add("metadataEvidence", JsonNull.INSTANCE)
            val decoded = codec.decode(root.toString()).songsByKey.values.first()
            if (mode == "present") assertEquals(1, decoded.metadataEvidence?.revision)
            else assertNull(decoded.metadataEvidence)
        }
        for (field in listOf("albumAudioId", "audioId")) {
            for (mode in listOf("absent", "null")) {
                val root = strictFixtureRoot()
                val row = root.getAsJsonObject("songsByKey").entrySet().first().value.asJsonObject
                val evidence = row.getAsJsonObject("metadataEvidence")
                if (mode == "absent") evidence.remove(field) else evidence.add(field, JsonNull.INSTANCE)
                val decoded = requireNotNull(codec.decode(root.toString()).songsByKey.values.first().metadataEvidence)
                assertEquals(1, decoded.revision)
                if (field == "albumAudioId") {
                    assertNull(decoded.albumAudioId)
                    assertEquals("AUDIO", decoded.audioId)
                } else {
                    assertEquals("AAI", decoded.albumAudioId)
                    assertNull(decoded.audioId)
                }
            }
        }
    }

    @Test
    fun historicalV1RowsMigrateWithoutInventingRemoteAuthorityOrMetadata() {
        val file = StrictHistoryStateFile(strictV1FixtureRoot().toString())
        val original = file.payload
        val repository = AtomicFilePlaybackHistoryRepository(file)
        val snapshot = repository.snapshot()
        assertNull(snapshot.storageCondition)
        val migrated = snapshot.state
        assertEquals(2, migrated.schemaVersion)
        assertEquals(1L, migrated.lastAssignedSequence)
        val remote = migrated.songsByKey.values.first()
        assertEquals(strictCanonical(RemoteCatalogEntityKind.Song, "123"), remote.key)
        assertEquals(remote.key, remote.canonicalSongId)
        assertEquals(setOf(remote.key), remote.legacyKeyAliases)
        assertEquals(KugouBackendProvenance.UnknownLegacy, remote.remoteAuthority?.provenance)
        assertNull(remote.remoteAuthority?.nativeIdentity)
        assertNull(remote.metadataEvidence)
        val local = migrated.songsByKey.values.last()
        assertEquals(77L, local.localMediaStoreId)
        assertNull(local.remoteAuthority)
        assertEquals(1, migrated.playlistsByKey.size)
        assertEquals(1, migrated.albumsByKey.size)
        assertEquals(1, migrated.videosByKey.size)
        assertEquals(original, file.payload)
        assertEquals(0, file.writes)
        assertTrue(repository.recordAudio(PlaybackHistoryAudioCommand.SongOnly(strictRemoteSong())) is PlaybackHistoryWriteResult.Applied)
        assertEquals(1, file.writes)
        assertEquals(2, PlaybackHistoryDiskCodec().decode(file.payload).schemaVersion)
    }

    @Test
    fun exactDecimalAndExponentIntegersAndRangeEndpointsRemainReadable() {
        val root = strictFixtureRoot()
        root.add("schemaVersion", JsonParser.parseString("2.0"))
        root.add("lastAssignedSequence", JsonParser.parseString("9223372036854775807"))
        for (mapName in listOf("songsByKey", "playlistsByKey", "albumsByKey", "videosByKey")) {
            for ((_, element) in root.getAsJsonObject(mapName).entrySet()) {
                element.asJsonObject.add("lastPlayedSequence", JsonParser.parseString("1e0"))
            }
        }
        val playlist = root.getAsJsonObject("playlistsByKey").entrySet().first().value.asJsonObject
        playlist.addProperty("songCount", Int.MAX_VALUE)
        val row = root.getAsJsonObject("songsByKey").entrySet().first().value.asJsonObject
        row.getAsJsonObject("metadataEvidence").add("revision", JsonParser.parseString("1.0"))
        row.addProperty("durationMs", Long.MAX_VALUE)
        val state = PlaybackHistoryDiskCodec().decode(root.toString())
        assertEquals(Long.MAX_VALUE, state.lastAssignedSequence)
        assertEquals(Int.MAX_VALUE, state.playlistsByKey.values.single().songCount)
        assertEquals(Long.MAX_VALUE, state.songsByKey.values.first().durationMs)
    }
}

private class StrictHistoryStateFile(var payload: String) : PlaybackHistoryStateFile {
    var writes: Int = 0
    override fun read(): String = payload
    override fun write(payload: String) { writes++; this.payload = payload }
}

private fun strictCanonical(kind: RemoteCatalogEntityKind, id: String) =
    RemoteCatalogRef(RemoteCatalogProvider.Kugou, kind, id).canonicalId()

private fun strictRemoteSong(backend: KugouBackend = KugouBackend.STANDARD): PlaybackHistorySong {
    val binding = KugouRemoteBinding(KugouBackendProvenance.Known(backend),
        KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "123"))
    return PlaybackHistorySong(
        key = playbackHistoryQualifiedRemoteKey(binding), identityKind = PlaybackHistorySongIdentityKind.REMOTE_CATALOG,
        canonicalSongId = strictCanonical(RemoteCatalogEntityKind.Song, "123"),
        remoteAuthority = PlaybackHistoryRemoteAuthority.from(binding),
        metadataEvidence = PlaybackHistoryMetadataEvidenceEnvelope(albumAudioId = "AAI", audioId = "AUDIO"),
        hash = "HASH", title = "曲目", artist = "Artist", album = "Album", artworkUrl = "https://example.test/art",
        durationMs = 180000, quality = AudioQuality.Standard, artistRefId = "artist", artistRefName = "Artist",
        lastPlayedSequence = 1,
    )
}

private fun strictFixtureState(): PlaybackHistoryPersistentState {
    val standard = strictRemoteSong()
    val lite = strictRemoteSong(KugouBackend.LITE)
    val unknown = strictRemoteSong().copy(
        key = strictCanonical(RemoteCatalogEntityKind.Song, "legacy"),
        canonicalSongId = strictCanonical(RemoteCatalogEntityKind.Song, "legacy"),
        remoteAuthority = PlaybackHistoryRemoteAuthority(KugouBackendProvenance.UnknownLegacy),
        legacyKeyAliases = setOf(strictCanonical(RemoteCatalogEntityKind.Song, "legacy")), metadataEvidence = null,
    )
    val local = PlaybackHistorySong(
        key = canonicalLocalSongId(MediaStoreAssetKey("external_primary", 77)),
        identityKind = PlaybackHistorySongIdentityKind.LOCAL_MEDIASTORE,
        localVolumeName = "external_primary", localMediaStoreId = 77, title = "Local", artist = "Artist",
        quality = AudioQuality.Unknown, lastPlayedSequence = 1,
    )
    val playlist = PlaybackHistoryPlaylist(strictCanonical(RemoteCatalogEntityKind.Playlist, "p"), "Playlist", "Creator", 12, "art", 1)
    val album = PlaybackHistoryAlbum(strictCanonical(RemoteCatalogEntityKind.Album, "a"), PlaybackHistoryAlbumRouteKind.REMOTE_CATALOG,
        "Album", "Artist", 12, "art", 1)
    val video = PlaybackHistoryVideo(strictCanonical(RemoteCatalogEntityKind.Video, "v"), standard.canonicalSongId!!,
        "Video", "Artist", "art", 180000, 1)
    return PlaybackHistoryPersistentState(lastAssignedSequence = 1,
        songsByKey = linkedMapOf(standard.key to standard, lite.key to lite, unknown.key to unknown, local.key to local),
        playlistsByKey = mapOf(playlist.key to playlist), albumsByKey = mapOf(album.key to album), videosByKey = mapOf(video.key to video))
}

private fun strictFixtureRoot(): JsonObject =
    JsonParser.parseString(PlaybackHistoryDiskCodec().encode(strictFixtureState())).asJsonObject

/** V1 fields as emitted by the historical writer; V2-only authority is deliberately absent. */
private fun strictV1FixtureRoot(): JsonObject = strictFixtureRoot().apply {
    addProperty("schemaVersion", 1)
    val songs = getAsJsonObject("songsByKey")
    val remote = songs.entrySet().first().value.asJsonObject.deepCopy()
    val local = songs.entrySet().last().value.asJsonObject.deepCopy()
    songs.entrySet().clear()
    for (row in listOf(remote, local)) {
        if (row.get("identityKind").asString == "REMOTE_CATALOG") row.addProperty("key", row.get("canonicalSongId").asString)
        for (field in listOf("canonicalSongId", "remoteAuthority", "legacyKeyAliases", "metadataEvidence")) row.remove(field)
        songs.add(row.get("key").asString, row)
    }
}
