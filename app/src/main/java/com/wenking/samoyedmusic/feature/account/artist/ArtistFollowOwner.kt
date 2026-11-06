package com.wenking.samoyedmusic.feature.account.artist

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.MutationAuthorityEpoch
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

sealed interface ArtistFollowOwnerState {
    data object Idle : ArtistFollowOwnerState
    data class Pending(val operationGeneration: Long, val target: ArtistFollowTarget, val desired: ArtistFollowRelationState? = null) : ArtistFollowOwnerState
    data class Relation(val target: ArtistFollowTarget, val state: ArtistFollowRelationState) : ArtistFollowOwnerState
    data class Failed(val target: ArtistFollowTarget, val failure: ArtistFollowFailure) : ArtistFollowOwnerState
    data class Ambiguous(val target: ArtistFollowTarget, val observedState: ArtistFollowRelationState) : ArtistFollowOwnerState
}

@Stable
class ArtistFollowOwner(
    private val readRepository: ArtistFollowReadRepository,
    private val writeRepository: KugouArtistFollowRepository?,
    private val currentContext: () -> AuthenticatedRequestContext?,
    private val requestScope: CoroutineScope? = null,
    private val currentBackendAuthorityRevision: () -> Long = { 0L },
) : ViewModel() {
    private val operationGeneration = AtomicLong(0L)
    private val mutationAuthority = MutationAuthorityEpoch(currentBackendAuthorityRevision)
    private var boundIdentity: AccountIdentity? = null
    private var boundSession: SessionGeneration? = null
    private var boundNamespace: KugouSessionNamespace? = null
    private var boundBackendAuthorityRevision: Long? = null

    var state: ArtistFollowOwnerState by mutableStateOf(ArtistFollowOwnerState.Idle)
        private set

    fun refreshAuthBinding() {
        val current = currentContext()
        val backendAuthorityRevision = currentBackendAuthorityRevision()
        if (current?.accountIdentity == boundIdentity &&
            current?.sessionGeneration == boundSession &&
            current?.sessionNamespace == boundNamespace &&
            backendAuthorityRevision == boundBackendAuthorityRevision
        ) return
        mutationAuthority.advance()
        operationGeneration.incrementAndGet()
        bind(current, backendAuthorityRevision)
        state = ArtistFollowOwnerState.Idle
    }

    fun refresh(target: ArtistFollowTarget) = launch(target) { context ->
        when (val relation = readRepository.readExact(context, target)) {
            ArtistFollowRelationState.Followed,
            ArtistFollowRelationState.NotFollowed,
            -> ArtistFollowOwnerState.Relation(target, relation)
            ArtistFollowRelationState.Unknown ->
                ArtistFollowOwnerState.Failed(target, ArtistFollowFailure.UnknownPreRead)
        }
    }

    fun follow(target: ArtistFollowTarget) {
        val writer = writeRepository ?: return
        val captured = currentContext() ?: return
        if (!sameAuthority(captured, currentContext())) return
        val mutationAdmission = mutationAuthority.capture {
            sameAuthority(captured, currentContext())
        }
        val token = writer.beginIntent(captured, target, mutationAdmission)
        launchCaptured(target, captured, ArtistFollowRelationState.Followed) { context ->
            writer.follow(context, target, token)
                .toOwnerState(target, ArtistFollowRelationState.Followed)
        }
    }

    fun unfollow(target: ArtistFollowTarget) {
        val writer = writeRepository ?: return
        val captured = currentContext() ?: return
        if (!sameAuthority(captured, currentContext())) return
        val mutationAdmission = mutationAuthority.capture {
            sameAuthority(captured, currentContext())
        }
        val token = writer.beginIntent(captured, target, mutationAdmission)
        launchCaptured(target, captured, ArtistFollowRelationState.NotFollowed) { context ->
            writer.unfollow(context, target, token)
                .toOwnerState(target, ArtistFollowRelationState.NotFollowed)
        }
    }

    private fun launch(
        target: ArtistFollowTarget,
        operation: suspend (AuthenticatedRequestContext) -> ArtistFollowOwnerState,
    ) {
        val captured = currentContext() ?: return
        launchCaptured(target, captured, operation = operation)
    }

    private fun launchCaptured(
        target: ArtistFollowTarget,
        captured: AuthenticatedRequestContext,
        desired: ArtistFollowRelationState? = null,
        operation: suspend (AuthenticatedRequestContext) -> ArtistFollowOwnerState,
    ) {
        if (!sameAuthority(captured, currentContext())) return
        val generation = operationGeneration.incrementAndGet()
        bind(captured, currentBackendAuthorityRevision())
        state = ArtistFollowOwnerState.Pending(generation, target, desired)
        (requestScope ?: viewModelScope).launch {
            val result = try {
                if (!mayPublish(generation, captured)) return@launch
                operation(captured)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ArtistFollowOwnerState.Failed(target, ArtistFollowFailure.UnknownPreRead)
            }
            if (mayPublish(generation, captured)) state = result
        }
    }

    private fun bind(
        context: AuthenticatedRequestContext?,
        backendAuthorityRevision: Long = currentBackendAuthorityRevision(),
    ) {
        boundIdentity = context?.accountIdentity
        boundSession = context?.sessionGeneration
        boundNamespace = context?.sessionNamespace
        boundBackendAuthorityRevision = backendAuthorityRevision
    }

    private fun mayPublish(generation: Long, captured: AuthenticatedRequestContext): Boolean =
        operationGeneration.get() == generation && sameAuthority(captured, currentContext())

    private fun sameAuthority(
        captured: AuthenticatedRequestContext,
        current: AuthenticatedRequestContext?,
    ): Boolean = current != null &&
        captured.accountIdentity == current.accountIdentity &&
        captured.sessionGeneration == current.sessionGeneration &&
        captured.sessionNamespace == current.sessionNamespace

    companion object {
        fun productionReadOnlyFactory(
            currentContext: () -> AuthenticatedRequestContext?,
        ): ViewModelProvider.Factory =
            productionReadOnlyFactory(currentContext, { 0L })

        fun productionReadOnlyFactory(
            currentContext: () -> AuthenticatedRequestContext?,
            currentBackendAuthorityRevision: () -> Long,
        ): ViewModelProvider.Factory =
            productionReadOnlyFactory(currentContext, currentBackendAuthorityRevision, KugouBackend.STANDARD)

        fun productionReadOnlyFactory(
            currentContext: () -> AuthenticatedRequestContext?,
            currentBackendAuthorityRevision: () -> Long,
            backend: KugouBackend,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(ArtistFollowOwner::class.java))
                val isContextCurrent: (AuthenticatedRequestContext) -> Boolean = { candidate ->
                    val current = currentContext()
                    current != null &&
                        candidate.accountIdentity == current.accountIdentity &&
                        candidate.sessionGeneration == current.sessionGeneration &&
                        candidate.sessionNamespace == current.sessionNamespace
                }
                val readRepository = KugouArtistFollowReadRepository(isContextCurrent, backend)
                return ArtistFollowOwner(
                    readRepository = readRepository,
                    writeRepository = if (com.wenking.samoyedmusic.BuildConfig.DEBUG) {
                        KugouArtistFollowRepository(readRepository, isContextCurrent, backend)
                    } else null,
                    currentContext = currentContext,
                    currentBackendAuthorityRevision = currentBackendAuthorityRevision,
                ) as T
            }
        }
    }
}

private fun ArtistFollowWriteOutcome.toOwnerState(
    target: ArtistFollowTarget,
    noOpState: ArtistFollowRelationState,
): ArtistFollowOwnerState = when (this) {
    ArtistFollowWriteOutcome.NoOpAlreadySatisfied -> ArtistFollowOwnerState.Relation(target, noOpState)
    is ArtistFollowWriteOutcome.Succeeded -> ArtistFollowOwnerState.Relation(target, state)
    is ArtistFollowWriteOutcome.Failed -> ArtistFollowOwnerState.Failed(target, failure)
    is ArtistFollowWriteOutcome.Ambiguous -> ArtistFollowOwnerState.Ambiguous(target, observedState)
}
