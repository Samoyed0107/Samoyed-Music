package com.wenking.samoyedmusic.feature.video

import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectBackendProfile
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectOwnerPropagationTest.Fixture
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectOwnerState
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RealMvCollectUiTest {
    @Test
    fun newPageReadKeepsKnownRelationForImmediateOppositeIntent() = forEachRoute { fixture ->
        fixture.toggle()
        fixture.scope.advanceUntilIdle()
        fixture.owner.refresh(fixture.target)
        assertEquals(fixture.desired == MvCollectState.Collected, ui(fixture).collected)
        ui(fixture).onToggle()
        assertEquals(fixture.before, (fixture.owner.state as MvCollectOwnerState.Pending).desired)
        fixture.scope.advanceUntilIdle()
        assertEquals(2, fixture.posts)
    }

    @Test
    fun initialReadDoesNotBlockImmediateCollectIntent() = forEachRoute { fixture ->
        fixture.owner.refresh(fixture.target)
        val button = ui(fixture)
        assertTrue(button.enabled)
        button.onToggle()
        assertEquals(MvCollectState.Collected, (fixture.owner.state as MvCollectOwnerState.Pending).desired)
        fixture.scope.advanceUntilIdle()
        assertEquals(1, fixture.posts)
    }

    @Test
    fun ambiguousIntentStaysSelectedAndRecheckNeverReplaysPost() = forEachRoute { fixture ->
        fixture.unknownAck = true
        fixture.toggle()
        val pending = ui(fixture)
        assertEquals(fixture.desired == MvCollectState.Collected, pending.collected)
        assertFalse(pending.enabled)
        fixture.scope.advanceUntilIdle()
        assertTrue(fixture.owner.state is MvCollectOwnerState.Ambiguous)

        val ambiguous = ui(fixture)
        assertEquals(fixture.desired == MvCollectState.Collected, ambiguous.collected)
        assertTrue(ambiguous.label.contains("待核对"))
        assertTrue(ambiguous.enabled)
        val reads = fixture.reads
        ambiguous.onToggle()
        assertEquals(fixture.desired == MvCollectState.Collected, ui(fixture).collected)
        fixture.scope.advanceUntilIdle()
        assertEquals(1, fixture.posts)
        assertEquals(reads + 1, fixture.reads)
        assertEquals(fixture.desired == MvCollectState.Collected, ui(fixture).collected)
        assertTrue(ui(fixture).label.contains("待核对"))

        fixture.availableAt = 0L
        ui(fixture).onToggle()
        fixture.scope.advanceUntilIdle()
        assertEquals(MvCollectOwnerState.Relation(fixture.target, fixture.desired), fixture.owner.state)
        assertEquals(1, fixture.posts)
        fixture.unknownAck = false
        // The next click now uses the confirmed relation and sends the opposite direction.
        ui(fixture).onToggle()
        assertEquals(fixture.before, (fixture.owner.state as MvCollectOwnerState.Pending).desired)
        fixture.scope.advanceUntilIdle()
        assertEquals(2, fixture.posts)
    }

    @Test
    fun oldButtonCallbackCannotReplacePendingIntentOrSubmitAgain() = forEachRoute { fixture ->
        val oldButton = ui(fixture)
        fixture.toggle()
        val pending = fixture.owner.state
        oldButton.onToggle()
        assertSame(pending, fixture.owner.state)
        fixture.scope.runCurrent()
        assertEquals(1, fixture.posts)
        fixture.scope.advanceUntilIdle()
    }

    @Test
    fun explicitRejectRollsBackVisualAndReportsFailure() = forEachRoute { fixture ->
        fixture.rejected = true
        fixture.toggle()
        assertEquals(fixture.desired == MvCollectState.Collected, ui(fixture).collected)
        fixture.scope.advanceUntilIdle()
        assertTrue(fixture.owner.state is MvCollectOwnerState.Failed)
        assertEquals(fixture.before == MvCollectState.Collected, ui(fixture).collected)
        assertTrue(ui(fixture).label.contains("失败"))
        assertEquals(1, fixture.posts)
    }

    @Test
    fun failedWriteUsesLastConfirmedRelationshipWithoutExtraRead() = forEachRoute { fixture ->
        fixture.rejected = true
        // Reject rolls back without another scan.
        fixture.availableOnRead = 4
        fixture.toggle()
        fixture.scope.advanceUntilIdle()
        val failed = fixture.owner.state as MvCollectOwnerState.Failed
        assertEquals(fixture.before, failed.observedState)
        assertEquals(fixture.before == MvCollectState.Collected, ui(fixture).collected)
        assertEquals(0, fixture.reads)
        assertTrue(ui(fixture).label.contains("失败"))
        assertEquals(1, fixture.posts)
    }

    private fun ui(fixture: Fixture) = realMvCollectUi(fixture.target, fixture.owner, true)

    private fun forEachRoute(block: (Fixture) -> Unit) {
        for (profile in MvCollectBackendProfile.entries) {
            for (desired in listOf(MvCollectState.Collected, MvCollectState.NotCollected)) {
                block(Fixture(profile, desired))
            }
        }
    }
}
