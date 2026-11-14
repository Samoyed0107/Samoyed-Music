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
    fun unknownAckDoesNotAutoReplayButExplicitRetryIsSinglePost() = forEachRoute { fixture ->
        fixture.unknownAck = true
        fixture.toggle()
        assertFalse(ui(fixture).enabled)
        fixture.scope.advanceUntilIdle()
        val ambiguous = ui(fixture)
        assertTrue(fixture.owner.state is MvCollectOwnerState.Ambiguous)
        assertTrue(ambiguous.label.contains("重试"))
        assertTrue(ambiguous.enabled)
        assertEquals(1, fixture.posts)
        val reads = fixture.reads

        // Only a direct user click retries; no automatic POST or mandatory read.
        ambiguous.onToggle()
        fixture.scope.advanceUntilIdle()
        assertEquals(2, fixture.posts)
        assertEquals(reads, fixture.reads)
        assertTrue(fixture.owner.state is MvCollectOwnerState.Ambiguous)

        fixture.unknownAck = false
        ui(fixture).onToggle()
        fixture.scope.advanceUntilIdle()
        assertEquals(3, fixture.posts)
        assertEquals(MvCollectOwnerState.Relation(fixture.target, fixture.desired), fixture.owner.state)

        // Next explicit toggle reverses direction using the confirmed relation.
        ui(fixture).onToggle()
        fixture.scope.advanceUntilIdle()
        assertEquals(4, fixture.posts)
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
