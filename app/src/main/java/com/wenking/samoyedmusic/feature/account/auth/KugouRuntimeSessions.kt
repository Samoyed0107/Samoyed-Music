package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Immutable credential-store view for exactly one durable KuGou session namespace. */
internal class NamespaceBoundAccountCredentialStore(
    private val delegate: NamespacedAccountCredentialStore,
    val namespace: KugouSessionNamespace,
) : AccountCredentialStore {
    override fun load(): AccountCredentialEnvelope? = delegate.load(namespace)

    override fun replace(envelope: AccountCredentialEnvelope) = delegate.replace(namespace, envelope)

    override fun clear() = delegate.clear(namespace)
}

internal fun AccountCredentialStore.boundTo(namespace: KugouSessionNamespace): AccountCredentialStore =
    when (this) {
        is NamespacedAccountCredentialStore -> NamespaceBoundAccountCredentialStore(this, namespace)
        else -> {
            require(namespace == KugouSessionNamespace.STANDARD) {
                "Lite runtime requires a namespaced credential store."
            }
            this
        }
    }

/**
 * Process-local runtime authority for exactly one immutable KuGou session namespace.
 *
 * A scope may intentionally be logged-out-only. That represents a truthful runtime namespace
 * without inventing a production authentication contract for it.
 */
class KugouRuntimeSessionScope internal constructor(
    val namespace: KugouSessionNamespace,
    internal val generationAuthority: SessionGenerationAuthority,
    internal val authRuntime: ProductionAuthRuntime?,
) {
    private val loggedOutState = MutableStateFlow<ProductionAuthState>(ProductionAuthState.LoggedOut)

    init {
        require(generationAuthority.namespace == namespace) {
            "Runtime generation authority must match its session namespace."
        }
        require(authRuntime == null || authRuntime.sessionNamespace == namespace) {
            "Auth runtime must match its session namespace."
        }
    }

    val state: StateFlow<ProductionAuthState> = authRuntime?.state ?: loggedOutState.asStateFlow()

    val authenticatedRequestContext: AuthenticatedRequestContext?
        get() = authRuntime?.authenticatedRequestContext

    internal companion object {
        fun fromRuntime(runtime: ProductionAuthRuntime): KugouRuntimeSessionScope =
            KugouRuntimeSessionScope(
                namespace = runtime.sessionNamespace,
                generationAuthority = runtime.generationAuthority,
                authRuntime = runtime,
            )

        fun loggedOut(namespace: KugouSessionNamespace): KugouRuntimeSessionScope =
            KugouRuntimeSessionScope(
                namespace = namespace,
                generationAuthority = SessionGenerationAuthority(namespace = namespace),
                authRuntime = null,
            )
    }
}

/** Stable process-local lookup keyed only by explicit durable session namespace. */
class KugouRuntimeSessionRegistry internal constructor(
    standardScope: KugouRuntimeSessionScope,
    liteScope: KugouRuntimeSessionScope,
) {
    private val scopes: Map<KugouSessionNamespace, KugouRuntimeSessionScope>

    init {
        require(standardScope.namespace == KugouSessionNamespace.STANDARD)
        require(liteScope.namespace == KugouSessionNamespace.LITE)
        scopes = mapOf(
            KugouSessionNamespace.STANDARD to standardScope,
            KugouSessionNamespace.LITE to liteScope,
        )
    }

    fun scope(namespace: KugouSessionNamespace): KugouRuntimeSessionScope =
        requireNotNull(scopes[namespace]) { "Unsupported KuGou runtime session namespace." }

    internal companion object {
        fun production(standardRuntime: ProductionAuthRuntime): KugouRuntimeSessionRegistry {
            require(standardRuntime.sessionNamespace == KugouSessionNamespace.STANDARD) {
                "Production Standard runtime must be Standard-scoped."
            }
            return KugouRuntimeSessionRegistry(
                standardScope = KugouRuntimeSessionScope.fromRuntime(standardRuntime),
                liteScope = KugouRuntimeSessionScope.loggedOut(KugouSessionNamespace.LITE),
            )
        }
    }
}

internal sealed interface KugouAuthenticatedDispatchResolution {
    data class Ready(val binding: KugouAuthenticatedDispatchBinding) : KugouAuthenticatedDispatchResolution

    data class SessionUnavailable(
        val backend: KugouBackend,
        val sessionNamespace: KugouSessionNamespace,
    ) : KugouAuthenticatedDispatchResolution

    data class NamespaceMismatch(
        val backend: KugouBackend,
        val expectedNamespace: KugouSessionNamespace,
        val actualNamespace: KugouSessionNamespace,
    ) : KugouAuthenticatedDispatchResolution

    data class StaleContext(
        val backend: KugouBackend,
        val sessionNamespace: KugouSessionNamespace,
    ) : KugouAuthenticatedDispatchResolution
}

/**
 * Immutable authority captured for one explicitly selected authenticated backend.
 *
 * The binding never chooses a backend. It only proves that the already-selected backend,
 * session namespace and current runtime context agree.
 */
internal class KugouAuthenticatedDispatchBinding internal constructor(
    val backend: KugouBackend,
    val sessionNamespace: KugouSessionNamespace,
    val context: AuthenticatedRequestContext,
    private val runtime: ProductionAuthRuntime,
) {
    init {
        require(KugouSessionNamespace.fromBackend(backend) == sessionNamespace)
        require(context.sessionNamespace == sessionNamespace)
        require(context.sessionGeneration.namespace == sessionNamespace)
        require(runtime.sessionNamespace == sessionNamespace)
    }

    suspend fun execute(request: AuthenticatedRequest): AuthenticatedResponse {
        if (request.backend != backend || KugouSessionNamespace.fromBackend(request.backend) != sessionNamespace) {
            return authenticatedAuthorityMismatchResponse()
        }
        if (!runtime.isCurrent(context)) return staleAuthenticatedDispatchResponse()
        val lower = (context.executor as? KugouAuthenticatedContextExecutor)?.boundExecutor ?: context.executor
        val response = lower.execute(request)
        return if (runtime.isCurrent(context)) response else staleAuthenticatedDispatchResponse()
    }

    fun invalidateProviderSession(reason: ProviderSessionInvalidation): ProviderSessionInvalidationResult =
        if (runtime.isCurrent(context)) {
            runtime.invalidateProviderSessionIfCurrent(context, reason)
        } else {
            ProviderSessionInvalidationResult.Stale
        }
}

/**
 * Shared 3D lookup seam. The caller supplies an explicit backend; this resolver never consults
 * UI preference, provenance, token presence, account UID, or an implicit "current backend".
 */
internal class KugouAuthenticatedDispatchResolver(
    private val registry: KugouRuntimeSessionRegistry,
) {
    fun resolve(
        backend: KugouBackend,
        expectedContext: AuthenticatedRequestContext? = null,
    ): KugouAuthenticatedDispatchResolution {
        val namespace = KugouSessionNamespace.fromBackend(backend)
        if (
            expectedContext != null &&
            (expectedContext.sessionNamespace != namespace ||
                expectedContext.sessionGeneration.namespace != namespace)
        ) {
            return KugouAuthenticatedDispatchResolution.NamespaceMismatch(
                backend = backend,
                expectedNamespace = namespace,
                actualNamespace = expectedContext.sessionNamespace,
            )
        }

        val scope = registry.scope(namespace)
        val runtime = scope.authRuntime
            ?: return KugouAuthenticatedDispatchResolution.SessionUnavailable(backend, namespace)
        if (expectedContext != null && !runtime.isCurrent(expectedContext)) {
            return KugouAuthenticatedDispatchResolution.StaleContext(backend, namespace)
        }
        val current = scope.authenticatedRequestContext
            ?: return KugouAuthenticatedDispatchResolution.SessionUnavailable(backend, namespace)
        if (
            current.sessionNamespace != namespace ||
            current.sessionGeneration.namespace != namespace
        ) {
            return KugouAuthenticatedDispatchResolution.NamespaceMismatch(
                backend = backend,
                expectedNamespace = namespace,
                actualNamespace = current.sessionNamespace,
            )
        }

        if (!scope.generationAuthority.isCurrent(current.sessionGeneration) || !runtime.isCurrent(current)) {
            return KugouAuthenticatedDispatchResolution.StaleContext(backend, namespace)
        }

        return KugouAuthenticatedDispatchResolution.Ready(
            KugouAuthenticatedDispatchBinding(
                backend = backend,
                sessionNamespace = namespace,
                context = current,
                runtime = runtime,
            ),
        )
    }

    fun resolve(
        request: AuthenticatedRequest,
        expectedContext: AuthenticatedRequestContext? = null,
    ): KugouAuthenticatedDispatchResolution = resolve(request.backend, expectedContext)
}

private fun staleAuthenticatedDispatchResponse(): AuthenticatedResponse = AuthenticatedResponse(
    statusCode = AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS,
    body = "Authenticated session generation is stale.",
)

/** Upper dispatch layer; the captured controller executor is already generation/coordinator bound. */
internal class KugouAuthenticatedContextExecutor(
    private val resolver: () -> KugouAuthenticatedDispatchResolver,
    private val expectedContext: AuthenticatedRequestContext,
) : AuthenticatedRequestExecutor {
    val boundExecutor: AuthenticatedRequestExecutor = expectedContext.executor

    override suspend fun execute(request: AuthenticatedRequest): AuthenticatedResponse =
        when (val resolution = resolver().resolve(request, expectedContext)) {
            is KugouAuthenticatedDispatchResolution.Ready -> resolution.binding.execute(request)
            is KugouAuthenticatedDispatchResolution.NamespaceMismatch -> authenticatedAuthorityMismatchResponse()
            is KugouAuthenticatedDispatchResolution.StaleContext -> staleAuthenticatedDispatchResponse()
            is KugouAuthenticatedDispatchResolution.SessionUnavailable -> AuthenticatedResponse(
                501, "Authenticated session is unavailable for ${resolution.backend}.",
            )
        }
}
