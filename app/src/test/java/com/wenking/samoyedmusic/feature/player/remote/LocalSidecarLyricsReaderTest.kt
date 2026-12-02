package com.wenking.samoyedmusic.feature.player.remote

import com.wenking.samoyedmusic.core.model.LyricsLookupEvidence
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.feature.player.LyricsContent
import com.wenking.samoyedmusic.feature.player.PlayerLyricsRepository
import com.wenking.samoyedmusic.feature.player.localFirstLyricsRepository
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalSidecarLyricsReaderTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun loadsSiblingUtf8BomLrcFromPlainPathAndFileUri() {
        val dir = tempFolder.newFolder("music folder")
        val audio = File(dir, "晚风.flac").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        File(dir, "晚风.lrc").writeText(
            "\uFEFF[ti:晚风]\n[00:01.50]风经过的地方\n[00:04:25]留下一点微光\n",
            StandardCharsets.UTF_8,
        )

        val fromPath = LocalSidecarLyricsReader.load(audio.absolutePath)
        assertEquals(listOf("风经过的地方", "留下一点微光"), fromPath?.lines?.map { it.text })
        assertEquals(listOf(1_500L, 4_250L), fromPath?.lines?.map { it.startPositionMs })

        val fromUri = LocalSidecarLyricsReader.load(audio.toURI().toString())
        assertEquals(fromPath, fromUri)
    }

    @Test
    fun fallsBackToGb18030OnlyWhenStrictUtf8FailsAndTimedLrcIsValid() {
        val dir = tempFolder.newFolder("gbk")
        val audio = File(dir, "classic.mp3").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val gb18030 = Charset.forName("GB18030")
        File(dir, "classic.lrc").writeBytes(
            "[ar:歌手]\n[00:02.00]夜色沿着海岸慢慢降落\n[00:05.50]微光会带我们回到这里\n".toByteArray(gb18030),
        )

        val loaded = LocalSidecarLyricsReader.load(audio.absolutePath)
        assertEquals(
            listOf("夜色沿着海岸慢慢降落", "微光会带我们回到这里"),
            loaded?.lines?.map { it.text },
        )
        assertEquals(listOf(2_000L, 5_500L), loaded?.lines?.map { it.startPositionMs })
    }

    @Test
    fun rejectsUntimedOversizedBinaryMissingAndRemoteLocationsSafely() {
        val dir = tempFolder.newFolder("reject")
        val untimedAudio = File(dir, "plain.mp3").apply { writeBytes(byteArrayOf(1)) }
        File(dir, "plain.lrc").writeText("Just plain text without timestamps", StandardCharsets.UTF_8)
        assertNull(LocalSidecarLyricsReader.load(untimedAudio.absolutePath))

        val binaryAudio = File(dir, "bin.mp3").apply { writeBytes(byteArrayOf(1)) }
        File(dir, "bin.lrc").writeBytes(byteArrayOf(0xC3.toByte(), 0x28, 0xFF.toByte(), 0x00))
        assertNull(LocalSidecarLyricsReader.load(binaryAudio.absolutePath))

        val missingAudio = File(dir, "missing.mp3").apply { writeBytes(byteArrayOf(1)) }
        assertNull(LocalSidecarLyricsReader.load(missingAudio.absolutePath))

        val oversizedAudio = File(dir, "huge.mp3").apply { writeBytes(byteArrayOf(1)) }
        File(dir, "huge.lrc").writeBytes(ByteArray(2 * 1024 * 1024 + 16) { 'a'.code.toByte() })
        assertNull(LocalSidecarLyricsReader.load(oversizedAudio.absolutePath))

        assertNull(LocalSidecarLyricsReader.load("https://example.com/song.mp3"))
        assertNull(LocalSidecarLyricsReader.load("content://media/external/audio/media/42", context = null))
    }

    @Test
    fun localFirstRepositoryUsesSiblingLrcBeforeRemoteAndFallsBackCleanlyWhenAbsent() = runTest {
        val dir = tempFolder.newFolder("composite")
        val withSidecar = File(dir, "local.flac").apply { writeBytes(byteArrayOf(1)) }
        File(dir, "local.lrc").writeText("[00:01.00]Local sidecar line", StandardCharsets.UTF_8)
        val withoutSidecar = File(dir, "remote_fallback.flac").apply { writeBytes(byteArrayOf(1)) }

        var remoteCalls = 0
        val composite = localFirstLyricsRepository(
            remoteRepository = PlayerLyricsRepository {
                remoteCalls++
                RemoteDataResult.Success(LyricsContent.PlainText(listOf("remote lyric")))
            },
            ioDispatcher = Dispatchers.Unconfined,
        )

        val localHit = composite.load(
            LyricsLookupEvidence(
                canonicalSongRef = null,
                providerAlbumAudioId = null,
                hash = null,
                durationMs = 180_000L,
                keyword = "Artist - Local",
                localMediaLocation = withSidecar.absolutePath,
            ),
        ) as RemoteDataResult.Success
        assertEquals("Local sidecar line", (localHit.value as LyricsContent.Timed).lines.single().text)
        assertEquals(0, remoteCalls)

        val remoteHit = composite.load(
            LyricsLookupEvidence(
                canonicalSongRef = null,
                providerAlbumAudioId = null,
                hash = null,
                durationMs = 180_000L,
                keyword = "Artist - Remote",
                localMediaLocation = withoutSidecar.absolutePath,
            ),
        ) as RemoteDataResult.Success
        assertEquals(LyricsContent.PlainText(listOf("remote lyric")), remoteHit.value)
        assertEquals(1, remoteCalls)

        // Local file without sibling .lrc and without any remote lookup evidence resolves cleanly to None.
        val localOnlyNone = composite.load(
            LyricsLookupEvidence(
                canonicalSongRef = null,
                providerAlbumAudioId = null,
                hash = null,
                durationMs = null,
                keyword = null,
                localMediaLocation = withoutSidecar.absolutePath,
            ),
        ) as RemoteDataResult.Success
        // Canonical ref or providerAlbumAudioId without usable hash/keyword resolves cleanly to None without remote error.
        val canonicalWithoutSearchKeys = composite.load(
            LyricsLookupEvidence(
                canonicalSongRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "123"),
                providerAlbumAudioId = "456",
                hash = null,
                durationMs = null,
                keyword = null,
                localMediaLocation = withoutSidecar.absolutePath,
            ),
        ) as RemoteDataResult.Success
        assertEquals(LyricsContent.None, canonicalWithoutSearchKeys.value)
        assertEquals(1, remoteCalls)
    }
}
