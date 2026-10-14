package com.wenking.samoyedmusic.data.remote.kugou

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class KugouLiteAlbumRealResponseTest {
    private val album = LiteAlbumId.of(960399)
    private fun fixture(file: String): String =
        requireNotNull(javaClass.classLoader?.getResource("lite-album-real/$file")).readText()

    @Test fun realDetailFixtureAndCanonicalStringIdentity() {
        val parsed = KugouLiteAlbumRealResponse.detail(album, 200, fixture("detail.json"))
        assertTrue(parsed.toString(), parsed is LiteAlbumParsed.Success)
        val value = (parsed as LiteAlbumParsed.Success).value
        assertEquals(album, value.albumId)
        assertEquals("魔杰座", value.name)
        assertEquals("周杰伦", value.authorName)
        assertEquals("2008-10-15", value.publishDate)
    }

    @Test fun detailFailsClosedOnWrongMalformedMissingAndBadData() {
        val raw = fixture("detail.json")
        assertTrue(KugouLiteAlbumRealResponse.detail(LiteAlbumId.of(9), 200, raw) is LiteAlbumParsed.IdentityMismatch)
        for (bad in listOf("0", "-1", "00960399", "960399x")) {
            val changed = raw.replace("\"album_id\": \"960399\"", "\"album_id\": \"$bad\"")
            assertTrue(bad, KugouLiteAlbumRealResponse.detail(album, 200, changed) is LiteAlbumParsed.MalformedNativeIdentity)
        }
        val missing = raw.replace(Regex("\"album_id\"\\s*:\\s*\"960399\"\\s*,"), "")
        assertTrue(KugouLiteAlbumRealResponse.detail(album, 200, missing) is LiteAlbumParsed.MalformedNativeIdentity)
        assertTrue(KugouLiteAlbumRealResponse.detail(album, 200, raw.replace(Regex("\"data\"\\s*:\\s*\\["), "\"data\": {")) is LiteAlbumParsed.SchemaMismatch)
    }

    @Test fun businessAndHttpFailureAreNotSuccess() {
        val raw = fixture("detail.json")
        assertTrue(KugouLiteAlbumRealResponse.detail(album, 500, raw) is LiteAlbumParsed.HttpError)
        assertTrue(KugouLiteAlbumRealResponse.detail(album, 200, raw.replace("\"status\": 1", "\"status\": 0")) is LiteAlbumParsed.ProviderBusinessError)
        assertTrue(KugouLiteAlbumRealResponse.detail(album, 200, "{}") is LiteAlbumParsed.SchemaMismatch)
    }

    @Test fun realSongListKeepsAllElevenInOriginalArrayOrderAndRoles() {
        val raw = fixture("songlist.json")
        val parsed = KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, raw)
        assertTrue(parsed.toString(), parsed is LiteAlbumParsed.Success)
        val result = (parsed as LiteAlbumParsed.Success).value
        assertEquals(11, result.members.size)
        assertEquals(11L, result.rootTotal)
        assertEquals(11L, result.dataTotal)
        val expected = listOf("龙战骑士", "给我一首歌的时间", "蛇舞", "花海", "魔术先生", "说好的幸福呢", "兰亭序", "流浪诗人", "时光机", "乔克叔叔", "稻香")
        assertEquals(expected, result.members.map { it.title })
        assertEquals(listOf(271151L, 253596L, 174811L, 264646L), result.members.take(4).map { it.durationMs })
        assertTrue(result.members.all { it.nativeAudioId > 0 && it.nativeAlbumAudioId > 0 })
        assertTrue(result.members.all { it.hashes.main.isNotBlank() })
        assertTrue(result.members.any { it.nativeAudioId != it.nativeAlbumAudioId })
    }

    @Test fun durationIsExplicitMillisecondsAndMalformedValuesFailClosed() {
        fun mutated(mutate: (com.google.gson.JsonObject) -> Unit): LiteAlbumParsed<LiteAlbumSongPage> {
            val root = JsonParser.parseString(fixture("songlist.json")).asJsonObject
            val audio = root.getAsJsonObject("data").getAsJsonArray("songs")[0]
                .asJsonObject.getAsJsonObject("audio_info")
            mutate(audio)
            return KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, root.toString())
        }

        listOf(0L, 1L, 59_999L, 60_000L, 86_400_000L, Long.MAX_VALUE).forEach { durationMs ->
            val parsed = mutated { it.addProperty("duration", durationMs) }
            assertTrue("durationMs=$durationMs => $parsed", parsed is LiteAlbumParsed.Success)
            assertEquals(durationMs, (parsed as LiteAlbumParsed.Success).value.members.first().durationMs)
        }

        val missing = mutated { it.remove("duration") }
        assertTrue(missing is LiteAlbumParsed.Success)
        assertNull((missing as LiteAlbumParsed.Success).value.members.first().durationMs)

        assertTrue(mutated { it.addProperty("duration", -1) } is LiteAlbumParsed.SchemaMismatch)
        assertTrue(
            mutated { it.add("duration", JsonParser.parseString("9223372036854775808")) } is LiteAlbumParsed.SchemaMismatch,
        )

        val fields = LiteAlbumSongMember::class.java.declaredFields.map { it.name }
        assertTrue(fields.contains("durationMs"))
        assertFalse(fields.contains("duration"))
    }

    @Test fun mismatchAndMissingSongsFailClosedRatherThanTakingNestedMvdata() {
        val raw = fixture("songlist.json")
        val root = JsonParser.parseString(raw).asJsonObject
        val rows = root.getAsJsonObject("data").getAsJsonArray("songs")
        rows[0].asJsonObject.getAsJsonObject("base").addProperty("album_id", 99)
        assertTrue(KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, root.toString()) is LiteAlbumParsed.IdentityMismatch)
        root.getAsJsonObject("data").remove("songs")
        assertTrue(KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, root.toString()) is LiteAlbumParsed.SchemaMismatch)
        root.getAsJsonObject("data").add("songs", rows[0].asJsonObject.getAsJsonArray("mvdata"))
        assertTrue(KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, root.toString()) is LiteAlbumParsed.SchemaMismatch)
    }

    @Test fun unknownOptionalFieldsAreToleratedAndNativeRolesNeverCrossMapped() {
        val root = JsonParser.parseString(fixture("songlist.json")).asJsonObject
        root.addProperty("future_provider_field", "allowed")
        root.getAsJsonObject("data").getAsJsonArray("songs")[0].asJsonObject.addProperty("future", "ignored")
        val parsed = KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, root.toString())
        assertTrue(parsed is LiteAlbumParsed.Success)
        val properties = LiteAlbumSongMember::class.java.declaredFields.map { it.name.lowercase() }
        assertFalse(properties.any { it == "songid" || it == "mixsongid" || it == "standardfilehash" })
    }

    @Test fun audioIdsMustRemainNumberTypedRatherThanBeingCoercedFromStrings() {
        val root = JsonParser.parseString(fixture("songlist.json")).asJsonObject
        val base = root.getAsJsonObject("data").getAsJsonArray("songs")[0].asJsonObject.getAsJsonObject("base")
        val realAudioId = base.get("audio_id").asLong
        base.addProperty("audio_id", realAudioId.toString())
        assertTrue(KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, root.toString()) is LiteAlbumParsed.MalformedNativeIdentity)
        base.addProperty("audio_id", realAudioId)
        base.addProperty("album_audio_id", base.get("album_audio_id").asLong.toString())
        assertTrue(KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, root.toString()) is LiteAlbumParsed.MalformedNativeIdentity)
    }

    @Test fun everySongMemberRequiresValidMatchingNativeAlbumIdentity() {
        fun mutated(index: Int = 0, mutate: (com.google.gson.JsonObject) -> Unit): LiteAlbumParsed<LiteAlbumSongPage> {
            val root = JsonParser.parseString(fixture("songlist.json")).asJsonObject
            val base = root.getAsJsonObject("data").getAsJsonArray("songs")[index]
                .asJsonObject.getAsJsonObject("base")
            mutate(base)
            return KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, root.toString())
        }

        assertTrue(mutated { it.remove("album_id") } is LiteAlbumParsed.MalformedNativeIdentity)
        assertTrue(mutated { it.add("album_id", com.google.gson.JsonNull.INSTANCE) } is LiteAlbumParsed.MalformedNativeIdentity)
        assertTrue(mutated { it.addProperty("album_id", "960399x") } is LiteAlbumParsed.MalformedNativeIdentity)
        assertTrue(mutated { it.add("album_id", JsonParser.parseString("{}")) } is LiteAlbumParsed.MalformedNativeIdentity)
        assertTrue(mutated { it.addProperty("album_id", 0) } is LiteAlbumParsed.MalformedNativeIdentity)
        assertTrue(mutated { it.addProperty("album_id", -960399) } is LiteAlbumParsed.MalformedNativeIdentity)
        assertTrue(mutated { it.addProperty("album_id", 960398) } is LiteAlbumParsed.IdentityMismatch)

        // A bad member anywhere in the Provider array invalidates the whole page.
        assertTrue(mutated(index = 5) { it.addProperty("album_id", 960398) } is LiteAlbumParsed.IdentityMismatch)
        assertTrue(mutated(index = 10) { it.remove("album_id") } is LiteAlbumParsed.MalformedNativeIdentity)

        val real = KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, fixture("songlist.json"))
        assertTrue(real.toString(), real is LiteAlbumParsed.Success)
        assertEquals(11, (real as LiteAlbumParsed.Success).value.members.size)
    }

    @Test fun songMemberBaseMustExistAndBeObject() {
        val root = JsonParser.parseString(fixture("songlist.json")).asJsonObject
        val rows = root.getAsJsonObject("data").getAsJsonArray("songs")
        rows[0].asJsonObject.remove("base")
        assertTrue(KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, root.toString()) is LiteAlbumParsed.SchemaMismatch)

        val wrongType = JsonParser.parseString(fixture("songlist.json")).asJsonObject
        wrongType.getAsJsonObject("data").getAsJsonArray("songs")[0].asJsonObject
            .addProperty("base", "not-an-object")
        assertTrue(KugouLiteAlbumRealResponse.songs(album, 1, 30, 200, wrongType.toString()) is LiteAlbumParsed.SchemaMismatch)
    }
}
