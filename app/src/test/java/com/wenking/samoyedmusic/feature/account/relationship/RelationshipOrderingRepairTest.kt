package com.wenking.samoyedmusic.feature.account.relationship

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_EXACT_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_FOLLOW_SINGER_PURPOSE
import com.wenking.samoyedmusic.feature.account.artist.ARTIST_UNFOLLOW_SINGER_PURPOSE
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowOwner
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowOwnerState
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowOperationCoordinator
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowRelationState
import com.wenking.samoyedmusic.feature.account.artist.ArtistFollowTarget
import com.wenking.samoyedmusic.feature.account.artist.KugouArtistFollowReadRepository
import com.wenking.samoyedmusic.feature.account.artist.KugouArtistFollowRepository
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_CANCEL_MUTATE_PURPOSE
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_COLLECT_MUTATE_PURPOSE
import com.wenking.samoyedmusic.feature.account.mvcollect.MV_COLLECT_READ_PURPOSE
import com.wenking.samoyedmusic.feature.account.mvcollect.KugouMvCollectReadRepository
import com.wenking.samoyedmusic.feature.account.mvcollect.KugouMvCollectWriteRepository
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectBackendProfile
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectIdentity
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectOwner
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectOwnerState
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectOperationCoordinator
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectProviderGate
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectState
import com.wenking.samoyedmusic.feature.account.mvcollect.MvCollectTrustedTestFixtures
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RelationshipOrderingRepairTest {
    @Test
    fun artistFollowThenUnfollow_supersedesOldPreBeforeMutationAdmission() =
        runArtistPreSupersession(initialRemote = false, firstFollow = true)

    @Test
    fun artistUnfollowThenFollow_supersedesOldPreBeforeMutationAdmission() =
        runArtistPreSupersession(initialRemote = true, firstFollow = false)

    @Test
    fun mvCollectThenCancel_supersedesOldPreBeforeMutationAdmission() =
        runMvPreSupersession(initialRemote = false, firstCollect = true)

    @Test
    fun mvCancelThenCollect_supersedesOldPreBeforeMutationAdmission() =
        runMvPreSupersession(initialRemote = true, firstCollect = false)

    @Test
    fun artistInFlightMutation_thenReverseIntentWaitsAndLatestIntentWins() {
        for (responseLoss in listOf(false, true)) {
            val scope = TestScope(StandardTestDispatcher())
            val mutationEntered = CompletableDeferred<Unit>()
            val releaseMutation = CompletableDeferred<Unit>()
            var remote = false
            var followWrites = 0
            var unfollowWrites = 0
            val context = standardContext(AuthenticatedRequestExecutor { request ->
                when (request.purpose) {
                    ARTIST_FOLLOW_EXACT_READ_PURPOSE -> AuthenticatedResponse(200, artistExact(remote))
                    ARTIST_FOLLOW_SINGER_PURPOSE -> {
                        followWrites += 1
                        mutationEntered.complete(Unit)
                        releaseMutation.await()
                        remote = true
                        if (responseLoss) throw java.io.IOException("synthetic response loss after commit")
                        AuthenticatedResponse(200, """{"status":1,"error_code":0}""")
                    }
                    ARTIST_UNFOLLOW_SINGER_PURPOSE -> {
                        unfollowWrites += 1
                        remote = false
                        AuthenticatedResponse(200, """{"status":1,"error_code":0}""")
                    }
                    else -> error("Unexpected Artist request")
                }
            })
            val read = KugouArtistFollowReadRepository { true }
            val owner = ArtistFollowOwner(
                readRepository = read,
                writeRepository = KugouArtistFollowRepository(read) { true },
                currentContext = { context },
                requestScope = scope,
            )
            owner.follow(artist("3520"))
            scope.runCurrent()
            assertTrue(mutationEntered.isCompleted)
            owner.unfollow(artist("3520"))
            scope.runCurrent()
            assertTrue(owner.state is ArtistFollowOwnerState.Pending)
            assertEquals(0, unfollowWrites)
            releaseMutation.complete(Unit)
            scope.advanceUntilIdle()
            assertFalse(remote)
            assertEquals(1, followWrites)
            assertEquals(1, unfollowWrites)
            assertEquals(
                ArtistFollowRelationState.NotFollowed,
                (owner.state as ArtistFollowOwnerState.Relation).state,
            )
        }
    }

    @Test
    fun mvInFlightMutation_thenReverseIntentWaitsAndLatestIntentWins() {
        for (responseLoss in listOf(false, true)) {
            val scope = TestScope(StandardTestDispatcher())
            val mutationEntered = CompletableDeferred<Unit>()
            val releaseMutation = CompletableDeferred<Unit>()
            var remote = false
            var collectWrites = 0
            var cancelWrites = 0
            val context = standardContext(AuthenticatedRequestExecutor { request ->
                when (request.purpose) {
                    MV_COLLECT_READ_PURPOSE -> AuthenticatedResponse(200, mvPage(remote, "3520"))
                    MV_COLLECT_MUTATE_PURPOSE -> {
                        collectWrites += 1
                        mutationEntered.complete(Unit)
                        releaseMutation.await()
                        remote = true
                        if (responseLoss) throw java.io.IOException("synthetic response loss after commit")
                        AuthenticatedResponse(200, """{"status":1}""")
                    }
                    MV_CANCEL_MUTATE_PURPOSE -> {
                        cancelWrites += 1
                        remote = false
                        AuthenticatedResponse(200, """{"status":1}""")
                    }
                    else -> error("Unexpected MV request")
                }
            })
            val reader = mvReader()
            val owner = MvCollectOwner(reader, mvWriter(reader), { context }, scope)
            owner.collect(mv("3520"))
            scope.runCurrent()
            assertTrue(mutationEntered.isCompleted)
            owner.cancel(mv("3520"))
            scope.runCurrent()
            assertTrue(owner.state is MvCollectOwnerState.Pending)
            assertEquals(0, cancelWrites)
            releaseMutation.complete(Unit)
            scope.advanceUntilIdle()
            assertTrue(remote)
            assertEquals(1, collectWrites)
            assertEquals(0, cancelWrites)
            if (responseLoss) assertTrue(owner.state is MvCollectOwnerState.Ambiguous) else
                assertEquals(MvCollectState.Collected, (owner.state as MvCollectOwnerState.Relation).state)
        }
    }

    @Test
    fun differentTargetsDoNotSerializeEachOther() {
        val scope = TestScope(StandardTestDispatcher())
        val firstMutationEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        var targetOne = false
        var targetTwo = false
        val context = standardContext(AuthenticatedRequestExecutor { request ->
            val id = request.body.orEmpty().substringAfter("\"singerid\":").substringBefore("}").toLong()
            when (request.purpose) {
                ARTIST_FOLLOW_EXACT_READ_PURPOSE ->
                    AuthenticatedResponse(200, artistExact(if (id == 1L) targetOne else targetTwo))
                ARTIST_FOLLOW_SINGER_PURPOSE -> {
                    if (id == 1L) {
                        firstMutationEntered.complete(Unit)
                        releaseFirst.await()
                        targetOne = true
                    } else {
                        targetTwo = true
                    }
                    AuthenticatedResponse(200, """{"status":1,"error_code":0}""")
                }
                else -> error("Unexpected Artist request")
            }
        })
        val read = KugouArtistFollowReadRepository { true }
        val owner = ArtistFollowOwner(read, KugouArtistFollowRepository(read) { true }, { context }, scope)
        owner.follow(artist("1"))
        scope.runCurrent()
        assertTrue(firstMutationEntered.isCompleted)
        owner.follow(artist("2"))
        scope.runCurrent()
        assertTrue(targetTwo)
        assertFalse(targetOne)
        releaseFirst.complete(Unit)
        scope.advanceUntilIdle()
        assertTrue(targetOne)
    }

    @Test
    fun intentValidationAndMutationAdmissionAreLinearizedForArtistAndMv() {
        val artistCoordinator = ArtistFollowOperationCoordinator()
        val artistOld = artistCoordinator.beginIntent()
        assertTrue(artistOld.isCurrentIntent())
        val artistNew = artistCoordinator.beginIntent()
        assertFalse(artistOld.tryClaimMutationAdmission { true })
        assertTrue(artistNew.isCurrentIntent())
        assertTrue(artistNew.tryClaimMutationAdmission { true })

        val mvCoordinator = MvCollectOperationCoordinator()
        val mvOld = mvCoordinator.beginIntent()
        assertTrue(mvOld.isCurrentIntent())
        val mvNew = mvCoordinator.beginIntent()
        assertFalse(mvOld.tryClaimMutationAdmission { true })
        assertTrue(mvNew.isCurrentIntent())
        assertTrue(mvNew.tryClaimMutationAdmission { true })
    }

    @Test
    fun artistFreshPreAuthDriftCannotCrossMutationAdmission() {
        for (mode in listOf("logout", "backend", "session")) {
            val scope = TestScope(StandardTestDispatcher())
            val freshEntered = CompletableDeferred<Unit>()
            val releaseFresh = CompletableDeferred<Unit>()
            var reads = 0
            var writes = 0
            val original = standardContext(AuthenticatedRequestExecutor { request ->
                when (request.purpose) {
                    ARTIST_FOLLOW_EXACT_READ_PURPOSE -> {
                        reads += 1
                        if (reads == 2) {
                            freshEntered.complete(Unit)
                            releaseFresh.await()
                        }
                        AuthenticatedResponse(200, artistExact(false))
                    }
                    ARTIST_FOLLOW_SINGER_PURPOSE -> {
                        writes += 1
                        AuthenticatedResponse(200, """{"status":1,"error_code":0}""")
                    }
                    else -> error("Unexpected Artist request")
                }
            })
            var current: AuthenticatedRequestContext? = original
            val read = KugouArtistFollowReadRepository { it === current }
            val owner = ArtistFollowOwner(
                readRepository = read,
                writeRepository = KugouArtistFollowRepository(read) { it === current },
                currentContext = { current },
                requestScope = scope,
            )

            owner.follow(artist("3520"))
            scope.runCurrent()
            assertTrue(freshEntered.isCompleted)
            current = when (mode) {
                "logout" -> null
                "backend" -> original.copy(
                    sessionGeneration = SessionGeneration(1, KugouSessionNamespace.LITE),
                    sessionNamespace = KugouSessionNamespace.LITE,
                )
                else -> original.copy(sessionGeneration = SessionGeneration(2, KugouSessionNamespace.STANDARD))
            }
            owner.refreshAuthBinding()
            releaseFresh.complete(Unit)
            scope.advanceUntilIdle()
            assertEquals(mode, 0, writes)
            assertEquals(mode, ArtistFollowOwnerState.Idle, owner.state)
        }
    }

    @Test
    fun mvFreshPreAuthDriftCannotCrossMutationAdmission() {
        for (mode in listOf("logout", "backend", "session")) {
            val scope = TestScope(StandardTestDispatcher())
            val freshEntered = CompletableDeferred<Unit>()
            val releaseFresh = CompletableDeferred<Unit>()
            var reads = 0
            var writes = 0
            val original = standardContext(AuthenticatedRequestExecutor { request ->
                when (request.purpose) {
                    MV_COLLECT_READ_PURPOSE -> {
                        reads += 1
                        if (reads == 2) {
                            freshEntered.complete(Unit)
                            releaseFresh.await()
                        }
                        AuthenticatedResponse(200, mvPage(false, "3520"))
                    }
                    MV_COLLECT_MUTATE_PURPOSE -> {
                        writes += 1
                        AuthenticatedResponse(200, """{"status":1}""")
                    }
                    else -> error("Unexpected MV request")
                }
            })
            var current: AuthenticatedRequestContext? = original
            val reader = KugouMvCollectReadRepository(
                profile = MvCollectBackendProfile.Standard1005_20489,
                gate = mvGate(),
                isContextCurrent = { it === current },
            )
            val writer = KugouMvCollectWriteRepository(
                profile = MvCollectBackendProfile.Standard1005_20489,
                gate = mvGate(),
                reader = reader,
                isContextCurrent = { it === current },
            )
            val owner = MvCollectOwner(reader, writer, { current }, scope)

            owner.collect(mv("3520"))
            scope.runCurrent()
            assertFalse(freshEntered.isCompleted)
            current = when (mode) {
                "logout" -> null
                "backend" -> original.copy(
                    sessionGeneration = SessionGeneration(1, KugouSessionNamespace.LITE),
                    sessionNamespace = KugouSessionNamespace.LITE,
                )
                else -> original.copy(sessionGeneration = SessionGeneration(2, KugouSessionNamespace.STANDARD))
            }
            owner.refreshAuthBinding()
            releaseFresh.complete(Unit)
            scope.advanceUntilIdle()
            assertEquals(mode, 1, writes)
            assertEquals(mode, MvCollectOwnerState.Idle, owner.state)
        }
    }

    @Test
    fun artistSameIntentDuringInFlightBecomesNoOpWithoutDuplicateWire() {
        val scope = TestScope(StandardTestDispatcher())
        val mutationEntered = CompletableDeferred<Unit>()
        val releaseMutation = CompletableDeferred<Unit>()
        var remote = false
        var writes = 0
        val context = standardContext(AuthenticatedRequestExecutor { request ->
            when (request.purpose) {
                ARTIST_FOLLOW_EXACT_READ_PURPOSE -> AuthenticatedResponse(200, artistExact(remote))
                ARTIST_FOLLOW_SINGER_PURPOSE -> {
                    writes += 1
                    mutationEntered.complete(Unit)
                    releaseMutation.await()
                    remote = true
                    AuthenticatedResponse(200, """{"status":1,"error_code":0}""")
                }
                else -> error("Unexpected Artist request")
            }
        })
        val read = KugouArtistFollowReadRepository { true }
        val owner = ArtistFollowOwner(read, KugouArtistFollowRepository(read) { true }, { context }, scope)
        val target = artist("3520")
        owner.follow(target)
        scope.runCurrent()
        assertTrue(mutationEntered.isCompleted)
        owner.follow(target)
        scope.runCurrent()
        assertEquals(1, writes)
        releaseMutation.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals(1, writes)
        assertTrue(remote)
        assertEquals(
            ArtistFollowRelationState.Followed,
            (owner.state as ArtistFollowOwnerState.Relation).state,
        )
    }

    @Test
    fun mvSameIntentDuringInFlightBecomesNoOpWithoutDuplicateWire() {
        val scope = TestScope(StandardTestDispatcher())
        val mutationEntered = CompletableDeferred<Unit>()
        val releaseMutation = CompletableDeferred<Unit>()
        var remote = false
        var writes = 0
        val context = standardContext(AuthenticatedRequestExecutor { request ->
            when (request.purpose) {
                MV_COLLECT_READ_PURPOSE -> AuthenticatedResponse(200, mvPage(remote, "3520"))
                MV_COLLECT_MUTATE_PURPOSE -> {
                    writes += 1
                    mutationEntered.complete(Unit)
                    releaseMutation.await()
                    remote = true
                    AuthenticatedResponse(200, """{"status":1}""")
                }
                else -> error("Unexpected MV request")
            }
        })
        val reader = mvReader()
        val owner = MvCollectOwner(reader, mvWriter(reader), { context }, scope)
        val target = mv("3520")
        owner.collect(target)
        scope.runCurrent()
        assertTrue(mutationEntered.isCompleted)
        owner.collect(target)
        scope.runCurrent()
        assertEquals(1, writes)
        releaseMutation.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals(1, writes)
        assertTrue(remote)
        assertEquals(MvCollectState.Collected, (owner.state as MvCollectOwnerState.Relation).state)
    }

    @Test
    fun cancellationReleasesAdmissionAndResolutionForArtistAndMv() {
        val scope = TestScope(StandardTestDispatcher())

        val artistCoordinator = ArtistFollowOperationCoordinator()
        val artistOld = artistCoordinator.beginIntent()
        val artistEntered = CompletableDeferred<Unit>()
        val artistJob = scope.launch {
            artistOld.resolve {
                assertTrue(artistOld.tryClaimMutationAdmission { true })
                artistEntered.complete(Unit)
                awaitCancellation()
            }
        }
        scope.runCurrent()
        assertTrue(artistEntered.isCompleted)
        val artistNew = artistCoordinator.beginIntent()
        artistJob.cancel()
        scope.runCurrent()
        var artistResolved = false
        scope.launch {
            artistNew.resolve {
                artistResolved = true
            }
        }
        scope.advanceUntilIdle()
        assertTrue(artistResolved)

        val mvCoordinator = MvCollectOperationCoordinator()
        val mvOld = mvCoordinator.beginIntent()
        val mvEntered = CompletableDeferred<Unit>()
        val mvJob = scope.launch {
            mvOld.resolve {
                assertTrue(mvOld.tryClaimMutationAdmission { true })
                mvEntered.complete(Unit)
                awaitCancellation()
            }
        }
        scope.runCurrent()
        assertTrue(mvEntered.isCompleted)
        val mvNew = mvCoordinator.beginIntent()
        mvJob.cancel()
        scope.runCurrent()
        var mvResolved = false
        scope.launch {
            mvNew.resolve {
                mvResolved = true
            }
        }
        scope.advanceUntilIdle()
        assertTrue(mvResolved)
    }

    @Test
    fun artistSelectedBackendRevocationDuringFreshPre_blocksStandardMutationWithoutOwnerRefresh() {
        val scope = TestScope(StandardTestDispatcher())
        val freshEntered = CompletableDeferred<Unit>()
        val releaseFresh = CompletableDeferred<Unit>()
        var reads = 0
        var writes = 0
        var standardSelected = true
        val standard = standardContext(AuthenticatedRequestExecutor { request ->
            when (request.purpose) {
                ARTIST_FOLLOW_EXACT_READ_PURPOSE -> {
                    reads += 1
                    if (reads == 2) {
                        freshEntered.complete(Unit)
                        releaseFresh.await()
                    }
                    AuthenticatedResponse(200, artistExact(false))
                }
                ARTIST_FOLLOW_SINGER_PURPOSE -> {
                    writes += 1
                    AuthenticatedResponse(200, """{"status":1,"error_code":0}""")
                }
                else -> error("Unexpected Artist request")
            }
        })
        val current = { standard.takeIf { standardSelected } }
        val read = KugouArtistFollowReadRepository { candidate -> candidate === current() }
        val owner = ArtistFollowOwner(
            read,
            KugouArtistFollowRepository(read) { candidate -> candidate === current() },
            current,
            scope,
        )

        owner.follow(artist("3520"))
        scope.runCurrent()
        assertTrue(freshEntered.isCompleted)
        standardSelected = false
        releaseFresh.complete(Unit)
        scope.advanceUntilIdle()

        assertEquals(0, writes)
    }

    @Test
    fun mvSelectedBackendRevocationDuringFreshPre_blocksStandardMutationWithoutOwnerRefresh() {
        val scope = TestScope(StandardTestDispatcher())
        val freshEntered = CompletableDeferred<Unit>()
        val releaseFresh = CompletableDeferred<Unit>()
        var reads = 0
        var writes = 0
        var standardSelected = true
        val standard = standardContext(AuthenticatedRequestExecutor { request ->
            when (request.purpose) {
                MV_COLLECT_READ_PURPOSE -> {
                    reads += 1
                    if (reads == 2) {
                        freshEntered.complete(Unit)
                        releaseFresh.await()
                    }
                    AuthenticatedResponse(200, mvPage(false, "3520"))
                }
                MV_COLLECT_MUTATE_PURPOSE -> {
                    writes += 1
                    AuthenticatedResponse(200, """{"status":1}""")
                }
                else -> error("Unexpected MV request")
            }
        })
        val current = { standard.takeIf { standardSelected } }
        val reader = KugouMvCollectReadRepository(
            profile = MvCollectBackendProfile.Standard1005_20489,
            gate = mvGate(),
            isContextCurrent = { candidate -> candidate === current() },
        )
        val writer = KugouMvCollectWriteRepository(
            profile = MvCollectBackendProfile.Standard1005_20489,
            gate = mvGate(),
            reader = reader,
            isContextCurrent = { candidate -> candidate === current() },
        )
        val owner = MvCollectOwner(reader, writer, current, scope)

        owner.collect(mv("3520"))
        scope.runCurrent()
        assertFalse(freshEntered.isCompleted)
        standardSelected = false
        releaseFresh.complete(Unit)
        scope.advanceUntilIdle()

        assertEquals(1, writes)
    }

    private fun runArtistPreSupersession(initialRemote: Boolean, firstFollow: Boolean) {
        val scope = TestScope(StandardTestDispatcher())
        val firstPre = CompletableDeferred<Unit>()
        var reads = 0
        var remote = initialRemote
        var firstDirectionWrites = 0
        val context = standardContext(AuthenticatedRequestExecutor { request ->
            when (request.purpose) {
                ARTIST_FOLLOW_EXACT_READ_PURPOSE -> {
                    reads += 1
                    if (reads == 1) firstPre.await()
                    AuthenticatedResponse(200, artistExact(remote))
                }
                ARTIST_FOLLOW_SINGER_PURPOSE -> {
                    if (firstFollow) firstDirectionWrites += 1
                    remote = true
                    AuthenticatedResponse(200, """{"status":1,"error_code":0}""")
                }
                ARTIST_UNFOLLOW_SINGER_PURPOSE -> {
                    if (!firstFollow) firstDirectionWrites += 1
                    remote = false
                    AuthenticatedResponse(200, """{"status":1,"error_code":0}""")
                }
                else -> error("Unexpected Artist request")
            }
        })
        val read = KugouArtistFollowReadRepository { true }
        val owner = ArtistFollowOwner(read, KugouArtistFollowRepository(read) { true }, { context }, scope)
        if (firstFollow) owner.follow(artist("3520")) else owner.unfollow(artist("3520"))
        scope.runCurrent()
        if (firstFollow) owner.unfollow(artist("3520")) else owner.follow(artist("3520"))
        scope.runCurrent()
        firstPre.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals(0, firstDirectionWrites)
        assertEquals(!firstFollow, remote)
    }

    private fun runMvPreSupersession(initialRemote: Boolean, firstCollect: Boolean) {
        val scope = TestScope(StandardTestDispatcher())
        val firstPre = CompletableDeferred<Unit>()
        var reads = 0
        var remote = initialRemote
        var firstDirectionWrites = 0
        val context = standardContext(AuthenticatedRequestExecutor { request ->
            when (request.purpose) {
                MV_COLLECT_READ_PURPOSE -> {
                    reads += 1
                    if (reads == 1) firstPre.await()
                    AuthenticatedResponse(200, mvPage(remote, "3520"))
                }
                MV_COLLECT_MUTATE_PURPOSE -> {
                    if (firstCollect) firstDirectionWrites += 1
                    remote = true
                    AuthenticatedResponse(200, """{"status":1}""")
                }
                MV_CANCEL_MUTATE_PURPOSE -> {
                    if (!firstCollect) firstDirectionWrites += 1
                    remote = false
                    AuthenticatedResponse(200, """{"status":1}""")
                }
                else -> error("Unexpected MV request")
            }
        })
        val reader = mvReader()
        val owner = MvCollectOwner(reader, mvWriter(reader), { context }, scope)
        if (firstCollect) owner.collect(mv("3520")) else owner.cancel(mv("3520"))
        scope.runCurrent()
        if (firstCollect) owner.cancel(mv("3520")) else owner.collect(mv("3520"))
        scope.runCurrent()
        firstPre.complete(Unit)
        scope.advanceUntilIdle()
        assertEquals(1, firstDirectionWrites)
        assertEquals(!firstCollect, remote)
    }

    private fun artist(id: String): ArtistFollowTarget = requireNotNull(
        ArtistFollowTarget.from(RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Artist, id)),
    )

    private fun mv(id: String): MvCollectIdentity {
        val song = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, "7")
        val video = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, id)
        return requireNotNull(MvCollectTrustedTestFixtures.fromProviderRelation(song, video))
    }

    private fun mvReader() = KugouMvCollectReadRepository(
        profile = MvCollectBackendProfile.Standard1005_20489,
        gate = mvGate(),
        isContextCurrent = { true },
    )

    private fun mvWriter(reader: KugouMvCollectReadRepository) = KugouMvCollectWriteRepository(
        profile = MvCollectBackendProfile.Standard1005_20489,
        gate = mvGate(),
        reader = reader,
        isContextCurrent = { true },
    )

    private fun mvGate() = MvCollectProviderGate(
        readAccepted = setOf(MvCollectBackendProfile.Standard1005_20489),
        collectAccepted = setOf(MvCollectBackendProfile.Standard1005_20489),
        cancelAccepted = setOf(MvCollectBackendProfile.Standard1005_20489),
    )

    private fun standardContext(executor: AuthenticatedRequestExecutor) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        sessionGeneration = SessionGeneration(1, KugouSessionNamespace.STANDARD),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = executor,
        sessionNamespace = KugouSessionNamespace.STANDARD,
    )

    private fun artistExact(followed: Boolean) =
        """{"status":1,"error_code":0,"data":{"is_follow":${if (followed) 1 else 0}}}"""

    private fun mvPage(collected: Boolean, id: String): String =
        if (collected) {
            """{"status":1,"error_code":0,"data":{"ver":1,"ctotal":1,"info":[{"video_id":$id,"is_short":0,"provider":"P","video_name":"MV"}]}}"""
        } else {
            """{"status":1,"error_code":0,"data":{"ver":1,"ctotal":0,"info":[]}}"""
        }
}
