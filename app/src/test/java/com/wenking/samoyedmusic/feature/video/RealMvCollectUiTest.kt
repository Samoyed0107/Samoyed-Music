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
    fun ambiguousIntentStaysSelectedAndRecheckNeverReplaysPost() = forEachRoute { fixture ->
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
    fun failedWriteUsesFreshestDefiniteRelationshipForRollback() = forEachRoute { fixture ->
        fixture.rejected = true
        // Pre/admission/post see the old relation; Owner's existing extra read is newer.
        fixture.availableOnRead = 4
        fixture.toggle()
        fixture.scope.advanceUntilIdle()
        val failed = fixture.owner.state as MvCollectOwnerState.Failed
        assertEquals(fixture.desired, failed.observedState)
        assertEquals(fixture.desired == MvCollectState.Collected, ui(fixture).collected)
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
