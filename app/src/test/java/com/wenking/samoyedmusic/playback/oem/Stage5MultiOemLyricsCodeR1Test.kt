package com.wenking.samoyedmusic.playback.oem

import com.wenking.samoyedmusic.feature.player.TimedLyricLine
import com.wenking.samoyedmusic.feature.player.TimedLyricWord
import com.wenking.samoyedmusic.playback.MediaItemDescriptor
import com.wenking.samoyedmusic.playback.MediaItemDescriptorSource
import com.wenking.samoyedmusic.playback.PlaybackQueueEntryId
import com.wenking.samoyedmusic.playback.toMediaItem
import dev.cameleonnbss.originostoolkit.core.OriginIsland
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class Stage5MultiOemLyricsCodeR1Test {
    private val timedLines = listOf(
        TimedLyricLine(
            text = "Hello World",
            startPositionMs = 10_000L,
            translation = "你好世界",
            romanization = "ni hao shi jie",
            lineDurationMs = 2_000L,
            words = listOf(
                TimedLyricWord("Hello ", 0L, 700L),
                TimedLyricWord("World", 700L, 1_300L),
            ),
        ),
        TimedLyricLine(
            text = "Next line",
            startPositionMs = 12_000L,
            translation = "下一行",
            lineDurationMs = 3_000L,
        ),
    )

    @Test
    fun lineFrameFollowsRealPositionsBeforeFirstLineThroughSeek() {
        val before = resolveTimedLyricFrame(timedLines, 9_000L)
        assertEquals(null, before.currentIndex)
        assertEquals("Hello World", before.nextLine)
        assertEquals(10_000L, before.nextBoundaryMs)

        val first = resolveTimedLyricFrame(timedLines, 10_700L)
        assertEquals(0, first.currentIndex)
        assertEquals("Hello World", first.currentLine)
        assertEquals("Next line", first.nextLine)
        assertEquals(12_000L, first.nextBoundaryMs)

        val seek = resolveTimedLyricFrame(timedLines, 13_000L)
        assertEquals(1, seek.currentIndex)
        assertEquals("Next line", seek.currentLine)
        assertEquals(null, seek.nextBoundaryMs)
    }

    @Test
    fun manufacturerRoutingIsNarrowAndNonBlocking() {
        assertTrue(isXiaomiFamily("Xiaomi"))
        assertTrue(isXiaomiFamily("POCO"))
        assertTrue(isVivoFamily("vivo"))
        assertTrue(isVivoFamily("iQOO"))
        assertFalse(isXiaomiFamily("OPPO"))
        assertFalse(isVivoFamily("OPPO"))
    }

    @Test
    fun colorOsPayloadPreservesWordTimingTranslationAndRomanizationBoundary() {
        val jsonOrNull = ColorOsLyricPort.encode(
            songId = "song-42",
            title = "Example",
            artist = "Artist",
            album = "Album",
            durationMs = 180_000L,
            generation = 7L,
            sourceLines = timedLines,
        )
        assertNotNull(jsonOrNull)
        val json = checkNotNull(jsonOrNull)
        assertTrue(json.contains("\"songName\":\"Example\""))
        assertTrue(json.contains("\"lyricType\":0"))
        assertTrue(json.contains("[00:10.000]Hello World"))
        assertTrue(json.contains("<00:10.000>Hello "))
        assertTrue(json.contains("<00:10.700>World"))
        assertTrue(json.contains("translationLyric"))
        assertTrue(json.contains("你好世界"))
        assertFalse(json.contains("ni hao shi jie"))
    }

    @Test
    fun originOsDirectPortUsesMusicSceneAndCreateStopProtocol() {
        val extras = OriginIsland.buildExtras(
            OriginIsland.Request(
                id = 1,
                title = "Song",
                content = "Current lyric",
            ),
        )
        assertEquals("MUSIC_PLAYBACK", OriginIsland.SCENE)
        assertEquals("MUSIC_PLAYBACK", extras.getString("notification.superx.scene"))
        assertEquals(0, extras.getInt("notification.superx.operation"))
        assertEquals(2, OriginIsland.buildEndExtras().getInt("notification.superx.operation"))
    }

    @Test
    fun superLyricV4DocumentPreservesAbsoluteWordsTranslationAndPhonetic() {
        val documentOrNull = buildSuperLyricDocument(
            mediaId = "occurrence-7",
            title = "Example",
            artist = "Artist",
            album = "Album",
            durationMs = 180_000L,
            source = timedLines,
        )
        assertNotNull(documentOrNull)
        val document = checkNotNull(documentOrNull)
        assertEquals("occurrence-7", document.id)
        assertEquals(2, document.lines.size)
        val first = document.lines.first()
        assertEquals(10_000L, first.start)
        assertEquals(12_000L, first.end)
        assertEquals("你好世界", first.translation)
        assertEquals("ni hao shi jie", first.phonetic)
        assertEquals(10_000L, first.words!!.first().start)
        assertEquals(10_700L, first.words!!.last().start)
        assertEquals(12_000L, first.words!!.last().end)
    }

    @Test
    fun media3ArtworkRemainsAfterColorOsMetadataMerge() {
        val item = MediaItemDescriptor(
            occurrenceId = PlaybackQueueEntryId("occurrence-art"),
            source = MediaItemDescriptorSource.Uri("https://example.com/audio.mp3"),
            title = "Title",
            artist = "Artist",
            album = "Album",
            durationMs = 12_345L,
            artworkUrl = "https://example.com/cover.jpg",
        ).toMediaItem()
        assertEquals("https://example.com/cover.jpg", item.mediaMetadata.artworkUri.toString())

        val patchedOrNull = ColorOsMetadataPatch.attachIfCurrent(
            item = item,
            liveMediaId = "occurrence-art",
            capturedMediaId = "occurrence-art",
            lyricInfo = "{\"songName\":\"Title\"}",
        )
        assertNotNull(patchedOrNull)
        val patched = checkNotNull(patchedOrNull)
        assertEquals(item.mediaId, patched.mediaId)
        assertEquals(item.localConfiguration, patched.localConfiguration)
        assertEquals(item.mediaMetadata.artworkUri, patched.mediaMetadata.artworkUri)
        assertEquals("Title", patched.mediaMetadata.title)
        assertEquals(
            "{\"songName\":\"Title\"}",
            patched.mediaMetadata.extras!!.getString("lyricInfo"),
        )
    }

    @Test
    fun hyperOsFocusV3PayloadCarriesLyricBusinessCurrentAndNextLine() {
        val extras = buildHyperOsLyricExtras(
            packageName = "com.wenking.samoyedmusic",
            title = "Song",
            currentLine = "Current lyric",
            nextLine = "Next lyric",
        )
        val json = extras.getString("miui.focus.param").orEmpty()
        assertTrue(json.contains("lyric_display"))
        assertTrue(json.contains("Current lyric"))
        assertTrue(json.contains("Next lyric"))
        assertTrue(json.contains("com.wenking.samoyedmusic"))
    }

    @Test
    fun originOsCreateUpdateAndStopOperationsAreStable() {
        assertEquals(0, originOsSuperXOperation(null, "track-a"))
        assertEquals(0, originOsSuperXOperation("track-a", "track-b"))
        assertEquals(1, originOsSuperXOperation("track-b", "track-b"))
        assertEquals(2, OriginIsland.buildEndExtras().getInt("notification.superx.operation"))
    }

    @Test
    fun rapidABCTransitionRejectsStaleBMetadataAgainstCurrentC() {
        val currentC = MediaItemDescriptor(
            occurrenceId = PlaybackQueueEntryId("occurrence-c"),
            source = MediaItemDescriptorSource.Uri("https://example.com/c.mp3"),
            title = "C",
            artist = "Artist",
            album = null,
            durationMs = 1_000L,
            artworkUrl = "https://example.com/c.jpg",
        ).toMediaItem()
        val stale = ColorOsMetadataPatch.attachIfCurrent(
            item = currentC,
            liveMediaId = "occurrence-c",
            capturedMediaId = "occurrence-b",
            lyricInfo = "{\"songName\":\"B\"}",
        )
        assertEquals(null, stale)
        assertEquals("https://example.com/c.jpg", currentC.mediaMetadata.artworkUri.toString())
    }

    @Test
    fun colorOsLineOnlyPayloadOmitsRawLyric() {
        val lineOnly = listOf(
            TimedLyricLine(
                text = "Line only one",
                startPositionMs = 1_000L,
                translation = "仅逐行一句",
            ),
            TimedLyricLine(
                text = "Line only two",
                startPositionMs = 3_000L,
            ),
        )
        val json = checkNotNull(
            ColorOsLyricPort.encode(
                songId = "song-line-only",
                title = "Line Track",
                artist = "Artist",
                album = null,
                durationMs = 60_000L,
                generation = 2L,
                sourceLines = lineOnly,
            ),
        )
        assertTrue(json.contains("\"lyric\":\""))
        assertTrue(json.contains("[00:01.000]Line only one"))
        assertTrue(json.contains("translationLyric"))
        assertFalse(json.contains("\"rawLyric\""))
    }

    @Test
    fun productionWiringKeepsOneSessionAndOneSharedLyricsAuthority() {
        val service = File("src/main/java/com/wenking/samoyedmusic/playback/PlaybackService.kt").readText()
        val vm = File("src/main/java/com/wenking/samoyedmusic/playback/PlaybackConnectionViewModel.kt").readText()
        val app = File("src/main/java/com/wenking/samoyedmusic/SamoyedMusicApp.kt").readText()
        val manifest = File("src/main/AndroidManifest.xml").readText()

        assertEquals(1, Regex("MediaSession\\.Builder").findAll(service).count())
        assertTrue(service.contains("SharedPlayerLyricsRuntime.playerLyrics"))
        assertTrue(service.contains("MultiOemLyricsPublisher"))
        assertFalse(service.contains("colorOsLineObserver = if"))
        assertFalse(service.contains("equals(\"OPPO\""))
        assertTrue(service.contains("PlatformLyricsMetadataBridge"))
        assertTrue(service.contains("SystemLyricsPreferenceOwner"))
        assertTrue(manifest.contains("io.github.andrealtb.lockscreenlyrics.OPLUS_MEDIA_HISTORY"))
        assertTrue(vm.contains("SharedPlayerLyricsRuntime.playerLyrics"))
        assertFalse(vm.contains("PlayerLyrics("))
        assertFalse(app.contains("playerLyrics.acceptCurrentPlayback"))
    }
}
