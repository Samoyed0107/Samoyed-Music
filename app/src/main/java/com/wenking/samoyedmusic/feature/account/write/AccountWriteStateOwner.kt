package com.wenking.samoyedmusic.feature.account.write

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.write.remote.KugouAccountWriteRepository
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

sealed interface AccountWritePublishedResult {
    data class Single(val outcome: AccountWriteOutcome) : AccountWritePublishedResult
    data class Multi(val result: AccountWriteMultiTargetResult) : AccountWritePublishedResult
}

sealed interface AccountWriteState {
    data object Idle : AccountWriteState
    data class Pending(val operationGeneration: Long) : AccountWriteState
    data class Succeeded(val result: AccountWritePublishedResult) : AccountWriteState
    data class Partial(val result: AccountWritePublishedResult) : AccountWriteState
    data class Failed(val result: AccountWritePublishedResult) : AccountWriteState
    data class Ambiguous(val result: AccountWritePublishedResult) : AccountWriteState
}

@Stable
class AccountWriteStateOwner(
    private val repository: AccountWriteRepository = KugouAccountWriteRepository(),
    private val currentContext: () -> AuthenticatedRequestContext?,
    private val requestScope: CoroutineScope? = null,
) : ViewModel() {
    private val operationGeneration = AtomicLong(0L)

    var state: AccountWriteState by mutableStateOf(AccountWriteState.Idle)
        private set

    fun favoriteSong(context: AuthenticatedRequestContext, song: AccountWriteSong) =
        launchSingle(context) { repository.favoriteSong(context, song) }

    fun unfavoriteSong(context: AuthenticatedRequestContext, song: RemoteCatalogRef) =
        launchSingle(context) { repository.unfavoriteSong(context, song) }

    fun createPlaylist(context: AuthenticatedRequestContext, command: CreatePlaylistCommand) =
        launchSingle(context) { repository.createPlaylist(context, command) }

    fun deletePlaylist(context: AuthenticatedRequestContext, providerListId: String) =
        launchSingle(context) { repository.deletePlaylist(context, providerListId) }

    fun savePlaylist(context: AuthenticatedRequestContext, command: SavePlaylistCommand) =
        launchSingle(context) { repository.savePlaylist(context, command) }

    fun unsavePlaylist(context: AuthenticatedRequestContext, canonicalPlaylist: RemoteCatalogRef) =
        launchSingle(context) { repository.unsavePlaylist(context, canonicalPlaylist) }

    fun addTracksToOwnedPlaylists(
        context: AuthenticatedRequestContext,
        destinationProviderListIds: List<String>,
        songs: List<AccountWriteSong>,
    ) = launchMulti(context) {
        repository.addTracksToOwnedPlaylists(context, destinationProviderListIds, songs)
    }

    fun removeTracksFromOwnedPlaylists(
        context: AuthenticatedRequestContext,
        destinationProviderListIds: List<String>,
        songs: List<RemoteCatalogRef>,
    ) = launchMulti(context) {
        repository.removeTracksFromOwnedPlaylists(context, destinationProviderListIds, songs)
    }

    private fun launchSingle(
        context: AuthenticatedRequestContext,
        operation: suspend () -> AccountWriteOutcome,
    ) {
        val generation = beginOperation()
        (requestScope ?: viewModelScope).launch {
            val outcome = try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure)
            }
            if (!mayPublish(generation, context)) return@launch
            publish(AccountWritePublishedResult.Single(outcome))
        }
    }

    private fun launchMulti(
        context: AuthenticatedRequestContext,
        operation: suspend () -> AccountWriteMultiTargetResult,
    ) {
        val generation = beginOperation()
        (requestScope ?: viewModelScope).launch {
            val result = try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!mayPublish(generation, context)) return@launch
                publish(
                    AccountWritePublishedResult.Single(
                        AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure),
                    ),
                )
                return@launch
            }
            if (!mayPublish(generation, context)) return@launch
            publish(AccountWritePublishedResult.Multi(result))
        }
    }

    private fun beginOperation(): Long {
        val generation = operationGeneration.incrementAndGet()
        state = AccountWriteState.Pending(generation)
        return generation
    }

    private fun mayPublish(generation: Long, captured: AuthenticatedRequestContext): Boolean {
        if (operationGeneration.get() != generation) return false
        val current = currentContext() ?: return false
        return current.accountIdentity == captured.accountIdentity &&
            current.sessionGeneration == captured.sessionGeneration
    }

    private fun publish(result: AccountWritePublishedResult) {
        state = when (result.classification()) {
            ResultClassification.Succeeded -> AccountWriteState.Succeeded(result)
            ResultClassification.Partial -> AccountWriteState.Partial(result)
            ResultClassification.Failed -> AccountWriteState.Failed(result)
            ResultClassification.Ambiguous -> AccountWriteState.Ambiguous(result)
        }
    }
}

private enum class ResultClassification { Succeeded, Partial, Failed, Ambiguous }

private fun AccountWritePublishedResult.classification(): ResultClassification = when (this) {
    is AccountWritePublishedResult.Single -> when (outcome) {
        AccountWriteOutcome.NoOpAlreadySatisfied,
        is AccountWriteOutcome.Succeeded -> ResultClassification.Succeeded
        is AccountWriteOutcome.Partial -> ResultClassification.Partial
        is AccountWriteOutcome.Failed -> ResultClassification.Failed
        AccountWriteOutcome.Ambiguous,
        AccountWriteOutcome.AmbiguousCreateOutcome -> ResultClassification.Ambiguous
    }
    is AccountWritePublishedResult.Multi -> {
        val outcomes = result.targets.map { it.outcome }
        when {
            outcomes.any { it == AccountWriteOutcome.Ambiguous || it == AccountWriteOutcome.AmbiguousCreateOutcome } -> ResultClassification.Ambiguous
            outcomes.any { it is AccountWriteOutcome.Partial } -> ResultClassification.Partial
            outcomes.all { it is AccountWriteOutcome.Failed } -> ResultClassification.Failed
            outcomes.any { it is AccountWriteOutcome.Failed } -> ResultClassification.Partial
            else -> ResultClassification.Succeeded
        }
    }
}
