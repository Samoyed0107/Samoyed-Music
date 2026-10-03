package com.wenking.samoyedmusic.playback

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Media3PlaybackAdapterTest {
    private val adapter = Media3PlaybackSourceAdapter()

    @Test
    fun `occurrence ID is retained as engine identity for duplicate songs`() {
        val first = entry("occurrence-1", PlaybackSourceContext.DeterministicDemo("stage2/first.mp3"))
        val second = entry("occurrence-2", PlaybackSourceContext.DeterministicDemo("stage2/first.mp3"))

        val firstItem = adapter.describe(first) as MediaItemAdaptation.Available
        val secondItem = adapter.describe(second) as MediaItemAdaptation.Available

        assertEquals("occurrence-1", firstItem.descriptor.occurrenceId.value)
        assertEquals("occurrence-2", secondItem.descriptor.occurrenceId.value)
        assertNotEquals(firstItem.descriptor.occurrenceId, secondItem.descriptor.occurrenceId)
        assertEquals(first.song!!.id, second.song!!.id)
    }

    @Test
    fun `local and deterministic sources retain their engine URI meaning`() {
        val local = adapter.describe(entry("local", PlaybackSourceContext.LocalMediaLocation("content://media/audio/7")))
            as MediaItemAdaptation.Available
        val demo = adapter.describe(entry("demo", PlaybackSourceContext.DeterministicDemo("stage2/sample.mp3")))
            as MediaItemAdaptation.Available

        assertEquals("content://media/audio/7", local.descriptor.uri)
        assertEquals("asset:///stage2/sample.mp3", demo.descriptor.uri)
    }

    @Test
    fun `supported local forms resolve and relative placeholders are rejected`() {
        val fileUri = adapter.describe(entry("file", PlaybackSourceContext.LocalMediaLocation("file:///data/user/0/music.mp3")))
        val absolutePath = adapter.describe(entry("absolute", PlaybackSourceContext.LocalMediaLocation("/data/user/0/music.mp3")))
        val musicPlaceholder = adapter.describe(entry("music", PlaybackSourceContext.LocalMediaLocation("Music/example.mp3")))
        val downloadPlaceholder = adapter.describe(entry("download", PlaybackSourceContext.LocalMediaLocation("Download/example.mp3")))

        assertTrue(fileUri is MediaItemAdaptation.Available)
        assertTrue(absolutePath is MediaItemAdaptation.Available)
        assertTrue(musicPlaceholder is MediaItemAdaptation.Unavailable)
        assertTrue((musicPlaceholder as MediaItemAdaptation.Unavailable).error is PlaybackError.UnsupportedSource)
        assertTrue(downloadPlaceholder is MediaItemAdaptation.Unavailable)
    }

    @Test
    fun `valid remote occurrence is admitted as an explicit deferred descriptor`() {
        val available = adapter.describe(entry("remote", PlaybackSourceContext.RemoteResolution))

        assertTrue(available is MediaItemAdaptation.Available)
        val descriptor = (available as MediaItemAdaptation.Available).descriptor
        assertEquals("remote", descriptor.occurrenceId.value)
        assertEquals(null, descriptor.uri)
        assertEquals(MediaItemDescriptorSource.DeferredRemote, descriptor.source)
    }

    @Test
    fun `engine states project to domain phases without leaking constants`() {
        assertEquals(PlaybackPhase.Idle, Media3PlaybackStateMapper.phase(Player.STATE_IDLE, null))
        assertEquals(PlaybackPhase.Buffering, Media3PlaybackStateMapper.phase(Player.STATE_BUFFERING, null))
        assertEquals(PlaybackPhase.Ready, Media3PlaybackStateMapper.phase(Player.STATE_READY, null))
        assertEquals(PlaybackPhase.Ended, Media3PlaybackStateMapper.phase(Player.STATE_ENDED, null))
    }

    @Test
    fun `default audio policy preserves mixing preference seam`() {
        assertTrue(PlaybackAudioPolicy.Default.playWithOtherApps)
        assertEquals(false, PlaybackAudioPolicy.Default.handleAudioFocus)
        assertEquals(true, PlaybackAudioPolicy(playWithOtherApps = false).handleAudioFocus)
    }

    @Test
    fun `live playback audio preference reapplies focus on same attributes without player reconstruction`() {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val applications = mutableListOf<Pair<AudioAttributes, Boolean>>()
        val applier = PlaybackAudioPolicyApplier(audioAttributes) { attributes, handleAudioFocus ->
            applications += attributes to handleAudioFocus
        }

        applier.apply(PlaybackAudioPreference(playWithOtherApps = true))
        applier.apply(PlaybackAudioPreference(playWithOtherApps = true))
        applier.apply(PlaybackAudioPreference(playWithOtherApps = false))
        applier.apply(PlaybackAudioPreference(playWithOtherApps = true))

        assertEquals(listOf(false, true, false), applications.map { it.second })
        assertTrue(applications.all { it.first === audioAttributes })
    }

    @Test
    fun `playback service sources durable audio owner and observes live changes`() {
        val source = java.io.File("src/main/java/com/wenking/samoyedmusic/playback/PlaybackService.kt").readText()
        val ownerIndex = source.indexOf("PlaybackAudioPreferenceOwner.production(this)")
        val initialAudioApplyIndex = source.indexOf("audioPolicyApplier.apply(playbackAudioPreferenceOwner.currentPreference)")

        assertTrue(ownerIndex >= 0)
        assertTrue(initialAudioApplyIndex > ownerIndex)
        assertTrue(source.contains("playbackAudioPreferenceOwner.preference.collect"))
        assertTrue(source.contains("serviceScope.launch"))
        assertFalse(source.contains("val audioPolicy = PlaybackAudioPolicy.Default"))
        assertEquals(1, Regex("ExoPlayer\\.Builder").findAll(source).count())
    }

    @Test
    fun `timeline policy preserves physical queue and applies stable occurrence shuffle`() {
        val entries = listOf(
            entry("first", PlaybackSourceContext.DeterministicDemo("first.mp3")),
            entry("duplicate", PlaybackSourceContext.DeterministicDemo("first.mp3")),
            entry("third", PlaybackSourceContext.DeterministicDemo("third.mp3")),
        )
        val traversal = PlaybackTraversalSession(
            listOf(entries[1].occurrenceId, entries[2].occurrenceId, entries[0].occurrenceId),
        )

        val policy = media3TimelinePolicy(PlaybackMode.Shuffle, entries, traversal)

        assertTrue(policy.shuffleEnabled)
        assertEquals(Player.REPEAT_MODE_OFF, policy.repeatMode)
        assertEquals(listOf(1, 2, 0), policy.shuffleIndices)
        assertEquals(listOf("first", "duplicate", "third"), entries.map { it.occurrenceId.value })
    }

    @Test
    fun `single repeat maps automatic completion to native repeat while manual traversal remains sequential`() {
        val entries = listOf(
            entry("first", PlaybackSourceContext.DeterministicDemo("first.mp3")),
            entry("second", PlaybackSourceContext.DeterministicDemo("second.mp3")),
        )
        val traversal = PlaybackTraversalSession(entries.map { it.occurrenceId })

        val policy = media3TimelinePolicy(PlaybackMode.SingleRepeat, entries, traversal)
        val manualNext = traversal.decide(
            PlaybackTraversalCommand.ExplicitNext,
            PlaybackMode.SingleRepeat,
            entries,
            entries.first().occurrenceId,
        )

        assertEquals(Player.REPEAT_MODE_ONE, policy.repeatMode)
        assertEquals(PlaybackTraversalDecision.Play(entries[1].occurrenceId), manualNext)
    }

    private fun entry(id: String, context: PlaybackSourceContext): PlaybackQueueEntry = PlaybackQueueEntry(
        occurrenceId = PlaybackQueueEntryId(id),
        song = Song(
            id = "same-song",
            hash = "hash",
            title = "Stage 2",
            artist = "Samoyed",
            album = "Foundation",
            artworkUrl = null,
            durationMs = 12_000L,
            quality = AudioQuality.HighQuality,
            playbackAccess = PlaybackAccess.Free,
        ),
        source = if (context is PlaybackSourceContext.LocalMediaLocation) {
            PlaybackQueueSource.LocalLibrary
        } else {
            PlaybackQueueSource.RemoteCatalog
        },
        sourceContext = context,
    )
}
