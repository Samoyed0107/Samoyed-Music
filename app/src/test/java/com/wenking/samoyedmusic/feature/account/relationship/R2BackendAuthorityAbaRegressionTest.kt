package com.wenking.samoyedmusic.feature.account.relationship

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.artist.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.mvcollect.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class R2BackendAuthorityAbaRegressionTest {
    @After fun resetMainDispatcher() { Dispatchers.resetMain() }

    @Test fun artistFollowOldPreRemainsRevokedAfterStandardLiteStandard() = artistProbe(true, true)
    @Test fun artistUnfollowOldPreRemainsRevokedAfterStandardLiteStandard() = artistProbe(false, true)
    @Test fun artistFollowStayingLiteDispatchesNothing() = artistProbe(true, false)
    @Test fun artistUnfollowStayingLiteDispatchesNothing() = artistProbe(false, false)
    @Test fun mvCollectOldPreRemainsRevokedAfterStandardLiteStandard() = mvProbe(true, true)
    @Test fun mvCancelOldPreRemainsRevokedAfterStandardLiteStandard() = mvProbe(false, true)
    @Test fun mvCollectStayingLiteDispatchesNothing() = mvProbe(true, false)
    @Test fun mvCancelStayingLiteDispatchesNothing() = mvProbe(false, false)
    @Test fun artistBackendPreferenceRevisionRetiresOldIntentEvenBeforeOwnerRefresh() = artistRevisionProbe()
    @Test fun mvBackendPreferenceRevisionRetiresOldIntentEvenBeforeOwnerRefresh() = mvRevisionProbe()

    private fun artistProbe(follow: Boolean, returnToStandard: Boolean) {
        val scope = TestScope(StandardTestDispatcher())
        Dispatchers.setMain(StandardTestDispatcher(scope.testScheduler))
        val preEntered = CompletableDeferred<Unit>()
        val releasePre = CompletableDeferred<Unit>()
        var reads = 0
        var writes = 0
        var followed = !follow
        val standard = context(KugouSessionNamespace.STANDARD, "735201", AuthenticatedRequestExecutor { request ->
            when (request.purpose) {
                ARTIST_FOLLOW_EXACT_READ_PURPOSE -> {
                    reads += 1
                    if (reads == 2) { preEntered.complete(Unit); releasePre.await() }
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"is_follow":${if (followed) 1 else 0}}}""")
                }
                (if (follow) ARTIST_FOLLOW_SINGER_PURPOSE else ARTIST_UNFOLLOW_SINGER_PURPOSE) -> {
                    writes += 1
                    followed = follow
                    AuthenticatedResponse(200, """{"status":1,"error_code":0}""")
                }
                else -> error("Unexpected Artist request: ${request.purpose}")
            }
        })
        val lite = context(KugouSessionNamespace.LITE, "735203", AuthenticatedRequestExecutor { error("Lite transport must not run") })
        var backend = KugouBackend.STANDARD
        val current = { accountPrivateAuthorityOrNull(backend, if (backend == KugouBackend.STANDARD) standard else lite) }
        val owner = ArtistFollowOwner.productionReadOnlyFactory(current).create(ArtistFollowOwner::class.java)
        val target = requireNotNull(ArtistFollowTarget.from(ref(RemoteCatalogEntityKind.Artist, "73520")))

        if (follow) owner.follow(target) else owner.unfollow(target)
        scope.runCurrent()
        assertTrue(preEntered.isCompleted)
        backend = KugouBackend.LITE
        owner.refreshAuthBinding()
        assertEquals(ArtistFollowOwnerState.Idle, owner.state)
        if (returnToStandard) {
            backend = KugouBackend.STANDARD
            owner.refreshAuthBinding()
            assertEquals(ArtistFollowOwnerState.Idle, owner.state)
        }
        releasePre.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals("revoked Artist intent must never regain mutation admission", 0, writes)
        if (returnToStandard) {
            if (follow) owner.follow(target) else owner.unfollow(target)
            scope.advanceUntilIdle()
            assertEquals("fresh Standard Artist intent must dispatch exactly once", 1, writes)
        }
    }

    private fun mvProbe(collect: Boolean, returnToStandard: Boolean) {
        val scope = TestScope(StandardTestDispatcher())
        Dispatchers.setMain(StandardTestDispatcher(scope.testScheduler))
        val preEntered = CompletableDeferred<Unit>()
        val releasePre = CompletableDeferred<Unit>()
        var reads = 0
        var writes = 0
        var collected = !collect
        val standard = context(KugouSessionNamespace.STANDARD, "735202", AuthenticatedRequestExecutor { request ->
            when (request.purpose) {
                MV_COLLECT_READ_PURPOSE -> {
                    reads += 1
                    if (reads == 2) { preEntered.complete(Unit); releasePre.await() }
                    val body = if (collected)
                        """{"status":1,"error_code":0,"data":{"ver":1,"ctotal":1,"info":[{"video_id":73520,"is_short":0,"provider":"P","video_name":"MV"}]}}"""
                    else """{"status":1,"error_code":0,"data":{"ver":1,"ctotal":0,"info":[]}}"""
                    AuthenticatedResponse(200, body)
                }
                (if (collect) MV_COLLECT_MUTATE_PURPOSE else MV_CANCEL_MUTATE_PURPOSE) -> {
                    writes += 1
                    collected = collect
                    AuthenticatedResponse(200, """{"status":1}""")
                }
                else -> error("Unexpected MV request: ${request.purpose}")
            }
        })
        val lite = context(KugouSessionNamespace.LITE, "735203", AuthenticatedRequestExecutor { error("Lite transport must not run") })
        var backend = KugouBackend.STANDARD
        val current = { accountPrivateAuthorityOrNull(backend, if (backend == KugouBackend.STANDARD) standard else lite) }
        val owner = MvCollectOwner.productionDebugGatedFactory(current).create(MvCollectOwner::class.java)
        val target = requireNotNull(MvCollectTrustedTestFixtures.fromProviderRelation(
            ref(RemoteCatalogEntityKind.Song, "7"), ref(RemoteCatalogEntityKind.Video, "73520"),
        ))

        if (collect) owner.collect(target) else owner.cancel(target)
        scope.runCurrent()
        assertTrue(preEntered.isCompleted)
        backend = KugouBackend.LITE
        owner.refreshAuthBinding()
        assertEquals(MvCollectOwnerState.Idle, owner.state)
        if (returnToStandard) {
            backend = KugouBackend.STANDARD
            owner.refreshAuthBinding()
            assertEquals(MvCollectOwnerState.Idle, owner.state)
        }
        releasePre.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals("revoked MV intent must never regain mutation admission", 0, writes)
        if (returnToStandard) {
            if (collect) owner.collect(target) else owner.cancel(target)
            scope.advanceUntilIdle()
            assertEquals("fresh Standard MV intent must dispatch exactly once", 1, writes)
        }
    }

    private fun artistRevisionProbe() {
        val scope = TestScope(StandardTestDispatcher())
        Dispatchers.setMain(StandardTestDispatcher(scope.testScheduler))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var reads = 0
        var writes = 0
        var revision = 7L
        val standard = context(KugouSessionNamespace.STANDARD, "735211", AuthenticatedRequestExecutor { request ->
            when (request.purpose) {
                ARTIST_FOLLOW_EXACT_READ_PURPOSE -> {
                    reads += 1
                    if (reads == 2) { entered.complete(Unit); release.await() }
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"is_follow":0}}""")
                }
                ARTIST_FOLLOW_SINGER_PURPOSE -> {
                    writes += 1
                    AuthenticatedResponse(200, """{"status":1,"error_code":0}""")
                }
                else -> error("Unexpected Artist request: ${request.purpose}")
            }
        })
        val current = { standard }
        val owner = ArtistFollowOwner.productionReadOnlyFactory(current) { revision }
            .create(ArtistFollowOwner::class.java)
        val target = requireNotNull(ArtistFollowTarget.from(ref(RemoteCatalogEntityKind.Artist, "73521")))

        owner.follow(target)
        scope.runCurrent()
        assertTrue(entered.isCompleted)
        revision += 2L // models Standard -> Lite -> Standard before the owner effect is delivered.
        release.complete(Unit)
        scope.advanceUntilIdle()

        assertEquals(0, writes)
    }

    private fun mvRevisionProbe() {
        val scope = TestScope(StandardTestDispatcher())
        Dispatchers.setMain(StandardTestDispatcher(scope.testScheduler))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var reads = 0
        var writes = 0
        var revision = 11L
        val standard = context(KugouSessionNamespace.STANDARD, "735212", AuthenticatedRequestExecutor { request ->
            when (request.purpose) {
                MV_COLLECT_READ_PURPOSE -> {
                    reads += 1
                    if (reads == 2) { entered.complete(Unit); release.await() }
                    AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":{"ver":1,"ctotal":0,"info":[]}}""")
                }
                MV_COLLECT_MUTATE_PURPOSE -> {
                    writes += 1
                    AuthenticatedResponse(200, """{"status":1}""")
                }
                else -> error("Unexpected MV request: ${request.purpose}")
            }
        })
        val current = { standard }
        val owner = MvCollectOwner.productionDebugGatedFactory(current) { revision }
            .create(MvCollectOwner::class.java)
        val target = requireNotNull(MvCollectTrustedTestFixtures.fromProviderRelation(
            ref(RemoteCatalogEntityKind.Song, "8"), ref(RemoteCatalogEntityKind.Video, "73521"),
        ))

        owner.collect(target)
        scope.runCurrent()
        assertTrue(entered.isCompleted)
        revision += 2L
        release.complete(Unit)
        scope.advanceUntilIdle()

        assertEquals(0, writes)
    }

    private fun context(namespace: KugouSessionNamespace, id: String, executor: AuthenticatedRequestExecutor) =
        AuthenticatedRequestContext(
            AccountIdentity(AccountProvider.KUGOU, id),
            SessionGeneration(1, namespace),
            AccountProvider.KUGOU,
            AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
            executor,
            namespace,
        )

    private fun ref(kind: RemoteCatalogEntityKind, id: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, kind, id)
}
