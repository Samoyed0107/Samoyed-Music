package com.wenking.samoyedmusic.playback

import android.content.Context
import android.content.SharedPreferences
import androidx.media3.common.Player
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PlaybackModePersistenceTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = context.getSharedPreferences("playback_mode_preference", Context.MODE_PRIVATE)
    @After fun clear() { preferences.edit().clear().commit() }

    @Test fun savedModeIsRestoredBeforeFirstSnapshotWithoutRestoringQueue() {
        preferences.edit().putString("mode", "shuffle").commit()
        val coordinator = coordinator()
        assertEquals(PlaybackMode.Shuffle, coordinator.snapshot.playbackMode)
        assertTrue(coordinator.snapshot.queueEntries.isEmpty())
        assertFalse(coordinator.snapshot.isPlaying)
    }

    @Test fun successfulChangeIsDurableAcrossCoordinatorRecreation() {
        val first = coordinator()
        assertTrue(first.setPlaybackMode(PlaybackMode.SingleRepeat))
        assertEquals("single_repeat", preferences.getString("mode", null))
        assertEquals(PlaybackMode.SingleRepeat, coordinator().snapshot.playbackMode)
    }

    @Test fun clearAndNewQueueDoNotResetSavedMode() {
        val first = coordinator()
        assertTrue(first.setPlaybackMode(PlaybackMode.Shuffle))
        assertTrue(first.replaceQueue(listOf(traversalEntry("one")), 0, false))
        assertTrue(first.clearQueue())
        assertEquals(PlaybackMode.Shuffle, first.snapshot.playbackMode)
        assertEquals(PlaybackMode.Shuffle, coordinator().snapshot.playbackMode)
    }

    @Test fun defaultsAndCorruptValuesSafelyFallBack() {
        val store = SharedPreferencesPlaybackModePreferenceStore(context)
        assertEquals(PlaybackMode.Sequential, store.read())
        preferences.edit().putString("mode", "future-invalid").commit()
        assertEquals(PlaybackMode.Sequential, store.read())
        preferences.edit().putInt("mode", 1).commit()
        assertEquals(PlaybackMode.Sequential, store.read())
    }

    @Test fun eachModeUsesStableStringAndNewStoreReadsIt() {
        for ((mode, value) in listOf(PlaybackMode.Shuffle to "shuffle",
            PlaybackMode.SingleRepeat to "single_repeat", PlaybackMode.Sequential to "sequential")) {
            assertTrue(SharedPreferencesPlaybackModePreferenceStore(context).write(mode))
            assertEquals(value, preferences.all["mode"])
            assertEquals(mode, SharedPreferencesPlaybackModePreferenceStore(context).read())
        }
    }

    @Test fun nativePolicyFailureDoesNotWritePreferenceAndRollsBackWithoutQueueReset() {
        val store = SharedPreferencesPlaybackModePreferenceStore(context)
        assertTrue(store.write(PlaybackMode.Shuffle))
        val base = TestPlaybackEngine()
        var failNextPolicy = false
        var lastPolicy: Media3TimelinePolicy? = null
        val engine = object : PlaybackEngine by base {
            override fun applyTimelinePolicy(policy: Media3TimelinePolicy) {
                lastPolicy = policy
                if (failNextPolicy) { failNextPolicy = false; error("synthetic native policy failure") }
            }
        }
        val coordinator = ServicePlaybackCoordinator(engine, modePreferenceStore = store)
        assertTrue(coordinator.replaceQueue(listOf(traversalEntry("first"), traversalEntry("last")), 0, false))
        val oldEntries = coordinator.snapshot.queueEntries
        val mutations = base.playlistMutationCount
        failNextPolicy = true
        assertFalse(coordinator.setPlaybackMode(PlaybackMode.SingleRepeat))
        assertEquals(PlaybackMode.Shuffle, store.read())
        assertEquals(PlaybackMode.Shuffle, coordinator.snapshot.playbackMode)
        assertEquals(true, lastPolicy?.shuffleEnabled)
        assertEquals(Player.REPEAT_MODE_OFF, lastPolicy?.repeatMode)
        assertEquals(oldEntries, coordinator.snapshot.queueEntries)
        assertEquals(mutations, base.playlistMutationCount)
        assertTrue(coordinator.snapshot.error is PlaybackError.EngineFailure)
    }

    @Test fun failedCommitRestoresSharedPreferencesMemoryAndCoordinatorPolicy() = failedWrite(throws = false)
    @Test fun throwingCommitRestoresSharedPreferencesMemoryAndCoordinatorPolicy() = failedWrite(throws = true)

    private fun failedWrite(throws: Boolean) {
        assertTrue(SharedPreferencesPlaybackModePreferenceStore(context).write(PlaybackMode.Shuffle))
        var failWrite = true
        val faultyPreferences = object : SharedPreferences by preferences {
            override fun edit(): SharedPreferences.Editor {
                val editor = preferences.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                        editor.putString(key, value)
                        return this
                    }
                    override fun commit(): Boolean {
                        val success = editor.commit()
                        if (failWrite) {
                            failWrite = false
                            if (throws) error("synthetic commit exception after memory update")
                            return false
                        }
                        return success
                    }
                }
            }
        }
        val store = SharedPreferencesPlaybackModePreferenceStore(faultyPreferences)
        val base = TestPlaybackEngine()
        var lastPolicy: Media3TimelinePolicy? = null
        val engine = object : PlaybackEngine by base {
            override fun applyTimelinePolicy(policy: Media3TimelinePolicy) { lastPolicy = policy }
        }
        val coordinator = ServicePlaybackCoordinator(engine, modePreferenceStore = store)
        assertFalse(coordinator.setPlaybackMode(PlaybackMode.SingleRepeat))
        assertEquals(PlaybackMode.Shuffle, coordinator.snapshot.playbackMode)
        assertEquals(PlaybackMode.Shuffle, SharedPreferencesPlaybackModePreferenceStore(context).read())
        assertEquals(Player.REPEAT_MODE_OFF, lastPolicy?.repeatMode)
        assertEquals(true, lastPolicy?.shuffleEnabled)
        assertEquals(PlaybackMode.Shuffle, coordinator().snapshot.playbackMode)
        assertTrue(coordinator.snapshot.error is PlaybackError.EngineFailure)
        assertTrue(coordinator.setPlaybackMode(PlaybackMode.SingleRepeat))
        assertEquals(PlaybackMode.SingleRepeat, coordinator.snapshot.playbackMode)
        assertEquals(PlaybackMode.SingleRepeat, store.read())
    }

    @Test fun rapidSwitchesKeepLastValueAndQueueOperationsDoNotWritePreferences() {
        val durable = SharedPreferencesPlaybackModePreferenceStore(context)
        var writes = 0
        val store = object : PlaybackModePreferenceStore by durable {
            override fun write(mode: PlaybackMode): Boolean { writes++; return durable.write(mode) }
        }
        val coordinator = ServicePlaybackCoordinator(TestPlaybackEngine(), modePreferenceStore = store)
        repeat(10) {
            for (mode in listOf(PlaybackMode.Shuffle, PlaybackMode.SingleRepeat, PlaybackMode.Sequential, PlaybackMode.SingleRepeat)) {
                assertTrue(coordinator.setPlaybackMode(mode))
            }
        }
        assertEquals(40, writes)
        assertEquals(PlaybackMode.SingleRepeat, coordinator().snapshot.playbackMode)
        assertTrue(coordinator.replaceQueue(listOf(traversalEntry("one")), 0, false))
        assertTrue(coordinator.navigateManually(PlaybackTraversalCommand.ExplicitNext))
        assertTrue(coordinator.navigateManually(PlaybackTraversalCommand.ExplicitPrevious))
        assertTrue(coordinator.clearQueue())
        assertEquals(40, writes)
        assertEquals(PlaybackMode.SingleRepeat, coordinator.snapshot.playbackMode)
    }

    private fun coordinator() = ServicePlaybackCoordinator(TestPlaybackEngine(),
        modePreferenceStore = SharedPreferencesPlaybackModePreferenceStore(context))
}
