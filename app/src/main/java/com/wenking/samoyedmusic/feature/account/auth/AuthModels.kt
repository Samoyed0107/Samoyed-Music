package com.wenking.samoyedmusic.feature.account.auth

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.lite.LiteDfidRules
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class AccountProvider {
    KUGOU,
}

data class AccountIdentity(
    val provider: AccountProvider,
    val nativeUserId: String,
) {
    init {
        require(nativeUserId.isNotBlank()) { "Provider user id must be nonblank." }
    }
}

data class InstallDeviceIdentity(
    val installationId: String,
    val providerSeed: String,
    val mid: String,
    val uuid: String,
    val deviceCode: String,
    val dfid: String? = null,
) {
    init {
        require(installationId.isNotBlank())
        require(providerSeed.isNotBlank())
        require(mid.isNotBlank())
        require(uuid.isNotBlank())
        require(deviceCode.isNotBlank())
        require(dfid == null || dfid.isNotBlank())
    }

    fun authenticatedDeviceContext(): AuthenticatedDeviceContext = AuthenticatedDeviceContext(
        mid = mid,
        uuid = uuid,
        dfid = dfid,
        deviceCode = deviceCode,
    )
}

class InstallDeviceIdentityFactory(
    private val randomId: () -> String = { UUID.randomUUID().toString() },
    private val deviceCode: () -> String = { "android" },
    private val midFromProviderSeed: (String) -> String = ::kugouMidFromProviderSeed,
) {
    fun create(): InstallDeviceIdentity {
        val installationId = randomId().requireIdentityPart("installation id")
        val providerSeed = randomId().requireIdentityPart("provider seed")
        return InstallDeviceIdentity(
            installationId = installationId,
            providerSeed = providerSeed,
            mid = midFromProviderSeed(providerSeed).requireIdentityPart("MID"),
            uuid = randomId().requireIdentityPart("provider UUID"),
            deviceCode = deviceCode().requireIdentityPart("device code"),
        )
    }
}

internal fun kugouMidFromProviderSeed(providerSeed: String): String {
    val digest = MessageDigest.getInstance("MD5")
        .digest(providerSeed.toByteArray(StandardCharsets.UTF_8))
    return BigInteger(1, digest).toString(10)
}

private fun String.requireIdentityPart(name: String): String = trim().also {
    require(it.isNotEmpty()) { "$name must be nonblank." }
}

interface InstallDeviceIdentityStore {
    val processAuthorityKey: String
        get() = "store-instance:${System.identityHashCode(this)}"

    fun load(): InstallDeviceIdentity?
    fun replace(identity: InstallDeviceIdentity)

    /**
     * Process-local atomic authority for the first durable installation identity. Android storage
     * overrides this with a file-path keyed process lock so separate store instances converge too.
     */
    fun getOrCreateAtomically(create: () -> InstallDeviceIdentity): InstallDeviceIdentity =
        synchronized(InstallDeviceIdentityProcessAuthority.lockFor(processAuthorityKey)) {
            load() ?: create().also(::replace)
        }

    fun updateAtomically(update: (InstallDeviceIdentity?) -> InstallDeviceIdentity): InstallDeviceIdentity =
        synchronized(InstallDeviceIdentityProcessAuthority.lockFor(processAuthorityKey)) {
            update(load()).also(::replace)
        }
}

data class LiteRegisteredDeviceAuthority(
    val mid: String,
    val dfid: String,
) {
    init {
        require(mid.isNotEmpty() && mid.all(Char::isDigit)) { "Lite registered MID must be decimal digits." }
        require(LiteDfidRules.isValid(dfid)) { "Lite registered DFID is invalid." }
    }
}

/**
 * Keeps the historical Lite auth JSON only for non-authoritative local fields while projecting the
 * source-verified registration MID/DFID into every loaded/persisted identity. Migration is
 * idempotent: the registration store remains the authority and an interrupted AtomicFile rewrite is
 * retried on the next load.
 */
class LiteRegistrationBackedIdentityStore(
    private val delegate: InstallDeviceIdentityStore,
    private val registeredAuthority: () -> LiteRegisteredDeviceAuthority?,
) : InstallDeviceIdentityStore {
    override val processAuthorityKey: String = "lite-registration-backed:${delegate.processAuthorityKey}"

    override fun getOrCreateAtomically(create: () -> InstallDeviceIdentity): InstallDeviceIdentity =
        synchronized(InstallDeviceIdentityProcessAuthority.lockFor(processAuthorityKey)) {
            load() ?: canonicalize(create()).let { canonical ->
                replace(canonical)
                // Publish only the committed identity, never the pre-registration factory result.
                load() ?: error("Persisted Lite identity missing after creation")
            }
        }

    override fun updateAtomically(update: (InstallDeviceIdentity?) -> InstallDeviceIdentity): InstallDeviceIdentity =
        synchronized(InstallDeviceIdentityProcessAuthority.lockFor(processAuthorityKey)) {
            val canonical = canonicalize(update(load()))
            replace(canonical)
            // The update path has the same publication requirement as first creation.
            load() ?: error("Persisted Lite identity missing after update")
        }

    override fun load(): InstallDeviceIdentity? = synchronized(lock) {
        val current = delegate.load() ?: return@synchronized null
        canonicalize(current).also { canonical ->
            if (canonical != current) delegate.replace(canonical)
        }
    }

    override fun replace(identity: InstallDeviceIdentity) = synchronized(lock) {
        delegate.replace(canonicalize(identity))
    }

    private fun canonicalize(identity: InstallDeviceIdentity): InstallDeviceIdentity {
        val authority = registeredAuthority() ?: return identity
        return identity.copy(mid = authority.mid, dfid = authority.dfid)
    }

    private companion object {
        val lock = Any()
    }
}

private object InstallDeviceIdentityProcessAuthority {
    private val locks = ConcurrentHashMap<String, Any>()

    fun lockFor(key: String): Any = locks.computeIfAbsent(key) { Any() }
}

class InstallDeviceIdentityOwner(
    private val store: InstallDeviceIdentityStore,
    private val factory: InstallDeviceIdentityFactory,
) {
    fun getOrCreate(): InstallDeviceIdentity = store.getOrCreateAtomically(factory::create)

    fun updateDfid(dfid: String): InstallDeviceIdentity {
        val normalized = dfid.also { require(LiteDfidRules.isValid(it)) { "Invalid device DFID." } }
        return store.updateAtomically { current ->
            (current ?: factory.create()).copy(dfid = normalized)
        }
    }
}

data class AccountCredentialEnvelope(
    val accountIdentity: AccountIdentity,
    val token: String,
    val vipToken: String? = null,
    val protocolProfile: String = "kugou-standard-android",
    val credentialVersion: Long,
) {
    init {
        require(token.isNotBlank()) { "Account token must be nonblank." }
        require(vipToken == null || vipToken.isNotBlank())
        require(protocolProfile.isNotBlank())
        require(credentialVersion >= 0L)
    }
}

class KugouSessionNamespace private constructor(
    internal val backend: KugouBackend,
    val storageToken: String,
) {
    override fun equals(other: Any?): Boolean =
        other is KugouSessionNamespace && backend == other.backend && storageToken == other.storageToken

    override fun hashCode(): Int = 31 * backend.hashCode() + storageToken.hashCode()

    override fun toString(): String = "KugouSessionNamespace(backend=$backend, storageToken=$storageToken)"

    companion object {
        val STANDARD = KugouSessionNamespace(KugouBackend.STANDARD, "standard")
        val LITE = KugouSessionNamespace(KugouBackend.LITE, "lite")

        internal fun fromBackend(backend: KugouBackend): KugouSessionNamespace = when (backend) {
            KugouBackend.STANDARD -> STANDARD
            KugouBackend.LITE -> LITE
        }

        fun fromStorageToken(token: String): KugouSessionNamespace? = when (token) {
            STANDARD.storageToken -> STANDARD
            LITE.storageToken -> LITE
            else -> null
        }
    }
}

interface AccountCredentialStore {
    fun load(): AccountCredentialEnvelope?
    fun replace(envelope: AccountCredentialEnvelope)
    fun clear()
}

interface NamespacedAccountCredentialStore : AccountCredentialStore {
    fun load(namespace: KugouSessionNamespace): AccountCredentialEnvelope?
    fun replace(namespace: KugouSessionNamespace, envelope: AccountCredentialEnvelope)
    fun clear(namespace: KugouSessionNamespace)
    fun snapshot(): Map<KugouSessionNamespace, AccountCredentialEnvelope>

    override fun load(): AccountCredentialEnvelope? = load(KugouSessionNamespace.STANDARD)

    override fun replace(envelope: AccountCredentialEnvelope) =
        replace(KugouSessionNamespace.STANDARD, envelope)

    override fun clear() = clear(KugouSessionNamespace.STANDARD)
}

@JvmInline
value class RuntimeSessionIncarnation internal constructor(val value: Long) {
    companion object {
        val LEGACY = RuntimeSessionIncarnation(0L)
        private val next = AtomicLong(0L)

        internal fun fresh(): RuntimeSessionIncarnation =
            RuntimeSessionIncarnation(next.incrementAndGet())
    }
}

data class SessionGeneration(
    val value: Long,
    val namespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
    val runtimeIncarnation: RuntimeSessionIncarnation = RuntimeSessionIncarnation.LEGACY,
)

class SessionGenerationAuthority(
    initialValue: Long = 0L,
    val namespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
    val runtimeIncarnation: RuntimeSessionIncarnation = RuntimeSessionIncarnation.fresh(),
) {
    private val generation = AtomicLong(initialValue)

    fun current(): SessionGeneration =
        SessionGeneration(generation.get(), namespace, runtimeIncarnation)

    fun advance(): SessionGeneration =
        SessionGeneration(generation.incrementAndGet(), namespace, runtimeIncarnation)

    fun isCurrent(candidate: SessionGeneration): Boolean =
        candidate.namespace == namespace &&
            candidate.runtimeIncarnation == runtimeIncarnation &&
            candidate.value == generation.get()
}

data class AuthenticatedDeviceContext(
    val mid: String,
    val uuid: String,
    val dfid: String?,
    val deviceCode: String,
)

fun interface AuthenticatedRequestExecutor {
    suspend fun execute(request: AuthenticatedRequest): AuthenticatedResponse
}

@JvmInline
value class AuthenticatedRequestPurpose(val value: String) {
    init {
        require(value.isNotBlank()) { "Authenticated request purpose must be nonblank." }
    }
}

data class AuthenticatedRequest(
    val backend: KugouBackend,
    val purpose: AuthenticatedRequestPurpose,
    val endpoint: String,
    val method: String = "GET",
    val query: Map<String, String> = emptyMap(),
    val body: String? = null,
    val binaryBody: ByteArray? = null,
)

data class AuthenticatedResponse(
    val statusCode: Int,
    val body: String,
    val bodyBytes: ByteArray? = null,
    val safeProviderHeaders: Map<String, String> = emptyMap(),
    val failureCategory: AuthFailureDiagnosticCategory? = null,
    val transportFailure: AuthFailure? = null,
    val automaticRecoveryAllowed: Boolean = false,
)

const val AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS = 409
const val AUTHENTICATED_RESPONSE_AUTHORITY_MISMATCH_STATUS = 409

internal fun authenticatedAuthorityMismatchResponse(): AuthenticatedResponse = AuthenticatedResponse(
    statusCode = AUTHENTICATED_RESPONSE_AUTHORITY_MISMATCH_STATUS,
    body = "Authenticated request backend does not match session authority.",
)

data class AuthenticatedRequestContext(
    val accountIdentity: AccountIdentity,
    val sessionGeneration: SessionGeneration,
    val provider: AccountProvider,
    val deviceContext: AuthenticatedDeviceContext,
    val executor: AuthenticatedRequestExecutor,
    val sessionNamespace: KugouSessionNamespace = KugouSessionNamespace.STANDARD,
)

sealed interface AuthFailure {
    data object Network : AuthFailure
    data object Timeout : AuthFailure
    data object RateLimited : AuthFailure
    data object InvalidResponse : AuthFailure
    data class ProviderFailure(val code: Int?, val message: String?) : AuthFailure
    data object InvalidCredentials : AuthFailure
    data object ChallengeExpired : AuthFailure
    data class RiskVerificationRequired(val eventId: String? = null) : AuthFailure
    data class DeviceValidationRequired(val eventId: String? = null) : AuthFailure
    data object SessionExpired : AuthFailure
    data object ReAuthRequired : AuthFailure
    data object SecureValidationUnavailable : AuthFailure
    data object ProviderSessionRevoked : AuthFailure
    data object RemoteDeviceKick : AuthFailure
    data object AccessDenied : AuthFailure
    data object AccountIdentityMismatch : AuthFailure
}

/** Closed, payload-free transport/auth category for debug diagnostics. */
enum class AuthFailureDiagnosticCategory {
    LOCAL_POLICY_REJECT,
    PROVIDER_HTTP_ERROR,
    CONNECTION,
    TLS,
    TIMEOUT,
    AUTH,
    SESSION,
    PROVIDER,
    OTHER,
}

sealed interface ProviderSessionInvalidation {
    data object Revoked : ProviderSessionInvalidation
    data object RemoteDeviceKick : ProviderSessionInvalidation
}

sealed interface AuthGatewayResult<out T> {
    data class Success<T>(val value: T) : AuthGatewayResult<T>
    data class Failure(
        val error: AuthFailure,
        val diagnosticCategory: AuthFailureDiagnosticCategory = error.diagnosticCategory(),
        val automaticRecoveryAllowed: Boolean = false,
    ) : AuthGatewayResult<Nothing>
}

fun AuthFailure.diagnosticCategory(): AuthFailureDiagnosticCategory = when (this) {
    AuthFailure.Network -> AuthFailureDiagnosticCategory.CONNECTION
    AuthFailure.Timeout -> AuthFailureDiagnosticCategory.TIMEOUT
    AuthFailure.InvalidCredentials,
    AuthFailure.ReAuthRequired,
    AuthFailure.AccessDenied,
    AuthFailure.AccountIdentityMismatch,
    -> AuthFailureDiagnosticCategory.AUTH
    AuthFailure.SessionExpired,
    AuthFailure.ProviderSessionRevoked,
    AuthFailure.RemoteDeviceKick,
    -> AuthFailureDiagnosticCategory.SESSION
    is AuthFailure.ProviderFailure,
    is AuthFailure.RiskVerificationRequired,
    is AuthFailure.DeviceValidationRequired,
    -> AuthFailureDiagnosticCategory.PROVIDER
    AuthFailure.RateLimited,
    AuthFailure.InvalidResponse,
    AuthFailure.ChallengeExpired,
    AuthFailure.SecureValidationUnavailable,
    -> AuthFailureDiagnosticCategory.OTHER
}

enum class QrChallengeStatus {
    Waiting,
    ScannedAwaitingConfirmation,
    Expired,
    Authorized,
}

data class QrLoginChallenge(
    val key: String,
    val qrPayload: String? = null,
    val authorityEpoch: Long = 0L,
) {
    init {
        require(key.isNotBlank())
        require(authorityEpoch >= 0L)
    }
}

internal enum class AuthCommitKind {
    RestoreValidation,
    NewLogin,
    QrAuthorization,
}

internal fun interface AuthCommitProbe {
    fun beforeCommit(kind: AuthCommitKind, candidateIdentity: AccountIdentity?)

    companion object {
        val None = AuthCommitProbe { _, _ -> }
    }
}

sealed interface QrPollResult {
    data object Waiting : QrPollResult
    data object ScannedAwaitingConfirmation : QrPollResult
    data object Expired : QrPollResult
    data class Authorized(val credential: AccountCredentialEnvelope) : QrPollResult
}

data class SmsSendReceipt(
    val resendAfterSeconds: Int? = null,
) {
    init {
        require(resendAfterSeconds == null || resendAfterSeconds >= 0)
    }
}

@JvmInline
value class MainlandChinaPhone private constructor(val digits: String) {
    companion object {
        fun parse(value: String): MainlandChinaPhone? {
            val normalized = value.filter(Char::isDigit)
            return normalized.takeIf {
                it.length == 11 && it[0] == '1' && it[1] in '3'..'9'
            }?.let(::MainlandChinaPhone)
        }
    }
}

data class DeviceRegistrationResult(val dfid: String) {
    init {
        require(LiteDfidRules.isValid(dfid)) { "Invalid device registration DFID." }
    }
}

interface SecureSessionValidator {
    val isConfiguredByEvidence: Boolean

    suspend fun validate(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope>

    data object Unavailable : SecureSessionValidator {
        override val isConfiguredByEvidence: Boolean = false

        override suspend fun validate(
            credential: AccountCredentialEnvelope,
            device: InstallDeviceIdentity,
        ): AuthGatewayResult<AccountCredentialEnvelope> =
            AuthGatewayResult.Failure(AuthFailure.SecureValidationUnavailable)
    }
}

interface AuthProviderGateway {
    suspend fun registerDevice(
        device: InstallDeviceIdentity,
        credential: AccountCredentialEnvelope? = null,
    ): AuthGatewayResult<DeviceRegistrationResult>

    suspend fun createQrChallenge(device: InstallDeviceIdentity): AuthGatewayResult<QrLoginChallenge>

    suspend fun pollQrChallenge(
        challenge: QrLoginChallenge,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<QrPollResult>

    suspend fun sendSmsCode(
        phone: MainlandChinaPhone,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<SmsSendReceipt>

    suspend fun loginBySms(
        phone: MainlandChinaPhone,
        verificationCode: String,
        device: InstallDeviceIdentity,
    ): AuthGatewayResult<AccountCredentialEnvelope>

    fun authenticatedExecutor(
        credential: AccountCredentialEnvelope,
        device: InstallDeviceIdentity,
    ): AuthenticatedRequestExecutor =
        AuthenticatedRequestExecutor {
            AuthenticatedResponse(501, "No accepted authenticated request policy is configured for this provider.")
        }

    fun cancelActiveRequests() = Unit
}

sealed interface ProductionAuthState {
    data object LoggedOut : ProductionAuthState
    data class Restoring(val accountIdentity: AccountIdentity) : ProductionAuthState
    data class Validating(val accountIdentity: AccountIdentity) : ProductionAuthState
    data class LoggedIn(val context: AuthenticatedRequestContext) : ProductionAuthState
    data class ValidationUnavailable(val accountIdentity: AccountIdentity, val error: AuthFailure) : ProductionAuthState
    data class ReAuthRequired(val accountIdentity: AccountIdentity?, val error: AuthFailure) : ProductionAuthState
    data class RiskVerificationRequired(val accountIdentity: AccountIdentity?, val error: AuthFailure) : ProductionAuthState
    data class DeviceValidationRequired(val accountIdentity: AccountIdentity?, val error: AuthFailure) : ProductionAuthState
    data class Error(val error: AuthFailure) : ProductionAuthState
}
