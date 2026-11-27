package com.wenking.samoyedmusic.feature.download

import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import java.net.URI
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

enum class VipPreparationState {
    NotRequired, Preparing, SuccessReported, Rejected, Unknown, ExactSourceAvailable,
}

enum class VipPreparationTrigger { ConfirmedDownload, Picker, SourceProbe, Playback, BackgroundRefresh }

/** Non-secret account scope and process/session fence. Never contains a credential or grant. */
data class VipPreparationAuthority(val accountNamespace: String, val sessionFence: String) {
    init { require(accountNamespace.matches(DIGEST) && sessionFence.matches(DIGEST)) }

    companion object {
        private val processEpoch = UUID.randomUUID().toString()

        fun from(context: AuthenticatedRequestContext): VipPreparationAuthority? {
            if (context.sessionNamespace != KugouSessionNamespace.STANDARD ||
                context.sessionGeneration.namespace != KugouSessionNamespace.STANDARD) return null
            val account = preparationDigest("STANDARD", context.accountIdentity.provider.name,
                context.accountIdentity.nativeUserId.trim())
            val generation = context.sessionGeneration
            return VipPreparationAuthority(account, preparationDigest(account, processEpoch,
                generation.value.toString(), generation.runtimeIncarnation.value.toString()))
        }
    }
}

/** Resource hash comes from the requested Download capability, not a playback or guessed hash. */
data class VipPreparationTarget(
    val request: DownloadRequestIdentity,
    val albumAudioId: String,
    val resourceHash: String,
    val displayName: String? = null,
    val albumId: String? = null,
) {
    init {
        require(request.backendProvenance == KugouBackendProvenance.Known(KugouBackend.STANDARD))
        require(request.songRef?.provider == RemoteCatalogProvider.Kugou && request.nativeAlbum == null)
        require(albumAudioId.matches(Regex("[1-9][0-9]*")))
        require(resourceHash.matches(Regex("[0-9a-f]{32}")))
    }
}

data class VipPreparationBinding(val target: VipPreparationTarget, val authority: VipPreparationAuthority) {
    /** Session is excluded ONLY to prevent uncertain operations being resent after a new login. */
    val key: String get() = preparationDigest("STANDARD", authority.accountNamespace,
        target.request.stableId, target.albumAudioId, target.resourceHash)
}

data class VipDownloadIntent(
    val target: VipPreparationTarget,
    val authority: VipPreparationAuthority,
    val trigger: VipPreparationTrigger,
)

enum class VipPreparationOperationResult { SuccessReported, Rejected, Unknown }

sealed interface VipPreparationDispatchOutcome {
    data class Attempted(val result: VipPreparationOperationResult) : VipPreparationDispatchOutcome
    data object ProvenNotDispatched : VipPreparationDispatchOutcome
}

/** Potentially side-effecting. No production HTTP implementation is supplied by R29. */
interface StandardVipPreparationPort {
    val supported: Boolean
    /** Pure contract decision. Generic ProviderFailure/signing errors are not preparation authority. */
    fun isPreparationRequired(binding: VipPreparationBinding, failure: DownloadSourceFailure): Boolean = false
    suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult
    suspend fun prepareWithDispatchProof(binding: VipPreparationBinding): VipPreparationDispatchOutcome =
        VipPreparationDispatchOutcome.Attempted(prepare(binding))
}

object UnsupportedVipPreparationPort : StandardVipPreparationPort {
    override val supported = false
    override suspend fun prepare(binding: VipPreparationBinding): VipPreparationOperationResult =
        error("A supported Provider preparation contract has not been installed.")
}

data class VipPreparationRecord(val sessionFence: String, val state: VipPreparationState)
data class VipPreparationReservation(val acquired: Boolean, val record: VipPreparationRecord)

interface VipPreparationLedger {
    fun read(key: String): VipPreparationRecord?
    /** Atomically persists Preparing BEFORE allowing an operation. Existing rows are never evicted. */
    fun reserve(key: String, sessionFence: String): VipPreparationReservation
    fun finish(key: String, sessionFence: String, state: VipPreparationState)
    /** Removes an unattempted Preparing reservation only when proven no remote dispatch occurred. */
    fun abandonUnattempted(key: String, sessionFence: String) {}
}

enum class VipPreparationReason {
    None, NotConfirmed, Unsupported, StaleAuthority, SourceUnavailable, SourceMismatch,
    LedgerUnavailable, UncertainOperation, ProviderRejected,
}

data class VipPreparationDecision(val state: VipPreparationState, val reason: VipPreparationReason)

/** Owns explicit download preparation only. Source repositories, picker and transfer cannot call it. */
class StandardVipDownloadPreparation(
    private val sources: DownloadSourceRepository,
    private val port: StandardVipPreparationPort,
    private val ledger: VipPreparationLedger,
    private val isCurrent: (VipPreparationAuthority) -> Boolean,
    private val timeoutMillis: Long = 10_000,
) {
    init { require(timeoutMillis > 0) }

    suspend fun confirm(
        intent: VipDownloadIntent,
        onState: (VipPreparationState) -> Unit = {},
        admit: suspend (DownloadSourceDescriptor) -> Unit = {},
    ): VipPreparationDecision {
        fun decision(state: VipPreparationState, reason: VipPreparationReason) =
            VipPreparationDecision(state, reason)
        if (intent.trigger != VipPreparationTrigger.ConfirmedDownload) {
            return decision(VipPreparationState.NotRequired, VipPreparationReason.NotConfirmed)
        }
        if (!isCurrent(intent.authority)) {
            return decision(VipPreparationState.Unknown, VipPreparationReason.StaleAuthority)
        }
        val initial = resolve(intent.target.request)
        if (!isCurrent(intent.authority)) {
            return decision(VipPreparationState.Unknown, VipPreparationReason.StaleAuthority)
        }
        if (initial is DownloadSourceResult.Success) {
            if (!initial.descriptor.matchesExact(intent.target)) {
                return decision(VipPreparationState.NotRequired, VipPreparationReason.SourceMismatch)
            }
            onState(VipPreparationState.NotRequired)
            return admitExact(intent, initial.descriptor, onState, admit)
        }
        if (!port.supported) return decision(VipPreparationState.NotRequired, VipPreparationReason.Unsupported)
        // Only a supported operation contract can classify an unavailable source as preparable.
        val failure = (initial as DownloadSourceResult.Failure).failure
        val binding = VipPreparationBinding(intent.target, intent.authority)
        val required = try {
            port.isPreparationRequired(binding, failure)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { false }
        if (!required) return decision(VipPreparationState.NotRequired, VipPreparationReason.SourceUnavailable)
        val reservation = try {
            ledger.reserve(binding.key, binding.authority.sessionFence)
        } catch (_: Exception) {
            return decision(VipPreparationState.Unknown, VipPreparationReason.LedgerUnavailable)
        }
        var state = reservation.record.state
        if (!reservation.acquired) {
            if (reservation.record.sessionFence != intent.authority.sessionFence ||
                state == VipPreparationState.Preparing || state == VipPreparationState.Unknown
            ) return decision(VipPreparationState.Unknown, VipPreparationReason.UncertainOperation)
            if (state == VipPreparationState.Rejected) {
                return decision(state, VipPreparationReason.ProviderRejected)
            }
            // SuccessReported allows read-only source revalidation, never another operation.
            if (state != VipPreparationState.SuccessReported) {
                return decision(VipPreparationState.Unknown, VipPreparationReason.UncertainOperation)
            }
        } else {
            onState(VipPreparationState.Preparing)
            if (!port.supported) {
                return decision(VipPreparationState.Unknown, VipPreparationReason.Unsupported)
            }
            if (!isCurrent(intent.authority)) {
                return decision(VipPreparationState.Unknown, VipPreparationReason.StaleAuthority)
            }
            val outcome = try {
                withTimeout(timeoutMillis) { port.prepareWithDispatchProof(binding) }
            } catch (_: TimeoutCancellationException) {
                VipPreparationDispatchOutcome.Attempted(VipPreparationOperationResult.Unknown)
            } catch (cancelled: CancellationException) {
                // Durable Preparing already blocks retries after Activity/process cancellation.
                throw cancelled
            } catch (_: Exception) {
                VipPreparationDispatchOutcome.Attempted(VipPreparationOperationResult.Unknown)
            }
            if (outcome == VipPreparationDispatchOutcome.ProvenNotDispatched) {
                try {
                    ledger.abandonUnattempted(binding.key, binding.authority.sessionFence)
                } catch (_: Exception) {
                    return decision(VipPreparationState.Unknown, VipPreparationReason.LedgerUnavailable)
                }
                return decision(VipPreparationState.Unknown, VipPreparationReason.UncertainOperation)
            }
            val operation = (outcome as VipPreparationDispatchOutcome.Attempted).result
            state = when (operation) {
                VipPreparationOperationResult.SuccessReported -> VipPreparationState.SuccessReported
                VipPreparationOperationResult.Rejected -> VipPreparationState.Rejected
                VipPreparationOperationResult.Unknown -> VipPreparationState.Unknown
            }
            try {
                ledger.finish(binding.key, binding.authority.sessionFence, state)
            } catch (_: Exception) {
                return decision(VipPreparationState.Unknown, VipPreparationReason.LedgerUnavailable)
            }
            onState(state)
        }
        if (!isCurrent(intent.authority)) {
            return decision(VipPreparationState.Unknown, VipPreparationReason.StaleAuthority)
        }
        if (state != VipPreparationState.SuccessReported) return decision(state,
            if (state == VipPreparationState.Rejected) VipPreparationReason.ProviderRejected
            else VipPreparationReason.UncertainOperation)
        val final = resolve(intent.target.request)
        if (!isCurrent(intent.authority)) return decision(VipPreparationState.Unknown, VipPreparationReason.StaleAuthority)
        if (final !is DownloadSourceResult.Success) return decision(state, VipPreparationReason.SourceUnavailable)
        if (!final.descriptor.matchesExact(intent.target)) return decision(state, VipPreparationReason.SourceMismatch)
        return admitExact(intent, final.descriptor, onState, admit)
    }

    private suspend fun resolve(request: DownloadRequestIdentity): DownloadSourceResult = try {
        sources.resolve(request)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        DownloadSourceResult.Failure(DownloadSourceFailure.InvalidResponse)
    }

    private suspend fun admitExact(
        intent: VipDownloadIntent,
        source: DownloadSourceDescriptor,
        onState: (VipPreparationState) -> Unit,
        admit: suspend (DownloadSourceDescriptor) -> Unit,
    ): VipPreparationDecision {
        onState(VipPreparationState.ExactSourceAvailable)
        if (!isCurrent(intent.authority)) {
            return VipPreparationDecision(VipPreparationState.Unknown, VipPreparationReason.StaleAuthority)
        }
        admit(source)
        return VipPreparationDecision(VipPreparationState.ExactSourceAvailable, VipPreparationReason.None)
    }
}

internal fun DownloadSourceDescriptor.matchesExact(target: VipPreparationTarget): Boolean {
    return matchesExact(target.request, target.resourceHash)
}

internal fun DownloadSourceDescriptor.matchesExact(request: DownloadRequestIdentity, resourceHash: String): Boolean {
    val quality = request.requestedQuality
    if (quality == AudioQuality.Unknown) return false
    val validContainer = when (containerFamily) {
        DownloadContainerFamily.Mp3 -> extension.equals("mp3", ignoreCase = true)
        DownloadContainerFamily.Flac -> extension.equals("flac", ignoreCase = true)
        DownloadContainerFamily.ProviderOriginal -> extension.trim().lowercase() in setOf(
            "m4a", "aac", "ogg", "oga", "opus", "wav", "wma",
        )
        DownloadContainerFamily.Unknown -> extension.isBlank()
    }
    return requestIdentity == request && requestedQuality == quality && resolvedQuality == quality &&
        providerRenditionHash.equals(resourceHash, ignoreCase = true) && !providerFallback &&
        validContainer &&
        (expectedFileSize == null || expectedFileSize > 0) && sourceCandidates.isNotEmpty() &&
        sourceCandidates.all { candidate ->
            try {
                val uri = URI(candidate)
                val scheme = uri.scheme?.lowercase()
                val host = uri.host?.lowercase()?.takeIf(String::isNotBlank) ?: return@all false
                (scheme == "https" || (scheme == "http" && host in STANDARD_PREPARATION_HTTP_MEDIA_HOSTS)) &&
                    uri.userInfo == null && uri.fragment == null
            } catch (_: Exception) { false }
        }
}

private val STANDARD_PREPARATION_HTTP_MEDIA_HOSTS = setOf(
    "fsandroid.kugou.com",
    "fsandroid.tx.kugou.com",
    "fsmobile.kugou.com",
    "fsmobile.tx.kugou.com",
    "fs.youthandroid2.kugou.com",
    "fs.youthandroid.kugou.com",
)

internal fun preparationDigest(vararg fields: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    fields.forEach { field ->
        val bytes = field.toByteArray(Charsets.UTF_8)
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private val DIGEST = Regex("[0-9a-f]{64}")
