package com.wenking.samoyedmusic.feature.account.write

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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

data class AccountWriteOperationScope(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val namespace: KugouSessionNamespace,
    val operationGeneration: Long,
    val operationKind: String,
    val targetKey: String? = null,
)

sealed interface AccountWriteState {
    data object Idle : AccountWriteState
    data class Pending(
        val operationGeneration: Long,
        val operationScope: AccountWriteOperationScope? = null,
    ) : AccountWriteState
    data class Succeeded(
        val result: AccountWritePublishedResult,
        val operationScope: AccountWriteOperationScope? = null,
    ) : AccountWriteState
    data class Partial(
        val result: AccountWritePublishedResult,
        val operationScope: AccountWriteOperationScope? = null,
    ) : AccountWriteState
    data class Failed(
        val result: AccountWritePublishedResult,
        val operationScope: AccountWriteOperationScope? = null,
    ) : AccountWriteState
    data class Ambiguous(
        val result: AccountWritePublishedResult,
        val operationScope: AccountWriteOperationScope? = null,
    ) : AccountWriteState
}

val AccountWriteState.operationScopeOrNull: AccountWriteOperationScope?
    get() = when (this) {
        AccountWriteState.Idle -> null
        is AccountWriteState.Pending -> operationScope
        is AccountWriteState.Succeeded -> operationScope
        is AccountWriteState.Partial -> operationScope
        is AccountWriteState.Failed -> operationScope
        is AccountWriteState.Ambiguous -> operationScope
    }

internal fun AccountWriteState?.blocksLitePlaylistSave(): Boolean =
    this is AccountWriteState.Pending || this is AccountWriteState.Ambiguous ||
        this is AccountWriteState.Partial ||
        (this is AccountWriteState.Succeeded && operationScope?.operationKind != "lite_playlist_unsave")

/** The existing scoped Save result is sufficient authority for its exact membership ID. */
internal fun AccountWriteState.acknowledgedPlaylistSave(
    context: AuthenticatedRequestContext,
    targetKey: String,
): AccountWriteState.Succeeded? {
    val saved = this as? AccountWriteState.Succeeded ?: return null
    val scope = saved.operationScope ?: return null
    val outcome = (saved.result as? AccountWritePublishedResult.Single)?.outcome as? AccountWriteOutcome.Succeeded
        ?: return null
    return saved.takeIf {
        scope.operationKind == "playlist_save" && scope.targetKey == targetKey &&
            scope.accountIdentity == context.accountIdentity && scope.sessionGeneration == context.sessionGeneration &&
            scope.namespace == context.sessionNamespace && context.sessionGeneration.namespace == scope.namespace &&
            outcome.providerListId?.toLongOrNull()?.let { it > 0L } == true
    }
}

@Stable
class AccountWriteStateOwner(
    private val repository: AccountWriteRepository = KugouAccountWriteRepository(),
    private val currentContext: () -> AuthenticatedRequestContext?,
    private val requestScope: CoroutineScope? = null,
    private val onReconciledSuccess: (AccountWritePublishedResult) -> Unit = {},
    private val onUnverifiedCreate: () -> Unit = {},
    private val currentBackendAuthorityRevision: () -> Long = { 0L },
    private val prepareLiteCollectionContext:
        suspend (AuthenticatedRequestContext) -> AuthenticatedRequestContext? = { it },
    private val preserveLitePreparationAuthority:
        (AccountIdentity, SessionGeneration, AuthenticatedRequestContext?) -> Boolean =
            { _, _, _ -> false },
) : ViewModel() {
    private val operationGeneration = AtomicLong(0L)
    private val mutationAuthority = MutationAuthorityEpoch(currentBackendAuthorityRevision)
    private var boundIdentity: AccountIdentity? = null
    private var boundSession: SessionGeneration? = null
    private var boundNamespace: KugouSessionNamespace? = null
    private var boundBackendAuthorityRevision: Long? = null
    private var activeLitePreparation: ActiveLitePreparation? = null
    private val litePlaylistWriteStates =
        mutableStateMapOf<LitePlaylistWriteOperationKey, AccountWriteState>()

    var state: AccountWriteState by mutableStateOf(AccountWriteState.Idle)
        private set

    internal fun litePlaylistWriteState(
        context: AuthenticatedRequestContext?,
        source: LitePlaylistSourceIdentity,
    ): AccountWriteState? {
        context ?: return null
        val target = litePlaylistWriteScopeTargetKey(source)
        return litePlaylistWriteStates.entries
            .asSequence()
            .filter { (key, _) ->
                key.accountIdentity == context.accountIdentity &&
                    key.sessionGeneration == context.sessionGeneration &&
                    key.namespace == context.sessionNamespace &&
                    key.targetKey == target
            }
            .maxByOrNull { (key, _) -> key.operationGeneration }
            ?.value
    }

    /** Release only the terminal operation whose desired relation is now visible in Root. */
    fun acknowledgePlaylistMembership(scope: AccountWriteOperationScope) {
        val current = currentContext() ?: return
        if (scope.accountIdentity != current.accountIdentity ||
            scope.sessionGeneration != current.sessionGeneration || scope.namespace != current.sessionNamespace
        ) return
        val terminal = state.takeIf { it.operationScopeOrNull == scope }
            ?: litePlaylistWriteStates.values.firstOrNull { it.operationScopeOrNull == scope } ?: return
        if (terminal !is AccountWriteState.Succeeded && terminal !is AccountWriteState.Ambiguous) return
        litePlaylistWriteStates.keys.filter {
            it.accountIdentity == scope.accountIdentity && it.sessionGeneration == scope.sessionGeneration &&
                it.namespace == scope.namespace && it.targetKey == scope.targetKey &&
                it.operationGeneration <= scope.operationGeneration
        }.forEach(litePlaylistWriteStates::remove)
        if (state.operationScopeOrNull == scope) state = AccountWriteState.Idle
    }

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
        val preparation = activeLitePreparation
        val pendingGeneration = (state as? AccountWriteState.Pending)?.operationGeneration
        if (
            preparation != null &&
            pendingGeneration == preparation.operationGeneration &&
            backendAuthorityRevision == preparation.backendRevision
        ) {
            if (
                context != null &&
                (
                    preparation.matchesSource(context) ||
                        preserveLitePreparationAuthority(
                            preparation.accountIdentity,
                            preparation.sourceGeneration,
                            context,
                        )
                    )
            ) {
                boundIdentity = context.accountIdentity
                boundSession = context.sessionGeneration
                boundNamespace = context.sessionNamespace
                boundBackendAuthorityRevision = backendAuthorityRevision
                return
            }
            if (
                context == null &&
                preserveLitePreparationAuthority(
                    preparation.accountIdentity,
                    preparation.sourceGeneration,
                    null,
                )
            ) {
                boundBackendAuthorityRevision = backendAuthorityRevision
                return
            }
        }
        mutationAuthority.advance()
        operationGeneration.incrementAndGet()
        activeLitePreparation = null
        boundIdentity = context?.accountIdentity
        boundSession = context?.sessionGeneration
        boundNamespace = context?.sessionNamespace
        boundBackendAuthorityRevision = backendAuthorityRevision
        state = AccountWriteState.Idle
    }

    fun favoriteSong(context: AuthenticatedRequestContext, song: AccountWriteSong) =
        launchSingle(context, metricOperation = "song_collect", prepareLiteCollection = true) { operationContext, admission ->
            repository.favoriteSong(operationContext, song, admission)
        }
    fun unfavoriteSong(context: AuthenticatedRequestContext, song: RemoteCatalogRef) =
        launchSingle(context, metricOperation = "song_uncollect") { operationContext, admission ->
            repository.unfavoriteSong(operationContext, song, admission)
        }

    fun collectAlbum(context: AuthenticatedRequestContext, command: CollectAlbumCommand) =
        launchSingle(context, metricOperation = "album_collect", targetKey = command.canonicalAlbum.canonicalId()) { operationContext, admission ->
            repository.collectAlbum(operationContext, command, admission)
        }

    fun collectLiteAlbum(
        context: AuthenticatedRequestContext,
        candidate: com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumSource2Candidate,
    ) = launchSingle(context, metricOperation = "lite_album_collect", prepareLiteCollection = true,
        targetKey = RemoteCatalogRef(
            com.wenking.samoyedmusic.core.model.RemoteCatalogProvider.Kugou,
            com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind.Album,
            candidate.nativeAlbumId.toString(),
        ).canonicalId(),
    ) { operationContext, admission ->
        repository.collectLiteAlbum(operationContext, candidate, admission)
    }

    fun uncollectAlbum(
        context: AuthenticatedRequestContext,
        canonicalAlbum: RemoteCatalogRef,
        membershipListId: String,
    ) = launchSingle(context, metricOperation = "album_uncollect", targetKey = canonicalAlbum.canonicalId()) { operationContext, admission ->
        repository.uncollectAlbum(operationContext, canonicalAlbum, membershipListId, admission)
    }

    fun createPlaylist(context: AuthenticatedRequestContext, command: CreatePlaylistCommand) =
        launchSingle(context, refreshIfCreateUnverified = true) { operationContext, admission ->
            repository.createPlaylist(operationContext, command, admission)
        }

    fun renameOwnedPlaylist(context: AuthenticatedRequestContext, command: RenameOwnedPlaylistCommand) =
        launchSingle(context) { operationContext, admission ->
            repository.renameOwnedPlaylist(operationContext, command, admission)
        }

    fun deletePlaylist(context: AuthenticatedRequestContext, providerListId: String) =
        launchSingle(context) { operationContext, admission ->
            repository.deletePlaylist(operationContext, providerListId, admission)
        }

    fun deleteOwnedPlaylists(context: AuthenticatedRequestContext, providerListIds: List<String>) =
        launchMulti(context) { operationContext, admissionFactory ->
            val results = mutableListOf<AccountWriteTargetResult>()
            for (id in providerListIds.distinct()) {
                if (!isCurrentAuthority(operationContext)) {
                    results += AccountWriteTargetResult(
                        id,
                        AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession),
                    )
                    break
                }
                val outcome = repository.deletePlaylist(operationContext, id, admissionFactory())
                results += AccountWriteTargetResult(id, outcome)
                if (outcome == AccountWriteOutcome.Ambiguous ||
                    outcome == AccountWriteOutcome.AmbiguousCreateOutcome ||
                    outcome == AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession)
                ) break
            }
            AccountWriteMultiTargetResult(results)
        }

    fun savePlaylist(context: AuthenticatedRequestContext, command: SavePlaylistCommand) {
        val liteSource = command.liteSourceIdentity
        if (liteSource != null) {
            when (val previous = litePlaylistWriteState(context, liteSource)) {
                is AccountWriteState.Pending,
                is AccountWriteState.Ambiguous,
                is AccountWriteState.Partial,
                -> return
                is AccountWriteState.Succeeded ->
                    if (previous.operationScope?.operationKind == "playlist_save") return
                AccountWriteState.Idle,
                is AccountWriteState.Failed,
                null,
                -> Unit
            }
        }
        launchSingle(
            context,
            metricOperation = "playlist_save",
            prepareLiteCollection = true,
            targetKey = command.liteSourceIdentity?.let(::litePlaylistWriteScopeTargetKey)
                ?: "playlist:" + command.canonicalPlaylist.nativeId,
        ) { operationContext, admission ->
            repository.savePlaylist(operationContext, command, admission)
        }
    }

    fun unsavePlaylist(context: AuthenticatedRequestContext, canonicalPlaylist: RemoteCatalogRef) {
        val targetKey = "playlist:" + canonicalPlaylist.nativeId
        val saved = state.acknowledgedPlaylistSave(context, targetKey)
        launchSingle(context, metricOperation = "playlist_unsave", targetKey = targetKey) { operationContext, admission ->
            if (saved != null) repository.unsaveAcknowledgedPlaylist(operationContext, canonicalPlaylist, null, saved, admission)
            else repository.unsavePlaylist(operationContext, canonicalPlaylist, admission)
        }
    }

    fun unsavePlaylist(
        context: AuthenticatedRequestContext,
        canonicalPlaylist: RemoteCatalogRef,
        liteSourceIdentity: LitePlaylistSourceIdentity,
    ) = if (context.sessionNamespace == KugouSessionNamespace.LITE) unsaveLitePlaylist(context, liteSourceIdentity)
        else unsavePlaylist(context, canonicalPlaylist)

    fun unsaveLitePlaylist(
        context: AuthenticatedRequestContext,
        liteSourceIdentity: LitePlaylistSourceIdentity,
    ) {
        val targetKey = litePlaylistWriteScopeTargetKey(liteSourceIdentity)
        val saved = litePlaylistWriteState(context, liteSourceIdentity)?.acknowledgedPlaylistSave(context, targetKey)
        launchSingle(context, metricOperation = "lite_playlist_unsave", targetKey = targetKey) { operationContext, admission ->
            if (saved != null) repository.unsaveAcknowledgedPlaylist(operationContext, null, liteSourceIdentity, saved, admission)
            else repository.unsaveLitePlaylist(operationContext, liteSourceIdentity, admission)
        }
    }

    fun addTracksToOwnedPlaylists(
        context: AuthenticatedRequestContext,
        destinationProviderListIds: List<String>,
        songs: List<AccountWriteSong>,
    ) = launchMulti(context, prepareLiteCollection = true) { operationContext, admissionFactory ->
        repository.addTracksToOwnedPlaylists(operationContext, destinationProviderListIds, songs, admissionFactory)
    }

    fun removeTracksFromOwnedPlaylists(
        context: AuthenticatedRequestContext,
        destinationProviderListIds: List<String>,
        songs: List<RemoteCatalogRef>,
    ) = launchMulti(context) { operationContext, admissionFactory ->
        repository.removeTracksFromOwnedPlaylists(operationContext, destinationProviderListIds, songs, admissionFactory)
    }

    private fun launchSingle(
        context: AuthenticatedRequestContext,
        refreshIfCreateUnverified: Boolean = false,
        metricOperation: String = "account_write",
        targetKey: String? = null,
        prepareLiteCollection: Boolean = false,
        operation: suspend (AuthenticatedRequestContext, MutationAdmission) -> AccountWriteOutcome,
    ) {
        val operationAuthority = beginOperation(context, metricOperation, targetKey) ?: return
        val generation = operationAuthority.generation
        val startMs = FavoriteLatencyLog.nowMs()
        FavoriteLatencyLog.emit {
            "T0 kind=$metricOperation backend=${context.sessionNamespace} seq=$generation"
        }
        fun trace(stage: String) {
            if (metricOperation == "song_collect") {
                FavoriteLatencyLog.emit { "FAV_TRACE seq=$generation stage=$stage" }
            }
        }
        (requestScope ?: viewModelScope).launch {
            val operationContext = prepareOperationContext(context, operationAuthority, prepareLiteCollection) ?: run {
                val latest = currentContext()
                val sameAccount = latest != null &&
                    sameAccountNamespace(context, latest) &&
                    currentBackendAuthorityRevision() == operationAuthority.backendRevision
                if (sameAccount && operationGeneration.get() == generation) {
                    publish(
                        AccountWritePublishedResult.Single(
                            AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState),
                        ),
                        operationAuthority.scope,
                    )
                } else {
                    rejectStaleAdmission(generation)
                }
                activeLitePreparation = null
                return@launch
            }
            val mutationAdmission = mutationAuthority.capture {
                operationGeneration.get() == generation &&
                    currentBackendAuthorityRevision() == operationAuthority.backendRevision &&
                    isCurrentAuthority(operationContext)
            }
            trace("REPOSITORY_ENTER")
            val outcome = try {
                operation(operationContext, mutationAdmission)
            } catch (cancelled: CancellationException) {
                trace("REPOSITORY_CANCELLED")
                throw cancelled
            } catch (_: Exception) {
                trace("REPOSITORY_EXCEPTION")
                AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure)
            } finally {
                activeLitePreparation = null
            }
            trace("REPOSITORY_RESULT_${outcome.javaClass.simpleName}")
            if (!mayPublish(operationAuthority, operationContext)) {
                trace("PUBLISH_REJECT generation_current=${operationGeneration.get() == generation} backend_current=${currentBackendAuthorityRevision() == operationAuthority.backendRevision} auth_current=${isCurrentAuthority(operationContext)}")
                return@launch
            }
            publish(AccountWritePublishedResult.Single(outcome), operationAuthority.scope)
            FavoriteLatencyLog.emit {
                "T5 kind=$metricOperation backend=${operationContext.sessionNamespace} seq=$generation elapsedMs=${FavoriteLatencyLog.nowMs() - startMs} outcome=${outcome.javaClass.simpleName}"
            }
            if (refreshIfCreateUnverified &&
                outcome == AccountWriteOutcome.AmbiguousCreateOutcome
            ) onUnverifiedCreate()
        }
    }

    private fun launchMulti(
        context: AuthenticatedRequestContext,
        prepareLiteCollection: Boolean = false,
        operation: suspend (AuthenticatedRequestContext, () -> MutationAdmission) -> AccountWriteMultiTargetResult,
    ) {
        val operationAuthority = beginOperation(context, "account_write_multi", null) ?: return
        val generation = operationAuthority.generation
        (requestScope ?: viewModelScope).launch {
            val operationContext = prepareOperationContext(context, operationAuthority, prepareLiteCollection) ?: run {
                val latest = currentContext()
                val sameAccount = latest != null &&
                    sameAccountNamespace(context, latest) &&
                    currentBackendAuthorityRevision() == operationAuthority.backendRevision
                if (sameAccount && operationGeneration.get() == generation) {
                    publish(
                        AccountWritePublishedResult.Single(
                            AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState),
                        ),
                        operationAuthority.scope,
                    )
                } else {
                    rejectStaleAdmission(generation)
                }
                activeLitePreparation = null
                return@launch
            }
            val result = try {
                operation(operationContext) {
                    mutationAuthority.capture {
                        operationGeneration.get() == generation &&
                            currentBackendAuthorityRevision() == operationAuthority.backendRevision &&
                            isCurrentAuthority(operationContext)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!mayPublish(operationAuthority, operationContext)) return@launch
                publish(
                    AccountWritePublishedResult.Single(
                        AccountWriteOutcome.Failed(AccountWriteFailure.GenericProviderFailure),
                    ),
                    operationAuthority.scope,
                )
                return@launch
            } finally {
                activeLitePreparation = null
            }
            if (!mayPublish(operationAuthority, operationContext)) return@launch
            publish(AccountWritePublishedResult.Multi(result), operationAuthority.scope)
        }
    }

    private suspend fun prepareOperationContext(
        captured: AuthenticatedRequestContext,
        authority: OperationAuthority,
        prepareLiteCollection: Boolean,
    ): AuthenticatedRequestContext? {
        if (!isCurrentAuthority(captured)) return null
        if (!prepareLiteCollection || captured.sessionNamespace != KugouSessionNamespace.LITE) {
            return captured.takeIf(::isCurrentAuthority)
        }
        activeLitePreparation = ActiveLitePreparation(
            captured.accountIdentity,
            captured.sessionNamespace,
            captured.sessionGeneration,
            authority.generation,
            authority.backendRevision,
        )
        val prepared = try {
            prepareLiteCollectionContext(captured)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return null
        if (operationGeneration.get() != authority.generation) return null
        val current = currentContext() ?: return null
        if (!sameAccountNamespace(captured, prepared) || !sameAccountNamespace(captured, current)) return null
        if (!sameAuthority(prepared, current)) return null
        val causalContinuation = preserveLitePreparationAuthority(
            captured.accountIdentity,
            captured.sessionGeneration,
            current,
        )
        val currentRevision = currentBackendAuthorityRevision()
        // Backend selection is independent of Auth restoration. A return to Lite after
        // switching away cannot revive an intent created in the previous preference epoch.
        if (currentRevision != authority.backendRevision) return null
        boundIdentity = current.accountIdentity
        boundSession = current.sessionGeneration
        boundNamespace = current.sessionNamespace
        if (authority.scope.sessionGeneration != current.sessionGeneration) {
            if (!causalContinuation) return null
            rebindLitePlaylistOperationScope(authority, current)
        }
        return current
    }

    private fun beginOperation(
        captured: AuthenticatedRequestContext,
        operationKind: String,
        targetKey: String?,
    ): OperationAuthority? {
        val current = currentContext() ?: return null
        if (!sameAuthority(current, captured)) return null
        val backendRevision = currentBackendAuthorityRevision()
        val generation = operationGeneration.incrementAndGet()
        val scope = AccountWriteOperationScope(
            accountIdentity = current.accountIdentity,
            sessionGeneration = current.sessionGeneration,
            namespace = current.sessionNamespace,
            operationGeneration = generation,
            operationKind = operationKind,
            targetKey = targetKey,
        )
        boundIdentity = current.accountIdentity
        boundSession = current.sessionGeneration
        boundNamespace = current.sessionNamespace
        boundBackendAuthorityRevision = backendRevision
        state = AccountWriteState.Pending(generation, scope)
        recordLitePlaylistState(state)
        return OperationAuthority(generation, backendRevision, scope)
    }

    private fun mayPublish(authority: OperationAuthority, captured: AuthenticatedRequestContext): Boolean {
        if (operationGeneration.get() != authority.generation) return false
        if (currentBackendAuthorityRevision() != authority.backendRevision) return false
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

    private fun publish(
        result: AccountWritePublishedResult,
        operationScope: AccountWriteOperationScope? = null,
    ) {
        val classification = result.classification()
        state = when (classification) {
            ResultClassification.Succeeded -> AccountWriteState.Succeeded(result, operationScope)
            ResultClassification.Partial -> AccountWriteState.Partial(result, operationScope)
            ResultClassification.Failed -> AccountWriteState.Failed(result, operationScope)
            ResultClassification.Ambiguous -> AccountWriteState.Ambiguous(result, operationScope)
        }
        recordLitePlaylistState(state)
        if (result.hasConfirmedReconciliationEvidence()) {
            onReconciledSuccess(result)
        }
    }

    private data class OperationAuthority(
        val generation: Long,
        val backendRevision: Long,
        var scope: AccountWriteOperationScope,
    )

    private data class LitePlaylistWriteOperationKey(
        val accountIdentity: AccountIdentity,
        val sessionGeneration: SessionGeneration,
        val namespace: KugouSessionNamespace,
        val targetKey: String,
        val operationGeneration: Long,
    )

    private fun AccountWriteOperationScope.litePlaylistKeyOrNull(): LitePlaylistWriteOperationKey? {
        val target = targetKey?.takeIf { it.startsWith("lite-gid:") || it.startsWith("lite-list:") } ?: return null
        if (operationKind !in setOf("playlist_save", "lite_playlist_unsave") || namespace != KugouSessionNamespace.LITE) return null
        return LitePlaylistWriteOperationKey(
            accountIdentity = accountIdentity,
            sessionGeneration = sessionGeneration,
            namespace = namespace,
            targetKey = target,
            operationGeneration = operationGeneration,
        )
    }

    private fun recordLitePlaylistState(value: AccountWriteState) {
        val scope = value.operationScopeOrNull ?: return
        val key = scope.litePlaylistKeyOrNull() ?: return
        litePlaylistWriteStates[key] = value
    }

    private fun rebindLitePlaylistOperationScope(
        authority: OperationAuthority,
        current: AuthenticatedRequestContext,
    ) {
        val previous = authority.scope
        val previousKey = previous.litePlaylistKeyOrNull()
        authority.scope = previous.copy(
            accountIdentity = current.accountIdentity,
            sessionGeneration = current.sessionGeneration,
            namespace = current.sessionNamespace,
        )
        previousKey?.let(litePlaylistWriteStates::remove)
        if (state is AccountWriteState.Pending &&
            (state as AccountWriteState.Pending).operationGeneration == authority.generation
        ) {
            state = AccountWriteState.Pending(authority.generation, authority.scope)
            recordLitePlaylistState(state)
        }
    }

    private data class ActiveLitePreparation(
        val accountIdentity: AccountIdentity,
        val namespace: KugouSessionNamespace,
        val sourceGeneration: SessionGeneration,
        val operationGeneration: Long,
        val backendRevision: Long,
    ) {
        fun matchesSource(context: AuthenticatedRequestContext): Boolean =
            context.accountIdentity == accountIdentity &&
                context.sessionNamespace == namespace &&
                context.sessionGeneration == sourceGeneration
    }

    private fun sameAccountNamespace(
        left: AuthenticatedRequestContext,
        right: AuthenticatedRequestContext,
    ): Boolean =
        left.accountIdentity == right.accountIdentity &&
            left.sessionNamespace == right.sessionNamespace &&
            left.sessionGeneration.namespace == right.sessionGeneration.namespace

    companion object {
        fun productionFactory(
            currentContext: () -> AuthenticatedRequestContext?,
            onReconciledSuccess: (AccountWritePublishedResult) -> Unit = {},
            onUnverifiedCreate: () -> Unit = {},
            currentBackendAuthorityRevision: () -> Long = { 0L },
            prepareLiteCollectionContext:
                suspend (AuthenticatedRequestContext) -> AuthenticatedRequestContext? = { it },
            preserveLitePreparationAuthority:
                (AccountIdentity, SessionGeneration, AuthenticatedRequestContext?) -> Boolean =
                    { _, _, _ -> false },
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(AccountWriteStateOwner::class.java))
                return AccountWriteStateOwner(
                    currentContext = currentContext,
                    onReconciledSuccess = onReconciledSuccess,
                    onUnverifiedCreate = onUnverifiedCreate,
                    currentBackendAuthorityRevision = currentBackendAuthorityRevision,
                    prepareLiteCollectionContext = prepareLiteCollectionContext,
                    preserveLitePreparationAuthority = preserveLitePreparationAuthority,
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
