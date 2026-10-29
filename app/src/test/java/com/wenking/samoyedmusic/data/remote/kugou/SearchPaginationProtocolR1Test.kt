package com.wenking.samoyedmusic.data.remote.kugou

import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchPaginationProtocolR1Test {
    private val standardContext = KugouAnonymousContext(mid = "123456789012345")
    private val liteContext = KugouAnonymousContext(mid = "12345678901234567890")
    private val clock = { 1_760_000_000L }

    @Test
    fun allEightRoutes_resignPageOneTwoThreeWithoutChangingBackendProfiles() {
        val routes = listOf(
            Route("standard-song", 30, false) { page ->
                KugouSearchRequestFactory(standardContext, clock).create("Q", page = page)
            },
            Route("standard-album", 30, false) { page ->
                KugouSearchAlbumRequestFactory(standardContext, clock).create("Q", page = page)
            },
            Route("standard-playlist", 30, false) { page ->
                KugouSearchPlaylistRequestFactory(standardContext, clock).create("Q", page = page)
            },
            Route("standard-video", 30, false) { page ->
                KugouSearchVideoRequestFactory(standardContext, clock).create("Q", page = page)
            },
            Route("lite-song", 30, true) { page ->
                KugouLiteSearchRequestFactory(liteContext, clock).create("Q", page)
            },
            Route("lite-album", 20, true) { page ->
                KugouLiteAlbumSearchRequestFactory(liteContext, clock).create("Q", page)
            },
            Route("lite-playlist", 30, true) { page ->
                KugouLitePlaylistSearchRequestFactory(liteContext, clockSeconds = clock).create("Q", page)
            },
            Route("lite-video", 30, true) { page ->
                KugouLiteVideoSearchRequestFactory(liteContext, clockSeconds = clock).create("Q", page)
            },
        )

        routes.forEach { route ->
            val requests = (1..3).map(route.create)
            assertEquals(route.name, listOf("1", "2", "3"), requests.map { it.url.queryParameter("page") })
            assertEquals(route.name, listOf(route.pageSize.toString()), requests.map {
                it.url.queryParameter("pagesize")
            }.distinct())
            assertEquals(route.name, 3, requests.map { it.url.queryParameter("signature") }.distinct().size)
            requests.forEach { request ->
                val transmitted = request.url.queryParameterNames.associateWith { name ->
                    request.url.queryParameter(name).orEmpty()
                }.toMutableMap()
                val signature = transmitted.remove("signature")
                val expected = if (route.lite) {
                    KugouSigningProfile.LITE_ANDROID.sign(transmitted)
                } else {
                    KugouRequestSigner.sign(transmitted)
                }
                assertEquals(route.name, expected, signature)
            }
        }
    }

    @Test
    fun allEightRoutes_rejectPageZeroAndFiftyOne() {
        val factories = listOf<(Int) -> Request>(
            { KugouSearchRequestFactory(standardContext, clock).create("Q", page = it) },
            { KugouSearchAlbumRequestFactory(standardContext, clock).create("Q", page = it) },
            { KugouSearchPlaylistRequestFactory(standardContext, clock).create("Q", page = it) },
            { KugouSearchVideoRequestFactory(standardContext, clock).create("Q", page = it) },
            { KugouLiteSearchRequestFactory(liteContext, clock).create("Q", it) },
            { KugouLiteAlbumSearchRequestFactory(liteContext, clock).create("Q", it) },
            { KugouLitePlaylistSearchRequestFactory(liteContext, clockSeconds = clock).create("Q", it) },
            { KugouLiteVideoSearchRequestFactory(liteContext, clockSeconds = clock).create("Q", it) },
        )

        factories.forEach { factory ->
            listOf(0, 51).forEach { page ->
                assertTrue(runCatching { factory(page) }.exceptionOrNull() is IllegalArgumentException)
            }
        }
    }

    @Test
    fun changingPageActuallyChangesSignature() {
        val factory = KugouSearchRequestFactory(standardContext, clock)
        assertNotEquals(
            factory.create("Q", page = 1).url.queryParameter("signature"),
            factory.create("Q", page = 2).url.queryParameter("signature"),
        )
    }

    private data class Route(
        val name: String,
        val pageSize: Int,
        val lite: Boolean,
        val create: (Int) -> Request,
    )
}
