package com.wenking.samoyedmusic.feature.video

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.wenking.samoyedmusic.core.model.Video
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectBackendProfile
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectOwnerPropagationTest.Fixture
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MvCollectEntryRefreshTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun reopeningVideoPageReadsRemoteRelationInsteadOfKeepingEarlierAcceptedAckForever() {
        val fixture = Fixture(MvCollectBackendProfile.Standard1005_20489, MvCollectState.Collected)
        fixture.toggle()
        fixture.scope.advanceUntilIdle()
        assertEquals(MvCollectState.Collected, fixture.owner.lastConfirmedState(fixture.target))
        val visible = mutableStateOf(true)
        val video = Video(fixture.target.videoRef, "Provider MV", 1_000)
        compose.setContent {
            if (visible.value) {
                val ui = rememberRealMvCollectUi(video, null, fixture.owner, fixture.context, KugouBackend.STANDARD)
                Text(ui.label)
            }
        }
        compose.waitForIdle()
        fixture.scope.advanceUntilIdle()
        assertEquals(1, fixture.reads)
        assertEquals(MvCollectState.NotCollected, fixture.owner.lastConfirmedState(fixture.target))
        compose.runOnIdle { visible.value = false }
        compose.waitForIdle()
        compose.runOnIdle { visible.value = true }
        compose.waitForIdle()
        fixture.scope.advanceUntilIdle()
        assertEquals(2, fixture.reads)
        assertEquals(1, fixture.posts)
    }
}
