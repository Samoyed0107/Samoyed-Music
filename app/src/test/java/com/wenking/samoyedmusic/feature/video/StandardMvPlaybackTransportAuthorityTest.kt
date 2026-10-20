package com.wenking.samoyedmusic.feature.video

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.wenking.samoyedmusic.core.model.*
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StandardMvPlaybackTransportAuthorityTest {
    @Test fun expiredSourceCannotOpenEvenAfterPreparationWhilePaused() {
        val fixture = Fixture()
        val source = fixture.dataSource()
        fixture.current = false
        assertTrue(runCatching { source.open(fixture.spec()) }.exceptionOrNull() is IOException)
        assertEquals(0, fixture.opens)
        source.close()
    }

    @Test fun primaryFailureCannotRotateToBackupAfterSessionReplacement() {
        val fixture = Fixture().apply { revokeDuringOpen = true }
        val source = fixture.dataSource()
        assertTrue(runCatching { source.open(fixture.spec()) }.exceptionOrNull() is IOException)
        assertEquals(1, fixture.opens)
        source.close()
    }

    @Test fun expiredOpenedSourceCannotReadOrRotateToBackup() {
        val fixture = Fixture()
        val source = fixture.dataSource()
        source.open(fixture.spec())
        fixture.current = false
        assertTrue(runCatching { source.read(ByteArray(8), 0, 8) }.exceptionOrNull() is IOException)
        assertEquals(0, fixture.reads)
        assertEquals(1, fixture.opens)
        source.close()
    }

    private class Fixture {
        var current = true
        var revokeDuringOpen = false
        var opens = 0
        var reads = 0
        private val ref = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, "123")
        private val rendition = VideoRendition(ref, RemoteCatalogProvider.Kugou, "AVC_H264", "sd", providerHash = "a".repeat(32))
        fun spec() = DataSpec.Builder().setUri("https://example.invalid/primary.mp4").build()
        fun dataSource(): DataSource = videoFailoverDataSourceFactory(
            ResolvedVideoSource(ref, rendition, "https://example.invalid/primary.mp4",
                listOf("https://example.invalid/backup.mp4"), 8L, "mp4", isCurrentAuthority = { current }),
            DataSource.Factory {
                object : DataSource {
                    override fun addTransferListener(transferListener: TransferListener) = Unit
                    override fun open(dataSpec: DataSpec): Long {
                        opens++
                        if (revokeDuringOpen) { current = false; throw IOException("synthetic primary failure") }
                        return 8L
                    }
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int { reads++; return -1 }
                    override fun getUri(): Uri? = Uri.parse("https://example.invalid/current.mp4")
                    override fun close() = Unit
                }
            },
        ).createDataSource()
    }
}
