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

    @Test fun staleLocalRequestCannotReplaceNewerContentOrError() = runBlocking {
        val current = KugouProfileRepositoryTest.context { error("unused") }
        val first = CompletableDeferred<ProfileResult>()
        val second = CompletableDeferred<ProfileResult>()
        var calls = 0
        val owner = owner({ current }, ProfileRepository { if (++calls == 1) first.await() else second.await() })
        owner.refresh()
        yield()
        owner.refresh()
        yield()
        second.complete(ProfileResult.Success(snapshot("new")))
        yield()
        first.complete(ProfileResult.Failure(ProfileFailure.InvalidResponse))
        yield()
        assertEquals("new", (owner.state as ProfileState.Content).snapshot.nickname)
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
