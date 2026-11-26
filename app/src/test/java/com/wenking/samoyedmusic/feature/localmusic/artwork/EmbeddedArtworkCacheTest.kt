package com.wenking.samoyedmusic.feature.localmusic.artwork

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EmbeddedArtworkCacheTest {
    @get:Rule val temporary = TemporaryFolder()
    private val jpeg = byteArrayOf(-1, -40, 1, 2, -1, -39)

    @Test fun readerRemainsReadableAndAbandonedTempIsRemoved() {
        val directory = temporary.newFolder()
        val abandoned = File(directory, "thumbnail-old.tmp").apply { writeBytes(jpeg) }
        val cache = EmbeddedArtworkCache(directory, maxEntries = 1)
        assertFalse(abandoned.exists())
        cache.open("volume:1", "v") { jpeg }!!.use { reader ->
            cache.load("volume:2", "v") { jpeg + 1 }
            assertArrayEquals(jpeg, reader.readBytes())
        }
    }

    @Test fun versionChangeDuringAbsentAndSuccessfulReadsNeverCachesOldVersion() {
        val directory = temporary.newFolder()
        val cache = EmbeddedArtworkCache(directory)
        for (picture in listOf(null, jpeg)) {
            var version = "v1"
            assertTrue(runCatching {
                cache.load("volume:1", version) {
                    stableArtworkExtraction(version, { version }) {
                        version = "v2"
                        picture
                    }
                }
            }.isFailure)
            assertTrue(directory.listFiles()!!.isEmpty())
        }
        assertNotNull(cache.load("volume:1", "v2") { jpeg })
    }

    @Test fun oversizedEncodingIsNotPersistedAsAbsentPicture() {
        val directory = temporary.newFolder()
        val cache = EmbeddedArtworkCache(directory)
        assertNull(cache.load("volume:1", "v") { ByteArray(2 * 1024 * 1024 + 1) })
        assertTrue(directory.listFiles()!!.isEmpty())
        assertNotNull(cache.load("volume:1", "v") { jpeg })
    }

    @Test fun transientReaderFailureDoesNotPersistAnAbsentPictureMarker() {
        val directory = temporary.newFolder()
        val cache = EmbeddedArtworkCache(directory)
        assertTrue(runCatching { cache.load("volume:1", "v") { throw java.io.IOException("temporary read failure") } }.isFailure)
        assertTrue(directory.listFiles()!!.isEmpty())
        assertNotNull(cache.load("volume:1", "v") { jpeg })
    }

    @Test fun cachedMissingAndSuccessfulPicturesDoNotReextractOnScroll() {
        val directory = temporary.newFolder()
        val cache = EmbeddedArtworkCache(directory)
        var calls = 0
        repeat(3) { assertNull(cache.load("volume:1", "v1") { calls++; null }) }
        repeat(3) { assertArrayEquals(jpeg, cache.load("volume:2", "v1") { calls++; jpeg }!!.readBytes()) }
        assertEquals(2, calls)
        assertEquals(2, directory.listFiles()!!.size)
    }

    @Test fun exactFileVersionChangeAndCacheEvictionReextractWithoutAudioMutation() {
        val directory = temporary.newFolder()
        val cache = EmbeddedArtworkCache(directory)
        var calls = 0
        val first = cache.load("volume:1", "size:date:generation1") { calls++; jpeg }!!
        val changed = cache.load("volume:1", "size:date:generation2") { calls++; jpeg + 3 }!!
        assertNotEquals(first.name, changed.name)
        assertFalse(first.exists())
        assertEquals(1, directory.listFiles()!!.size)
        changed.delete()
        assertNotNull(cache.load("volume:1", "size:date:generation2") { calls++; jpeg })
        assertEquals(3, calls)
    }

    @Test fun bothPositiveAndNegativeEntriesHaveHardStorageBounds() {
        val directory = temporary.newFolder()
        val cache = EmbeddedArtworkCache(directory, maxBytes = 24, maxEntries = 4)
        repeat(420) { index -> cache.load("volume:$index", "v") { if (index % 2 == 0) jpeg else null } }
        val files = directory.listFiles()!!
        assertTrue(files.size <= 4)
        assertTrue(files.sumOf(File::length) <= 24)
        assertTrue(files.all { it.canonicalFile.parentFile == directory.canonicalFile })
    }

    @Test fun simultaneousRequestsForSameExactFileExtractOnlyOnce() {
        val cache = EmbeddedArtworkCache(temporary.newFolder())
        val calls = AtomicInteger()
        val executor = Executors.newFixedThreadPool(4)
        try {
            val requests = (1..12).map { executor.submit<File?> { cache.load("volume:1", "v") { calls.incrementAndGet(); jpeg } } }
            requests.forEach { assertNotNull(it.get()) }
            assertEquals(1, calls.get())
        } finally { executor.shutdownNow() }
    }
}
