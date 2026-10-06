package com.wenking.samoyedmusic.feature.account.auth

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
}
