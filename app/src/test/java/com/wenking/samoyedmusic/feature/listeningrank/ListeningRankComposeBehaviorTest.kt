package com.wenking.samoyedmusic.feature.listeningrank

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.SuccessResult
import com.wenking.samoyedmusic.core.design.KugouConceptTheme
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankEntry
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankPeriod
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankSnapshot
import com.wenking.samoyedmusic.feature.account.rank.ListeningRankState
import com.wenking.samoyedmusic.feature.download.ProductionDownloadLibrary
import com.wenking.samoyedmusic.feature.account.session.AccountSessionState
import com.wenking.samoyedmusic.playback.FakePlayerController
import java.lang.reflect.Proxy
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1200dp-h1600dp-mdpi")
@OptIn(DelicateCoilApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListeningRankComposeBehaviorTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val requests = CopyOnWriteArrayList<Any>()
    private var testLoader: ImageLoader? = null
    private var originalLoader: ImageLoader? = null

    @After
    fun restoreImageLoader() {
        originalLoader?.let { SingletonImageLoader.setUnsafe(it) }
        testLoader?.shutdown()
    }

    @Test
    fun providerOnlyRankRowRequestsExactArtworkUrlAndRendersLoadedImage() {
        installLoader { chain -> success(chain) }
        val entry = providerEntry(ARTWORK_URL)
        assertNull(entry.canonicalSong)
        render(entry)
        awaitRequest()
        composeRule.waitUntil(5_000) { artworkPixels().all { it == IMAGE_COLOR } }
        assertEquals(listOf(ARTWORK_URL), requests.toList())
        assertMetadata()
    }

    @Test
    fun controlledImageFailureRendersTheSameProductionFallbackAsNullArtwork() {
        val outcome = CompletableDeferred<Unit>()
        val returnedError = CompletableDeferred<Unit>()
        installLoader { chain ->
            outcome.await()
            returnedError.complete(Unit)
            ErrorResult(null, chain.request, IOException("Controlled artwork failure"))
        }
        val entry = render(providerEntry(null))
        val fallback = artworkPixels()
        // Confirm a visibly drawn fallback, not an empty/background-only slot.
        assertTrue(fallback.toSet().size > 20)
        composeRule.runOnIdle { entry.value = providerEntry(ARTWORK_URL) }
        awaitRequest()
        assertFalse("Pending AsyncImage must differ from the drawn fallback", fallback.contentEquals(artworkPixels()))
        outcome.complete(Unit)
        composeRule.waitUntil(5_000) { returnedError.isCompleted }
        composeRule.waitUntil(5_000) { fallback.contentEquals(artworkPixels()) }
        assertEquals(listOf(ARTWORK_URL), requests.toList())
        assertMetadata()
    }

    @Test
    fun nullArtworkRendersFallbackWithoutRemoteRequest() = assertFallbackWithoutRequest(null)

    @Test
    fun blankArtworkRendersFallbackWithoutRemoteRequest() = assertFallbackWithoutRequest("  ")

    @Test
    fun nonHttpArtworkRendersFallbackWithoutRemoteRequest() =
        assertFallbackWithoutRequest("file:///private/rank.jpg")

    @Test
    fun malformedArtworkRendersFallbackWithoutRemoteRequest() =
        assertFallbackWithoutRequest("not-an-artwork-url")

    @Test
    fun canonicalRankRowUsesTheSameArtworkRequestAndRenderPath() {
        installLoader { chain -> success(chain) }
        val song = Song(
            id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "111").canonicalId(),
            hash = HASH,
            title = TITLE,
            artist = ARTIST,
            album = "Canonical Album",
            durationMs = 245_000L,
            quality = AudioQuality.Standard,
            artworkUrl = ARTWORK_URL,
            playbackAccess = PlaybackAccess.Unresolved,
            providerAlbumAudioId = "222",
        )
        render(ListeningRankEntry(ordinal = 1, song = song))
        awaitRequest()
        composeRule.waitUntil(5_000) { artworkPixels().all { it == IMAGE_COLOR } }
        assertEquals(listOf(ARTWORK_URL), requests.toList())
        assertMetadata()
    }

    private fun assertFallbackWithoutRequest(url: String?) {
        installLoader { error("Invalid artwork must never reach the image loader") }
        val state = render(providerEntry(null))
        val fallback = artworkPixels()
        assertTrue(fallback.toSet().size > 20)
        composeRule.runOnIdle { state.value = providerEntry(url) }
        composeRule.waitForIdle()
        assertTrue("Production fallback must remain identical for $url", fallback.contentEquals(artworkPixels()))
        assertTrue("No remote image request for $url", requests.isEmpty())
        assertMetadata()
    }

    private fun installLoader(result: suspend (Interceptor.Chain) -> ImageResult) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        originalLoader = SingletonImageLoader.get(context)
        val loader = ImageLoader.Builder(context)
            .components {
                add(object : Interceptor {
                    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                        requests += chain.request.data
                        return result(chain)
                    }
                })
            }
            .build()
        testLoader = loader
        SingletonImageLoader.setUnsafe(loader)
    }

    private fun success(chain: Interceptor.Chain): SuccessResult = SuccessResult(
        image = ColorImage(IMAGE_COLOR, width = 40, height = 40),
        request = chain.request,
        dataSource = DataSource.MEMORY,
    )

    private fun awaitRequest() {
        // Apply pending entry recomposition/layout before awaiting Coil's coroutine.
        composeRule.waitForIdle()
        composeRule.waitUntil(5_000) { requests.isNotEmpty() }
        composeRule.waitForIdle()
    }

    private fun assertMetadata() {
        composeRule.onNodeWithText(TITLE).fetchSemanticsNode()
        composeRule.onNodeWithText(ARTIST).fetchSemanticsNode()
    }

    private fun artworkPixels(): IntArray {
        // The shared compact row centers its title-and-artist column beside the
        // 40dp cover with a 10dp gap. The title alone sits above the cover center.
        // mdpi fixes dp-to-pixel conversion; sample inside the rounded boundary.
        val title = composeRule.onNodeWithText(TITLE, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val artist = composeRule.onNodeWithText(ARTIST, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val columnCenterY = (minOf(title.top, artist.top) + maxOf(title.bottom, artist.bottom)) / 2f
        val left = (title.left - 10 - 40).toInt()
        val top = (columnCenterY - 20).toInt()
        return composeRule.runOnIdle {
            val view = requireNotNull(findComposeView(composeRule.activity.window.decorView))
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            try {
                // PixelCopy requires a hardware frame callback unavailable in this
                // Robolectric harness. Draw the actual production Compose View instead.
                view.draw(Canvas(bitmap))
                IntArray(32 * 32).also { pixels ->
                    bitmap.getPixels(pixels, 0, 32, left + 4, top + 4, 32, 32)
                }
            } finally {
                bitmap.recycle()
            }
        }
    }

    private fun findComposeView(view: View): View? {
        if (view.javaClass.simpleName == "AndroidComposeView") return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findComposeView(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun providerEntry(artworkUrl: String?) = ListeningRankEntry(
        ordinal = 1,
        title = TITLE,
        artist = ARTIST,
        album = "Provider Album",
        durationMs = 245_000L,
        hash = HASH,
        quality = AudioQuality.Unknown,
        artworkUrl = artworkUrl,
        providerAlbumAudioId = "222",
        providerAudioId = "333",
        providerAlbumId = "444",
        canonicalSong = null,
    )

    private fun render(initialEntry: ListeningRankEntry): MutableState<ListeningRankEntry> {
        val entry = mutableStateOf(initialEntry)
        composeRule.setContent {
            val snapshot = ListeningRankSnapshot(
                accountIdentity = AccountIdentity(AccountProvider.KUGOU, "rank-compose-account"),
                sessionGeneration = SessionGeneration(1),
                period = ListeningRankPeriod.RecentWeek,
                entries = listOf(entry.value),
                accountPlayTotal = null,
                dataDate = null,
            )
            KugouConceptTheme {
                ListeningRankScreen(
                    sessionState = AccountSessionState.LoggedIn,
                    state = ListeningRankState.Content(snapshot),
                    onLoadPeriod = {},
                    playerState = FakePlayerController(emptyList()).state,
                    onBack = {},
                    onLoginRequested = {},
                    onPlayQueue = { _, _, _ -> },
                    onPlayPause = {},
                    onSongActionRequest = {},
                    downloadLibrary = emptyDownloadLibrary(),
                    onQueueNextEntries = {},
                    onProviderNativeShare = {},
                    onProviderNativeSongInformation = {},
                )
            }
        }
        composeRule.waitForIdle()
        return entry
    }

    private fun emptyDownloadLibrary(): ProductionDownloadLibrary = Proxy.newProxyInstance(
        ProductionDownloadLibrary::class.java.classLoader,
        arrayOf(ProductionDownloadLibrary::class.java),
    ) { proxy, method, args ->
        when (method.name) {
            "getDownloadedTracks", "getDownloadedVideos", "getActiveDownloads" -> emptyList<Any>()
            "isRootReady" -> true
            "hashCode" -> 0
            "equals" -> proxy === args?.firstOrNull()
            "toString" -> "EmptyListeningRankDownloadLibrary"
            else -> error("Unexpected download library access: ${method.name}")
        }
    } as ProductionDownloadLibrary

    private companion object {
        const val TITLE = "Provider Only"
        const val ARTIST = "Provider Artist"
        const val HASH = "0123456789abcdef0123456789abcdef"
        const val ARTWORK_URL = "https://example.com/provider.jpg?size=40&original=1"
        const val IMAGE_COLOR = -65281 // Opaque magenta, distinct from every fallback palette.
    }
}
