package com.wenking.samoyedmusic.feature.account.write

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.account.library.remote.ACCOUNT_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.write.remote.ACCOUNT_WRITE_RENAME_PLAYLIST_PURPOSE
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class R2RenameAuthorityRevocationRegressionTest {
    @After fun resetMainDispatcher() { Dispatchers.resetMain() }

    @Test fun suspendedRenamePreThenLiteMustDispatchNoOldStandardRename() = runRenameRevocation(false)
    @Test fun suspendedRenamePreThenLiteThenStandardMustNotReviveOldRename() = runRenameRevocation(true)
    @Test fun suspendedRenamePreThenAccountChangeDispatchesNoOldRename() = runIdentityRevocation(changeSession = false)
    @Test fun suspendedRenamePreThenSessionChangeDispatchesNoOldRename() = runIdentityRevocation(changeSession = true)

    private fun runRenameRevocation(returnToStandard: Boolean) {
        val scope = TestScope(StandardTestDispatcher())
        Dispatchers.setMain(StandardTestDispatcher(scope.testScheduler))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var reads = 0
        var writes = 0
        var remoteName = "Name A"
        val standard = context(KugouSessionNamespace.STANDARD, "42", AuthenticatedRequestExecutor { request ->
            when (request.purpose) {
                ACCOUNT_READ_PURPOSE -> {
                    reads += 1
                    if (reads == 1) { entered.complete(Unit); release.await() }
                    root(remoteName, if (writes == 0) 43 else 44)
                }
                ACCOUNT_WRITE_RENAME_PLAYLIST_PURPOSE -> {
                    writes += 1
                    remoteName = "Name B"
                    AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":1}}}""")
                }
                else -> error("Unexpected operation ${request.purpose}")
            }
        })
        val lite = context(KugouSessionNamespace.LITE, "84", AuthenticatedRequestExecutor { error("No Lite request") })
        var backend = KugouBackend.STANDARD
        val current = { accountPrivateAuthorityOrNull(backend, if (backend == KugouBackend.STANDARD) standard else lite) }
        val owner = AccountWriteStateOwner.productionFactory(current).create(AccountWriteStateOwner::class.java)

        owner.renameOwnedPlaylist(standard, RenameOwnedPlaylistCommand("3003", "Name B"))
        scope.runCurrent()
        assertTrue(entered.isCompleted)
        backend = KugouBackend.LITE
        owner.refreshAuthBinding()
        assertEquals(AccountWriteState.Idle, owner.state)
        if (returnToStandard) {
            backend = KugouBackend.STANDARD
            owner.refreshAuthBinding()
            assertEquals(AccountWriteState.Idle, owner.state)
        }
        release.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals("revoked Rename intent must not dispatch", 0, writes)
        assertEquals(AccountWriteState.Idle, owner.state)
        if (returnToStandard) {
            owner.renameOwnedPlaylist(standard, RenameOwnedPlaylistCommand("3003", "Name B"))
            scope.advanceUntilIdle()
            assertEquals("fresh Standard Rename intent must dispatch exactly once", 1, writes)
        }
    }

    private fun runIdentityRevocation(changeSession: Boolean) {
        val scope = TestScope(StandardTestDispatcher())
        Dispatchers.setMain(StandardTestDispatcher(scope.testScheduler))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var writes = 0
        val original = context(KugouSessionNamespace.STANDARD, "42", AuthenticatedRequestExecutor { request ->
            when (request.purpose) {
                ACCOUNT_READ_PURPOSE -> {
                    entered.complete(Unit)
                    release.await()
                    root("Name A", 43)
                }
                ACCOUNT_WRITE_RENAME_PLAYLIST_PURPOSE -> {
                    writes += 1
                    AuthenticatedResponse(200, """{"status":1,"data":{"info":{"code":1}}}""")
                }
                else -> error("Unexpected operation ${request.purpose}")
            }
        })
        var currentContext = original
        val owner = AccountWriteStateOwner.productionFactory(currentContext = { currentContext })
            .create(AccountWriteStateOwner::class.java)

        owner.renameOwnedPlaylist(original, RenameOwnedPlaylistCommand("3003", "Name B"))
        scope.runCurrent()
        assertTrue(entered.isCompleted)
        currentContext = if (changeSession) {
            original.copy(sessionGeneration = SessionGeneration(8, KugouSessionNamespace.STANDARD))
        } else {
            original.copy(accountIdentity = AccountIdentity(AccountProvider.KUGOU, "43"))
        }
        owner.refreshAuthBinding()
        release.complete(Unit)
        scope.advanceUntilIdle()

        assertEquals(0, writes)
        assertEquals(AccountWriteState.Idle, owner.state)
    }

    private fun context(namespace: KugouSessionNamespace, id: String, executor: AuthenticatedRequestExecutor) =
        AuthenticatedRequestContext(
            AccountIdentity(AccountProvider.KUGOU, id),
            SessionGeneration(7, namespace),
            AccountProvider.KUGOU,
            AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
            executor,
            namespace,
        )

    private fun root(name: String, version: Int) = AuthenticatedResponse(
        200,
        """{"status":1,"error_code":0,"data":{"userid":"42","list_count":1,"collect_count":0,"album_count":0,"total_ver":${version},"phone_flag":0,"provider_playlist_array":[{"listid":"3003","global_collection_id":"global-3003","name":"${name}","intro":"  keep whitespace  ","pic":"https://example.invalid/cover.jpg","count":5,"type":0,"list_create_userid":"42","list_create_username":"Owner","list_create_listid":"3003","list_create_gid":"creator-gid","list_ver":4,"is_pri":1,"is_publish":0,"is_def":0,"tags":"经典,流行","create_time":123,"update_time":456,"sort":7,"source":1}]}}""",
    )
}
