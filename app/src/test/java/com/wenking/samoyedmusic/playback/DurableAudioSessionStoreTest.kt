package com.wenking.samoyedmusic.playback

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [WindowsAtomicFileShadow::class])
class DurableAudioSessionStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun store() = AtomicAudioSessionStore(temporary.root)
    private fun session(size: Int = 3): DurableAudioSession {
        val entries = (0 until size).map { traversalEntry("occurrence-$it") }
        return DurableAudioSession(entries, entries.reversed().map { it.occurrenceId }, entries[1.coerceAtMost(size - 1)].occurrenceId, 73_000)
    }
    private fun file(name: String) = File(temporary.root, "$name.json")

    @Test fun fullQueueCursorAndExactOccurrenceShuffleSurviveNewStore() {
        val original = session()
        store().save(original)
        assertEquals(original, store().read())
    }

    @Test fun largeQueueCursorDoesNotRewriteQueue() {
        val original = session(3000)
        val first = store()
        first.save(original)
        val bytes = file("queue").readBytes()
        val stamp = file("queue").lastModified()
        repeat(8) { first.save(original.copy(positionMs = 80_000L + it)) }
        assertArrayEquals(bytes, file("queue").readBytes())
        assertEquals(stamp, file("queue").lastModified())
        assertEquals(80_007L, store().read()!!.positionMs)
    }

    @Test fun staleCursorCannotAttachToNewQueue() {
        val original = session()
        val first = store()
        first.save(original)
        val oldCursor = file("cursor").readText()
        val replacement = session(5).copy(currentOccurrenceId = PlaybackQueueEntryId("occurrence-4"), positionMs = 11_000)
        first.save(replacement)
        file("cursor").writeText(oldCursor)
        assertEquals(replacement, store().read())
    }

    @Test fun clearCannotResurrectFromOldCursorOrNewStore() {
        val first = store()
        first.save(session())
        val oldCursor = file("cursor").readText()
        first.clear()
        file("cursor").writeText(oldCursor)
        assertNull(store().read())
    }

    @Test fun corruptCursorFallsBackToQueueCommitCursor() {
        val original = session()
        store().save(original)
        file("cursor").writeText("{broken")
        assertEquals(original, store().read())
    }

    @Test fun corruptOrUnknownSchemaReturnsNoSessionAndAllowsFreshSave() {
        file("queue").writeText("{broken")
        assertNull(store().read())
        file("queue").writeText("{\"schema\":999,\"entries\":[]}")
        assertNull(store().read())
        store().save(session())
        assertEquals(session(), store().read())
    }

    @Test fun invalidSingleEntryAndMissingOptionalArtworkKeepValidQueue() {
        val original = session()
        store().save(original)
        val root = JsonParser.parseString(file("queue").readText()).asJsonObject
        root.getAsJsonArray("entries")[0].asJsonObject.addProperty("source", "future-unknown")
        root.getAsJsonArray("entries")[1].asJsonObject.getAsJsonObject("presentation").remove("artworkUrl")
        file("queue").writeText(root.toString())
        val restored = store().read()!!
        assertEquals(original.entries.drop(1).map { it.occurrenceId }, restored.entries.map { it.occurrenceId })
        assertEquals(original.currentOccurrenceId, restored.currentOccurrenceId)
    }

    @Test fun invalidShuffleIsRebuiltWithoutDroppingQueue() {
        store().save(session())
        val root = JsonParser.parseString(file("queue").readText()).asJsonObject
        root.add("shuffle", JsonParser.parseString("[\"missing\",\"missing\"]"))
        file("queue").writeText(root.toString())
        val restored = store().read()!!
        assertEquals(3, restored.entries.size)
        assertEquals(restored.entries.map { it.occurrenceId }.toSet(), restored.shuffleOrder.toSet())
    }

    @Test fun missingCurrentDoesNotInventSelectionOrReuseItsPosition() {
        store().save(session().copy(currentOccurrenceId = PlaybackQueueEntryId("missing")))
        val restored = store().read()!!
        assertNull(restored.currentOccurrenceId)
        assertEquals(0L, restored.positionMs)
        assertEquals(3, restored.entries.size)
    }

    @Test fun positionClampsToKnownDurationAndNegativeClampsToZero() {
        val original = session()
        store().save(original.copy(positionMs = Long.MAX_VALUE))
        val read = store().read()!!
        assertEquals(read.entries.first { it.occurrenceId == read.currentOccurrenceId }.presentation.durationMs, read.positionMs)
        store().save(original.copy(positionMs = -5))
        assertEquals(0L, store().read()!!.positionMs)
    }

    @Test fun knownBackendAndNativeIdentityRoundTripWithoutRuntimeCredentials() {
        val original = session()
        val remote = original.entries.first().copy(source = PlaybackQueueSource.RemoteCatalog,
            sourceContext = PlaybackSourceContext.RemoteResolution,
            song = original.entries.first().song!!.copy(id = com.wenking.samoyedmusic.core.model.RemoteCatalogRef(
                com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou,
                com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Song, "7").canonicalId()),
            remoteBinding = KugouRemoteBinding(KugouBackendProvenance.Known(KugouBackend.LITE), KugouNativeIdentity(KugouNativeIdentityRole.MIX_SONG_ID, "7")))
        val saved = original.copy(entries = listOf(remote) + original.entries.drop(1))
        store().save(saved)
        assertEquals(saved, store().read())
        val text = file("queue").readText()
        for (forbidden in listOf("Authorization", "cookie", "token", "sourceUrl", "lyricInfo", "playWhenReady")) assertFalse(text.contains(forbidden))
    }

    @Test fun cloudLocalDownloadAndProviderNativeRetainTheirTypedSourceIdentities() {
        val local=traversalEntry("local").copy(source=PlaybackQueueSource.LocalLibrary,sourceContext=PlaybackSourceContext.LocalMediaLocation("content://media/external/audio/media/7"))
        val download=local.copy(occurrenceId=PlaybackQueueEntryId("download"),source=PlaybackQueueSource.ManagedDownload,sourceContext=PlaybackSourceContext.LocalMediaLocation("file:///data/user/0/downloads/7.flac"))
        val cloud=cloudTestEntry().copy(occurrenceId=PlaybackQueueEntryId("cloud"))
        val native=PlaybackQueueEntry(occurrenceId=PlaybackQueueEntryId("native"),song=null,source=PlaybackQueueSource.ProviderNativeRemote,
            sourceContext=PlaybackSourceContext.KugouProviderNativeResolution("601","501","99","AB".repeat(16),"rank:7"),
            presentation=PlaybackPresentation("Native song","Singer"))
        val entries=listOf(local,download,cloud,native)
        val original=DurableAudioSession(entries,entries.reversed().map{it.occurrenceId},cloud.occurrenceId,123)
        store().save(original)
        assertEquals(original,store().read())
    }

    @Test fun temporaryArtworkAndUnexpectedNetworkLocalLocationsAreNotPersisted() {
        val original=session()
        val entry=original.entries.first().let{it.copy(song=it.song!!.copy(artworkUrl="https://image.test/cover?token=secret"),presentation=it.presentation.copy(artworkUrl="https://image.test/cover?token=secret"))}
        store().save(original.copy(entries=listOf(entry)+original.entries.drop(1)))
        assertFalse(file("queue").readText().contains("secret"))
        assertNull(store().read()!!.entries.first().presentation.artworkUrl)
    }

    @Test fun malformedTypedCursorRetainsTheAtomicQueueCommit() {
        val original=session();store().save(original)
        file("cursor").writeText("{\"schema\":{},\"revision\":\"bad\"}")
        assertEquals(original,store().read())
    }
}
