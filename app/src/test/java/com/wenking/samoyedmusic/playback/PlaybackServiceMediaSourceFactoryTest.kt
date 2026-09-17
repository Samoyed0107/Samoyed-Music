package com.wenking.samoyedmusic.playback

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.Collections

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PlaybackServiceMediaSourceFactoryTest {
    @Test
    fun serviceFactoryKeepsDeferredRemoteWrapperAroundLocalPlaybackRouting() {
        val defaultSource = RecordingDataSourceFactory()
        val registry = DeferredRemoteMediaSourceRegistry()
        val factory = createPlaybackMediaSourceFactory(
            defaultDataSourceFactory = defaultSource,
            registry = registry,
        )
        val local = MediaItem.Builder()
            .setMediaId("local")
            .setUri("content://media/external_primary/audio/media/42")
            .build()
        val remote = MediaItem.Builder()
            .setMediaId("remote-occurrence")
            .markAsDeferredRemote()
            .build()

        assertFalse(factory.createMediaSource(local) is DeferredRemoteMediaSource)
        assertTrue(factory.createMediaSource(remote) is DeferredRemoteMediaSource)

        val player = ExoPlayer.Builder(RuntimeEnvironment.getApplication())
            .setMediaSourceFactory(factory)
            .build()
        try {
            player.setMediaItem(local)
            player.prepare()
            awaitCondition { defaultSource.openedSpecs.size >= 2 }

            assertEquals(0L, defaultSource.openedSpecs[0].position)
            assertEquals(60, defaultSource.instances[0].totalBytesRead)
            assertEquals(local.localConfiguration?.uri, defaultSource.openedSpecs[1].uri)
        } finally {
            registry.release()
            player.release()
        }
    }

    private fun awaitCondition(condition: () -> Boolean) {
        val deadlineNanos = System.nanoTime() + 3_000_000_000L
        while (!condition()) {
            check(System.nanoTime() < deadlineNanos) { "Timed out waiting for Media3 data-source opens" }
            ShadowLooper.getAllLoopers().forEach { looper ->
                runCatching { Shadows.shadowOf(looper).idle() }
            }
            Thread.sleep(5L)
        }
    }

    private class RecordingDataSourceFactory : DataSource.Factory {
        val openedSpecs = Collections.synchronizedList(mutableListOf<DataSpec>())
        val instances = Collections.synchronizedList(mutableListOf<RecordingDataSource>())

        override fun createDataSource(): DataSource = RecordingDataSource(openedSpecs).also(instances::add)
    }

    private class RecordingDataSource(
        private val openedSpecs: MutableList<DataSpec>,
    ) : DataSource {
        private val delegate = ByteArrayDataSource(ByteArray(128) { index -> (index + 1).toByte() })
        var totalBytesRead: Int = 0
            private set

        override fun addTransferListener(transferListener: TransferListener) {
            delegate.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            openedSpecs += dataSpec
            return delegate.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            delegate.read(buffer, offset, length).also { count ->
                if (count > 0) totalBytesRead += count
            }

        override fun getUri(): Uri? = delegate.uri

        override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders

        override fun close() {
            delegate.close()
        }
    }
}
