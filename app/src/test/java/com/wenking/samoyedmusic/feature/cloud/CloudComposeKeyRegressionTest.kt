package com.wenking.samoyedmusic.feature.cloud

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudMembershipId
import com.wenking.samoyedmusic.feature.cloud.provider.CloudProviderItem
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadSnapshot
import com.wenking.samoyedmusic.feature.cloud.provider.CloudReadState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteState
import com.wenking.samoyedmusic.feature.cloud.provider.CloudWriteSubmitResult
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.library.components.CanonicalCollectionSongTableHeader
import com.wenking.samoyedmusic.playback.FakePlayerController
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1200dp-h1600dp")
class CloudComposeKeyRegressionTest {
    @get:Rule val composeRule = createComposeRule()

    private val account = AccountIdentity(AccountProvider.KUGOU, "compose-key-account")
    private val playerState = FakePlayerController(emptyList()).state
    private val downloadLibrary = emptyDownloadLibrary()

    @Test
    fun mainCloudComposesProviderRowWithoutUnsupportedLazySaveableKey() {
        composeRule.setContent {
            PrivateMusicCloudScreen(
                sessionState = AccountSessionState.LoggedIn,
                state = contentState("kv-main", "Main identityless.wma"),
                writeState = CloudWriteState.Idle,
                downloadBackend = KugouBackend.STANDARD,
                downloadLibrary = downloadLibrary,
                playerState = playerState,
                onLogin = {},
                onBack = {},

                onUpload = {},
                onRetry = {},
                onDelete = { CloudWriteSubmitResult.Accepted },
                onPlayQueue = { _, _ -> },
                onQueueNext = {},
                onPlayPause = {},
                onSongActionRequest = {},
                onAddToPlaylist = {},
                modifier = Modifier.fillMaxSize(),
            )
        }

        composeRule.waitForIdle()
    }

    @Test
    fun cloudSearchComposesProviderRowWithoutUnsupportedLazySaveableKey() {
        composeRule.setContent {
            CloudSearchScreen(
                sessionState = AccountSessionState.LoggedIn,
                state = contentState("kv-search", "Search identityless.m4a"),
                writeState = CloudWriteState.Idle,
                downloadBackend = KugouBackend.STANDARD,
                downloadLibrary = downloadLibrary,
                localTracks = emptyList(),
                playerState = playerState,
                onLogin = {},
                onBack = {},
                onRetry = {},
                onDelete = { CloudWriteSubmitResult.Accepted },
                onPlayQueue = { _, _ -> },
                onPlayPause = {},
                onSongActionRequest = {},
                modifier = Modifier.fillMaxSize(),
            )
        }

        composeRule.onNode(hasSetTextAction()).performTextInput("Search")
        composeRule.waitForIdle()
    }

    @Test
    fun cloudPadTableUsesCompactDurationAndOperationSlots() {
        composeRule.setContent {
            PrivateMusicCloudScreen(
                sessionState = AccountSessionState.LoggedIn,
                state = contentState("kv-header", "Header identityless.m4a"),
                writeState = CloudWriteState.Idle,
                downloadBackend = KugouBackend.STANDARD,
                downloadLibrary = downloadLibrary,
                playerState = playerState,
                onLogin = {},
                onBack = {},

                onUpload = {},
                onRetry = {},
                onDelete = { CloudWriteSubmitResult.Accepted },
                onPlayQueue = { _, _ -> },
                onQueueNext = {},
                onPlayPause = {},
                onSongActionRequest = {},
                onAddToPlaylist = {},
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Cloud's capacity section precedes the LazyColumn's sticky song toolbar.
        // Verify the existing Pad compact header after bringing it into composition.
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(4)
        composeRule.onNodeWithText("时长").fetchSemanticsNode()
        composeRule.onNodeWithText("操作").fetchSemanticsNode()
        assertTrue(composeRule.onAllNodesWithText("专辑").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("音质").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun inlineSearchFiltersCurrentCloudAndCancelRestoresMembershipWithoutNavigation() {
        val first = contentState("kv-one", "First track.m4a").snapshot
        val second = contentState("kv-two", "Second track.wma").snapshot.orderedItems.single()
        val cloud = CloudReadState.Content(first.copy(
            providerTotal = 2,
            orderedItems = first.orderedItems + second,
        ))
        val searchEvents = mutableListOf<Boolean>()
        var navigations = 0
        composeRule.setContent {
            PrivateMusicCloudScreen(
                sessionState = AccountSessionState.LoggedIn,
                state = cloud,
                writeState = CloudWriteState.Idle,
                downloadBackend = KugouBackend.LITE,
                downloadLibrary = downloadLibrary,
                playerState = playerState,
                onLogin = {},
                onBack = { navigations++ },
                onUpload = {},
                onRetry = {},
                onDelete = { CloudWriteSubmitResult.Accepted },
                onPlayQueue = { _, _ -> },
                onQueueNext = {},
                onPlayPause = {},
                onSongActionRequest = {},
                onAddToPlaylist = {},
                onCollectionSearchActiveChange = { searchEvents += it },
                modifier = Modifier.fillMaxSize(),
            )
        }
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(4)
        composeRule.onNodeWithContentDescription("搜索").performClick()
        composeRule.onNode(hasSetTextAction()).performTextInput("Second")
        composeRule.onNodeWithText("Second track.wma", substring = true).assertExists()
        assertTrue(composeRule.onAllNodesWithText("First track.m4a", substring = true).fetchSemanticsNodes().isEmpty())
        composeRule.onNode(hasSetTextAction()).performTextClearance()
        composeRule.onNode(hasSetTextAction()).performTextInput("nonexistent")
        composeRule.onNodeWithText("未找到相关歌曲").assertExists()
        composeRule.onNodeWithText("取消").performClick()
        composeRule.onNodeWithText("First track.m4a", substring = true).assertExists()
        composeRule.onNodeWithText("Second track.wma", substring = true).assertExists()
        composeRule.runOnIdle {
            assertTrue(searchEvents.contains(true))
            assertTrue(searchEvents.last() == false)
            assertTrue(navigations == 0)
        }
    }

    @Test
    fun canonicalLibraryHeaderStillUsesQualitySlot() {
        composeRule.setContent { CanonicalCollectionSongTableHeader() }

        composeRule.onNodeWithText("音质").fetchSemanticsNode()
        assertTrue(composeRule.onAllNodesWithText("专辑").fetchSemanticsNodes().isEmpty())
    }

    private fun contentState(providerKvId: String, fileName: String): CloudReadState.Content =
        CloudReadState.Content(
            CloudReadSnapshot(
                accountIdentity = account,
                sessionGeneration = SessionGeneration(7),
                providerTotal = 1,
                orderedItems = listOf(
                    CloudProviderItem(
                        membershipId = CloudMembershipId(account, providerKvId),
                        canonicalSong = null,
                        providerHash = "provider-hash",
                        providerStandardHash = null,
                        audioId = "audio-id",
                        albumAudioId = "album-audio-id",
                        rawFlag = "provider-flag",
                        sizeBytes = 1_024L,
                        fileName = fileName,
                    ),
                ),
            ),
        )

    private fun emptyDownloadLibrary(): ProductionDownloadLibrary = Proxy.newProxyInstance(
        ProductionDownloadLibrary::class.java.classLoader,
        arrayOf(ProductionDownloadLibrary::class.java),
    ) { proxy, method, args ->
        when (method.name) {
            "getDownloadedTracks", "getDownloadedVideos", "getActiveDownloads" -> emptyList<Any>()
            "isRootReady" -> true
            "hashCode" -> 0
            "equals" -> proxy === args?.firstOrNull()
            "toString" -> "EmptyCloudDownloadLibrary"
            else -> error("Unexpected download library access: ${method.name}")
        }
    } as ProductionDownloadLibrary
}
