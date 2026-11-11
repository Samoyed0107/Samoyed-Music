package com.wenking.samoyedmusic.feature.playlist.remote

import android.content.Context
import com.wenking.samoyedmusic.core.remote.RemoteDataError
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouLitePlaylistDetailRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.LitePlaylistDetailTarget
import com.wenking.samoyedmusic.data.remote.kugou.LitePlaylistOwnedRuntime
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Production default repository/context reader -> actual localhost Detail dispatcher
 * -> strict response parser. No injected currentContext callback, fake device MID,
 * public Provider HTTP, or Membership endpoint. Samoyed persisted identity is seeded
 * only in this isolated Robolectric application's private store.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LitePlaylistOwnedRuntimeVerticalTest {
    private val target = LitePlaylistDetailTarget(6409645)
    private val body = """{"status":1,"data":[{"specialid":6409645,"name":"生产上下文离线验证","count":1}]}"""
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("samoyed_lite_registration_v1", Context.MODE_PRIVATE)

    @Test fun persistedOwnedContextEntersProductionDefaultBuilderAndRealLocalhostMetadataDispatch() = runBlocking {
        prefs.edit().clear().putString("mid", "123456789012345678901")
            .putString("install_uuid", "01234567-89ab-4cde-8123-456789abcdef")
            .putString("mid_provenance", "SOURCE_VERIFIED_SAMOYED")
            .putString("dfid", "-").commit()
        KugouLitePlaylistDetailVerticalTest.Loopback(body).use { server ->
            val client = com.wenking.samoyedmusic.data.remote.kugou.newKugouLitePlaylistDetailHttpClient()
            try {
                val repo = defaultKugouLitePlaylistDetailRepository(
                    context, KugouHttpClient(client),
                    KugouLitePlaylistDetailRequestFactory(server.endpoint.toHttpUrl()) { 1700000000 },
                    // Hermetic test: a missing independent Membership must not
                    // call a real Provider or erase accepted public metadata.
                    membershipSource = LitePlaylistMembershipSource {
                        RemoteDataResult.Failure(RemoteDataError.NotFound)
                    },
                )
                val result = repo.loadMetadata(target) as RemoteDataResult.Success
                assertEquals("生产上下文离线验证", result.value.title)
                assertEquals(1, result.value.detailCount)
                assertEquals(1, server.requests.size)
                val wire = server.requests.single()
                assertTrue(wire.line.startsWith("POST /v1/get_list_info/?"))
                assertTrue(wire.line.contains("mid=123456789012345678901"))
                assertTrue(wire.headers["user-agent"]!!.endsWith("-PlaylistInfoNewProtocol"))
                assertEquals("0", wire.headers["kg-rfb"])
                // A public Detail page is allowed without separately authorized
                // Membership rows. The second request verifies metadata again;
                // it does NOT invent a songs payload or membership authority.
                val page = repo.loadPlaylist(target.searchId) as RemoteDataResult.Success
                assertEquals("生产上下文离线验证", page.value.playlist.title)
                assertTrue(page.value.tracks.isEmpty())
                assertEquals(2, server.requests.size)
            } finally {
                client.connectionPool.evictAll()
                client.dispatcher.executorService.shutdown()
                prefs.edit().clear().commit()
            }
        }
    }

    @Test fun publicMetadataUsesSourceDerivedAnonymousContextWithoutRegisteredIdentity() = runBlocking {
        prefs.edit().clear().commit()
        KugouLitePlaylistDetailVerticalTest.Loopback(body).use { server ->
            val client = com.wenking.samoyedmusic.data.remote.kugou.newKugouLitePlaylistDetailHttpClient()
            try {
                val repo = defaultKugouLitePlaylistDetailRepository(
                    context, KugouHttpClient(client),
                    KugouLitePlaylistDetailRequestFactory(server.endpoint.toHttpUrl()) { 1700000000 },
                )
                assertTrue(repo.loadMetadata(target) is RemoteDataResult.Success)
                assertEquals(1, server.requests.size)
                val anonymous = requireNotNull(LitePlaylistOwnedRuntime(context).currentDetailContext())
                assertEquals(com.wenking.samoyedmusic.core.lite.Lite529MidDeriver.privacyDenied(), anonymous.mid)
                assertEquals("-", anonymous.dfid)
                prefs.edit().putString("mid", "12345")
                    .putString("install_uuid", "01234567-89ab-4cde-8123-456789abcdef")
                    .putString("mid_provenance", "UNKNOWN").commit()
                assertEquals(anonymous.mid, LitePlaylistOwnedRuntime(context).currentDetailContext()?.mid)
                assertTrue(repo.loadMetadata(target) is RemoteDataResult.Success)
                assertEquals(2, server.requests.size)
            } finally {
                client.connectionPool.evictAll()
                client.dispatcher.executorService.shutdown()
                prefs.edit().clear().commit()
            }
        }
    }
}
