package com.wenking.samoyedmusic.playback

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AudioSessionPersistenceTest {
    private fun saved(size: Int=3): DurableAudioSession {
        val entries=(0 until size).map { traversalEntry("saved-$it") }
        return DurableAudioSession(entries,entries.map { it.occurrenceId },entries.first().occurrenceId,11_000)
    }
    private class MemoryStore(var session: DurableAudioSession? = null): AudioSessionStore {
        val events=mutableListOf<Int>()
        var beforeSave: (() -> Unit)? = null
        override fun read()=session
        override fun save(session: DurableAudioSession) { beforeSave?.invoke(); events+=session.entries.size; this.session=session }
        override fun clear() { events+=0; session=null }
    }
    private fun run(block: suspend (AudioSessionPersistence,MemoryStore) -> Unit) = runBlocking {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val store=MemoryStore()
        val persistence=AudioSessionPersistence(store,scope)
        try { withTimeout(10_000) { block(persistence,store) } } finally { scope.cancel() }
    }

    @Test fun serializedSlowOldWriteNewQueueAndClearCannotResurrectOldSession()=run { p,s ->
        val started=CountDownLatch(1); val release=CountDownLatch(1)
        var first=true
        s.beforeSave={if(first){ first=false; started.countDown(); check(release.await(5,TimeUnit.SECONDS)) }}
        p.record(saved(),false)
        assertTrue(started.await(5,TimeUnit.SECONDS))
        p.record(saved(4),false)
        p.record(DurableAudioSession(emptyList(),emptyList(),null,0),false)
        release.countDown(); p.flush()
        assertEquals(listOf(3,4,0),s.events)
        assertNull(p.read())
    }

    @Test fun failedWriteDoesNotBlockLaterNewQueue()=run { p,s ->
        var fail=true
        s.beforeSave={if(fail){fail=false;error("synthetic disk failure")}}
        p.record(saved(),false)
        p.record(saved(4),false)
        p.flush()
        assertEquals(4,p.read()!!.entries.size)
        assertEquals(listOf(4),s.events)
    }

    @Test fun sameQueueProgressThrottlesButFiveSecondCheckpointAndPausePersist()=runBlocking {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val store=MemoryStore(); var now=0L
        val p=AudioSessionPersistence(store,scope) {now}
        val original=saved()
        try {
            p.record(original,true)
            repeat(20){now=it*200L;p.record(original.copy(positionMs=11_000+now),true)}
            p.flush(); assertEquals(1,store.events.size)
            now=5_000; p.record(original.copy(positionMs=16_000),true)
            now=5_100; p.record(original.copy(positionMs=16_100),false)
            p.flush(); assertEquals(3,store.events.size); assertEquals(16_100,p.read()!!.positionMs)
        } finally {scope.cancel()}
    }

    @Test fun temporaryEmptyStartupNeverOverwritesDiskButExplicitClearDoes()=run { p,s ->
        s.session=saved()
        val c=ServicePlaybackCoordinator(TestPlaybackEngine(),sessionPersistence=p)
        repeat(5){c.sampleAndExpireRemoteSources()}
        p.flush(); assertEquals(3,p.read()!!.entries.size); assertTrue(s.events.isEmpty())
        assertTrue(c.clearQueue()); p.flush(); assertNull(p.read())
        assertFalse(c.restoreSessionIfEmpty(saved()));c.release()
    }

    @Test fun failedTransactionDoesNotSaveCandidateQueue()=run { p,s ->
        val base=TestPlaybackEngine();var fail=false
        val engine=object:PlaybackEngine by base {
            override fun applyTimelinePolicy(policy:Media3TimelinePolicy){if(fail){fail=false;error("synthetic failure")};base.applyTimelinePolicy(policy)}
        }
        val c=ServicePlaybackCoordinator(engine,sessionPersistence=p)
        assertTrue(c.replaceQueue(saved().entries,0,false));p.flush()
        val original=p.read()!!;val events=s.events.size
        fail=true;assertFalse(c.replaceQueue(saved(4).entries,0,false));p.flush()
        assertEquals(original,p.read());assertEquals(events,s.events.size);c.release()
    }

    @Test fun coordinatorRecreationRestoresPersistedCommittedQueueAndSavedMode()=run { p,_ ->
        val first=ServicePlaybackCoordinator(TestPlaybackEngine(),sessionPersistence=p)
        assertTrue(first.replaceQueue(saved().entries,1,false));p.flush()
        val session=p.read()!!
        val second=ServicePlaybackCoordinator(TestPlaybackEngine(),sessionPersistence=p,
            modePreferenceStore=object:PlaybackModePreferenceStore {override fun read()=PlaybackMode.SingleRepeat;override fun write(mode:PlaybackMode)=true})
        assertTrue(second.restoreSessionIfEmpty(session))
        assertEquals(session.entries,second.snapshot.queueEntries)
        assertEquals(PlaybackMode.SingleRepeat,second.snapshot.playbackMode)
        assertFalse(second.snapshot.isPlaying);first.release();second.release()
    }

    @Test fun modeOnlyChangeDuringStartupDoesNotEraseOrBlockSavedQueue()=run { p,s ->
        s.session=saved()
        val c=ServicePlaybackCoordinator(TestPlaybackEngine(),sessionPersistence=p)
        assertTrue(c.setPlaybackMode(PlaybackMode.Shuffle));p.flush()
        assertNotNull(p.read())
        assertTrue(c.restoreSessionIfEmpty(p.read()!!))
        assertEquals(PlaybackMode.Shuffle,c.snapshot.playbackMode);c.release()
    }

    @Test fun explicitPauseSavesLatestPositionWithoutWaitingForFiveSecondSample()=run { p,_ ->
        val base=TestPlaybackEngine();var position=11_000L
        val engine=object:PlaybackEngine by base {override val positionMs get()=position}
        val c=ServicePlaybackCoordinator(engine,sessionPersistence=p)
        assertTrue(c.replaceQueue(saved().entries,0,false));p.flush()
        position=15_000;c.onPauseRequested();p.flush()
        assertEquals(15_000L,p.read()!!.positionMs);c.release()
    }
}
