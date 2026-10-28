package com.wenking.samoyedmusic.feature.profile.provider

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileStateOwnerTest {
    @Test fun loggedOutAndLoadingToContentAreTruthful() = runBlocking {
        var current: AuthenticatedRequestContext? = null
        val pending = CompletableDeferred<ProfileResult>()
        val owner = owner({ current }, ProfileRepository { pending.await() })
        assertEquals(ProfileState.LoggedOut, owner.state)
        owner.refresh()
        assertEquals(ProfileState.LoggedOut, owner.state)
        current = KugouProfileRepositoryTest.context { error("unused") }
        owner.refresh()
        assertEquals(
            ProfileState.Loading(
                KugouProfileRepositoryTest.identity,
                requireNotNull(current).sessionGeneration,
            ),
            owner.state,
        )
        pending.complete(ProfileResult.Success(snapshot("N")))
        yield()
        assertEquals("N", (owner.state as ProfileState.Content).snapshot.nickname)
    }

    @Test fun duplicateSameAuthorityRefreshIsSuppressedWhileRequestIsInFlight() = runBlocking {
        val current = KugouProfileRepositoryTest.context { error("unused") }
        val first = CompletableDeferred<ProfileResult>()
        var calls = 0
        val owner = owner({ current }, ProfileRepository { calls++; first.await() })
        owner.refresh()
        yield()
        owner.refresh()
        yield()
        assertEquals(1, calls)
        first.complete(ProfileResult.Success(snapshot("new")))
        yield()
        assertEquals("new", (owner.state as ProfileState.Content).snapshot.nickname)
    }

    @Test fun b08_recreationRefreshRetainsContentThenUpdatesForSameAuthority() = runBlocking {
        val current = KugouProfileRepositoryTest.context { error("unused") }
        val refresh = CompletableDeferred<ProfileResult>()
        var calls = 0
        val owner = owner(
            { current },
            ProfileRepository {
                if (++calls == 1) ProfileResult.Success(snapshot("old")) else refresh.await()
            },
        )

        owner.refresh()
        yield()
        owner.refresh()
        val refreshing = owner.state as ProfileState.Content
        assertEquals("old", refreshing.snapshot.nickname)
        assertTrue(refreshing.isRefreshing)

        refresh.complete(ProfileResult.Success(snapshot("new")))
        yield()
        val updated = owner.state as ProfileState.Content
        assertEquals("new", updated.snapshot.nickname)
        assertTrue(!updated.isRefreshing)
    }

    @Test fun bF04_riskFailureHidesCachedPrivateProfileWhileTransportRetainsIt() = runBlocking {
        val current = KugouProfileRepositoryTest.context { error("unused") }
        for (terminal in listOf(ProfileFailure.SessionExpired, ProfileFailure.RiskVerificationRequired("risk"))) {
            var calls = 0
            val owner = owner(
                { current },
                ProfileRepository {
                    if (++calls == 1) ProfileResult.Success(snapshot("private"))
                    else ProfileResult.Failure(terminal)
                },
            )
            owner.refresh()
            yield()
            assertTrue(owner.state is ProfileState.Content)
            owner.refresh()
            yield()
            assertEquals(ProfileState.LoggedOut, owner.state)
        }
    }

    @Test fun sameAuthorityRefreshFailureRetainsContentAndReportsNonblockingError() = runBlocking {
        val current = KugouProfileRepositoryTest.context { error("unused") }
        var calls = 0
        val owner = owner(
            { current },
            ProfileRepository {
                if (++calls == 1) ProfileResult.Success(snapshot("old"))
                else ProfileResult.Failure(ProfileFailure.Network)
            },
        )

        owner.refresh()
        yield()
        owner.refresh()
        yield()

        val retained = owner.state as ProfileState.Content
        assertEquals("old", retained.snapshot.nickname)
        assertEquals(ProfileFailure.Network, retained.refreshFailure)
    }

    @Test fun b11_newAuthorityOrUnavailableAuthHidesRetainedPrivateProfileImmediately() = runBlocking {
        var current: AuthenticatedRequestContext? = KugouProfileRepositoryTest.context { error("unused") }
        val owner = owner({ current }, ProfileRepository { ProfileResult.Success(snapshot("old")) })
        owner.refresh()
        yield()
        assertTrue(owner.state is ProfileState.Content)

        current = requireNotNull(current).copy(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "20000"),
            sessionGeneration = SessionGeneration(8),
        )
        owner.refresh()
        assertTrue(owner.state is ProfileState.Loading)

        current = null
        owner.refresh()
        assertEquals(ProfileState.LoggedOut, owner.state)
    }

    @Test fun changedAccountIdentityDiscardsOldContentAndError() = runBlocking {
        var current = KugouProfileRepositoryTest.context { error("unused") }
        val pending = CompletableDeferred<ProfileResult>()
        val owner = owner({ current }, ProfileRepository { pending.await() })
        owner.refresh()
        yield()
        current = current.copy(accountIdentity = AccountIdentity(AccountProvider.KUGOU, "20000"))
        pending.complete(ProfileResult.Success(snapshot("old")))
        yield()
        assertTrue(owner.state !is ProfileState.Content)
        assertTrue(owner.state !is ProfileState.Error)
    }

    @Test fun changedSessionGenerationDiscardsOldError() = runBlocking {
        var current = KugouProfileRepositoryTest.context { error("unused") }
        val pending = CompletableDeferred<ProfileResult>()
        val owner = owner({ current }, ProfileRepository { pending.await() })
        owner.refresh()
        yield()
        current = current.copy(sessionGeneration = SessionGeneration(2))
        pending.complete(ProfileResult.Failure(ProfileFailure.InvalidResponse))
        yield()
        assertTrue(owner.state !is ProfileState.Error)
        assertTrue(owner.state !is ProfileState.Content)
    }

    @Test fun logoutInvalidatesPendingLoadAndClearsOldContent() = runBlocking {
        var current: AuthenticatedRequestContext? = KugouProfileRepositoryTest.context { error("unused") }
        val pending = CompletableDeferred<ProfileResult>()
        val owner = owner({ current }, ProfileRepository { pending.await() })
        owner.refresh()
        yield()
        current = null
        owner.refresh()
        pending.complete(ProfileResult.Success(snapshot("old")))
        yield()
        assertEquals(ProfileState.LoggedOut, owner.state)
    }

    private fun CoroutineScope.owner(
        context: () -> AuthenticatedRequestContext?,
        repository: ProfileRepository,
    ) = ProfileStateOwner(repository, context, this)

    private fun snapshot(nickname: String) = ProfileProviderSnapshot(
        accountIdentity = KugouProfileRepositoryTest.identity,
        nickname = nickname,
    )
}
