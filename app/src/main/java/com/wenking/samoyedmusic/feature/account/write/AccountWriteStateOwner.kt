package com.wenking.samoyedmusic.feature.account.write

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.MutationAdmission
import com.wenking.samoyedmusic.feature.account.auth.MutationAuthorityEpoch
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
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
    private val onReconciledSuccess: (AccountWritePublishedResult) -> Unit = {},
    private val onUnverifiedCreate: () -> Unit = {},
    private val currentBackendAuthorityRevision: () -> Long = { 0L },
) : ViewModel() {
    private val operationGeneration = AtomicLong(0L)
    private val mutationAuthority = MutationAuthorityEpoch(currentBackendAuthorityRevision)
    private var boundIdentity: AccountIdentity? = null
    private var boundSession: SessionGeneration? = null
    private var boundNamespace: KugouSessionNamespace? = null
    private var boundBackendAuthorityRevision: Long? = null

    var state: AccountWriteState by mutableStateOf(AccountWriteState.Idle)
        private set

    fun refreshAuthBinding() {
        val context = currentContext()
        val backendAuthorityRevision = currentBackendAuthorityRevision()
        if (
            context?.accountIdentity == boundIdentity &&
            context?.sessionGeneration == boundSession &&
            context?.sessionNamespace == boundNamespace &&
            backendAuthorityRevision == boundBackendAuthorityRevision
        ) {
            return
        }
        mutationAuthority.advance()
        operationGeneration.incrementAndGet()
        boundIdentity = context?.accountIdentity
        boundSession = context?.sessionGeneration
        boundNamespace = context?.sessionNamespace
        boundBackendAuthorityRevision = backendAuthorityRevision
        state = AccountWriteState.Idle
    }

    fun favoriteSong(context: AuthenticatedRequestContext, song: AccountWriteSong) =
        launchSingle(context, metricOperation = "song_collect") { repository.favoriteSong(context, song) }

    fun unfavoriteSong(context: AuthenticatedRequestContext, song: RemoteCatalogRef) =
        launchSingle(context, metricOperation = "song_uncollect") { repository.unfavoriteSong(context, song) }

    fun collectAlbum(context: AuthenticatedRequestContext, command: CollectAlbumCommand) =
        launchSingle(context, metricOperation = "album_collect") { admission ->
            repository.collectAlbum(context, command, admission)
        }

    fun collectLiteAlbum(
        context: AuthenticatedRequestContext,
        candidate: com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumSource2Candidate,
    ) = launchSingle(context, metricOperation = "lite_album_collect") { admission ->
        repository.collectLiteAlbum(context, candidate, admission)
    }

    fun uncollectAlbum(
        context: AuthenticatedRequestContext,
        canonicalAlbum: RemoteCatalogRef,
        membershipListId: String,
    ) = launchSingle(context, metricOperation = "album_uncollect") { admission ->
        repository.uncollectAlbum(context, canonicalAlbum, membershipListId, admission)
    }

    fun createPlaylist(context: AuthenticatedRequestContext, command: CreatePlaylistCommand) =
        launchSingle(context, refreshIfCreateUnverified = true) {
            repository.createPlaylist(context, command)
        }

    fun renameOwnedPlaylist(context: AuthenticatedRequestContext, command: RenameOwnedPlaylistCommand) =
        launchSingle(context) { mutationAdmission ->
            repository.renameOwnedPlaylist(context, command, mutationAdmission)
        }

    fun deletePlaylist(context: AuthenticatedRequestContext, providerListId: String) =
        launchSingle(context) { repository.deletePlaylist(context, providerListId) }

    /**
     * One existing single-target operation per exact owned membership. No batch Provider API.
     * Stop after an ambiguous result to avoid further remote side effects under uncertainty.
     */
    fun deleteOwnedPlaylists(context: AuthenticatedRequestContext, providerListIds: List<String>) =
        launchMulti(context) {
            val results = mutableListOf<AccountWriteTargetResult>()
            for (id in providerListIds.distinct()) {
                if (!isCurrentAuthority(context)) {
                    results += AccountWriteTargetResult(id, AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession))
                    break
                }
                val outcome = repository.deletePlaylist(context, id)
                results += AccountWriteTargetResult(id, outcome)
                if (outcome == AccountWriteOutcome.Ambiguous || outcome == AccountWriteOutcome.AmbiguousCreateOutcome) break
            }
            AccountWriteMultiTargetResult(results)
        }

    fun savePlaylist(context: AuthenticatedRequestContext, command: SavePlaylistCommand) =
        launchSingle(context, metricOperation = "playlist_save") { repository.savePlaylist(context, command) }

    fun unsavePlaylist(context: AuthenticatedRequestContext, canonicalPlaylist: RemoteCatalogRef) =
        launchSingle(context, metricOperation = "playlist_unsave") { repository.unsavePlaylist(context, canonicalPlaylist) }

    fun unsavePlaylist(
        context: AuthenticatedRequestContext,
        canonicalPlaylist: RemoteCatalogRef,
        liteSourceIdentity: LitePlaylistSourceIdentity,
    ) = launchSingle(context, metricOperation = "lite_playlist_unsave") {
        repository.unsavePlaylist(context, canonicalPlaylist, liteSourceIdentity)
    }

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
        refreshIfCreateUnverified: Boolean = false,
        metricOperation: String = "account_write",
        operation: suspend (MutationAdmission) -> AccountWriteOutcome,
    ) {
        val generation = beginOperation(context) ?: return
        val startMs = FavoriteLatencyLog.nowMs()
        FavoriteLatencyLog.emit { "T0 kind=$metricOperation backend=${context.sessionNamespace} seq=$generation" }
        val mutationAdmission = mutationAuthority.capture {
            operationGeneration.get() == generation && isCurrentAuthority(context)
        }
        (requestScope ?: viewModelScope).launch {
            if (!isCurrentAuthority(context)) {
                rejectStaleAdmission(generation)
                return@launch
            }
            val outcome = try {
                operation(mutationAdmission)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure)
            }
            if (!mayPublish(generation, context)) return@launch
            publish(AccountWritePublishedResult.Single(outcome))
            FavoriteLatencyLog.emit {
                "T5 kind=$metricOperation backend=${context.sessionNamespace} seq=$generation elapsedMs=${FavoriteLatencyLog.nowMs() - startMs} outcome=${outcome.javaClass.simpleName}"
            }
            // A V5 Create can take effect remotely without returning a trusted listid.
            // Refresh Root only, without replaying Create or claiming success by title.
            if (refreshIfCreateUnverified &&
                outcome == AccountWriteOutcome.AmbiguousCreateOutcome
            ) onUnverifiedCreate()
        }
    }

    private fun launchMulti(
        context: AuthenticatedRequestContext,
        operation: suspend () -> AccountWriteMultiTargetResult,
    ) {
        val generation = beginOperation(context) ?: return
        (requestScope ?: viewModelScope).launch {
            if (!isCurrentAuthority(context)) {
                rejectStaleAdmission(generation)
                return@launch
            }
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

    private fun beginOperation(captured: AuthenticatedRequestContext): Long? {
        val current = currentContext() ?: return null
        if (!sameAuthority(current, captured)) return null
        val generation = operationGeneration.incrementAndGet()
        boundIdentity = current.accountIdentity
        boundSession = current.sessionGeneration
        boundNamespace = current.sessionNamespace
        boundBackendAuthorityRevision = currentBackendAuthorityRevision()
        state = AccountWriteState.Pending(generation)
        return generation
    }

    private fun mayPublish(generation: Long, captured: AuthenticatedRequestContext): Boolean {
        if (operationGeneration.get() != generation) return false
        return isCurrentAuthority(captured)
    }

    private fun isCurrentAuthority(captured: AuthenticatedRequestContext): Boolean {
        val current = currentContext() ?: return false
        return sameAuthority(current, captured)
    }

    private fun sameAuthority(
        current: AuthenticatedRequestContext,
        captured: AuthenticatedRequestContext,
    ): Boolean = current.accountIdentity == captured.accountIdentity &&
        current.sessionGeneration == captured.sessionGeneration &&
        current.sessionNamespace == captured.sessionNamespace

    private fun rejectStaleAdmission(generation: Long) {
        if (operationGeneration.get() != generation) return
        refreshAuthBinding()
    }

    private fun publish(result: AccountWritePublishedResult) {
        val classification = result.classification()
        state = when (classification) {
            ResultClassification.Succeeded -> AccountWriteState.Succeeded(result)
            ResultClassification.Partial -> AccountWriteState.Partial(result)
            ResultClassification.Failed -> AccountWriteState.Failed(result)
            ResultClassification.Ambiguous -> AccountWriteState.Ambiguous(result)
        }
        if (result.hasConfirmedReconciliationEvidence()) {
            onReconciledSuccess(result)
        }
    }

    companion object {
        fun productionFactory(
            currentContext: () -> AuthenticatedRequestContext?,
            onReconciledSuccess: (AccountWritePublishedResult) -> Unit = {},
            onUnverifiedCreate: () -> Unit = {},
            currentBackendAuthorityRevision: () -> Long = { 0L },
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(AccountWriteStateOwner::class.java))
                return AccountWriteStateOwner(
                    currentContext = currentContext,
                    onReconciledSuccess = onReconciledSuccess,
                    onUnverifiedCreate = onUnverifiedCreate,
                    currentBackendAuthorityRevision = currentBackendAuthorityRevision,
                ) as T
            }
        }
    }
}

private enum class ResultClassification { Succeeded, Partial, Failed, Ambiguous }

private fun AccountWriteOutcome.hasConfirmedReconciliationEvidence(): Boolean = when (this) {
    AccountWriteOutcome.NoOpAlreadySatisfied,
    is AccountWriteOutcome.Succeeded,
    is AccountWriteOutcome.Partial,
    -> true
    is AccountWriteOutcome.Failed,
    AccountWriteOutcome.Ambiguous,
    AccountWriteOutcome.AmbiguousCreateOutcome,
    -> false
}

private fun AccountWritePublishedResult.hasConfirmedReconciliationEvidence(): Boolean = when (this) {
    is AccountWritePublishedResult.Single -> outcome.hasConfirmedReconciliationEvidence()
    is AccountWritePublishedResult.Multi -> result.targets.any { it.outcome.hasConfirmedReconciliationEvidence() }
}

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
