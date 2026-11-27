package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import android.content.Context
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.lite.Lite529MidDeriver
import com.wenking.samoyedmusic.core.remote.*
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import com.wenking.samoyedmusic.diagnostics.PlaybackDiagnosticAttempt
import com.wenking.samoyedmusic.diagnostics.LiteAudioPlaybackDiagnostics

/** Read-only Free request context, including unregistered anonymous requests. */
internal data class LiteAudioRegistrationSnapshot(
    val installKey: String,
    val credentialEpoch: Long,
    val generation: Long,
    val dfidPresent: Boolean,
    val sourceVerifiedMid: Boolean,
    val credentialBindingSha256: String = "",
)

internal data class LiteAudioRegistrationCredentials(
    val snapshot: LiteAudioRegistrationSnapshot,
    val namespace: OwnKugouLiteAudioNamespaceBinding,
)

internal fun readExistingLiteAudioRegistration(context: Context): LiteAudioRegistrationSnapshot? =
    readExistingLiteAudioRegistrationCredentials(context)?.snapshot

internal fun readExistingLiteAudioRegistrationCredentials(context: Context): LiteAudioRegistrationCredentials? {
    val prefs = context.getSharedPreferences("samoyed_lite_registration_v1", Context.MODE_PRIVATE)
    val install = prefs.getString("install_uuid", null).orEmpty()
    val existingMid = prefs.getString("mid", null)
        ?.takeIf { it.matches(Regex("[0-9]{15,42}")) }
    val mid = existingMid ?: Lite529MidDeriver.privacyDenied()
    // Do not pair a persisted DFID with a replacement MID. Anonymous values are request-local;
    // only a real Provider challenge may trigger the existing registration coordinator.
    val dfid = prefs.getString("dfid", null)
        ?.takeIf { existingMid != null && it.isNotBlank() && it.none(Char::isISOControl) }
        ?: "-"
    val epoch = prefs.getLong("credential_epoch", 0)
    val generation = maxOf(prefs.getLong("generation", 0), prefs.getLong("recovery_generation", 0))
    val credentialBinding = sha256("$install\u0000$epoch\u0000$generation\u0000$mid\u0000$dfid")
    val snapshot = LiteAudioRegistrationSnapshot(
        installKey = install,
        credentialEpoch = epoch,
        generation = generation,
        dfidPresent = dfid != "-",
        sourceVerifiedMid = existingMid != null && prefs.getString("mid_provenance", null) == "SOURCE_VERIFIED_SAMOYED",
        credentialBindingSha256 = credentialBinding,
    )
    return runCatching {
        LiteAudioRegistrationCredentials(snapshot, OwnKugouLiteAudioNamespaceBinding(mid, dfid))
    }.getOrNull()
}

/** Provider output after strict wire admission; raw Provider response bytes are never retained here. */
internal data class LiteQualifiedAudioSource(
    val identity: RemotePlaybackSourceIdentity,
    val remoteBinding: KugouRemoteBinding,
    val fileHash: String,
    val registration: LiteAudioRegistrationSnapshot,
    val uri: String,
    val quality: AudioQuality,
    val expiresAtElapsedMs: Long,
)

internal sealed interface LiteQualifiedAudioSourceProviderResult {
    data class Success(val source: LiteQualifiedAudioSource) : LiteQualifiedAudioSourceProviderResult
    data class Failure(val failure: RemotePlaybackSourceFailure) : LiteQualifiedAudioSourceProviderResult
}

internal fun interface LiteQualifiedAudioSourceProvider {
    suspend fun resolve(
        request: RemotePlaybackSourceRequest,
        credentials: LiteAudioRegistrationCredentials,
    ): LiteQualifiedAudioSourceProviderResult
}

internal class KugouLitePlaybackSourceRepository(
    private val credentials: () -> LiteAudioRegistrationCredentials?,
    private val elapsedMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val provider: LiteQualifiedAudioSourceProvider? = null,
    private val sourceUriPolicy: (String) -> Boolean = String::isRestrictedLiteAudioUri,
) : RemotePlaybackSourceRepository {
    override suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult {
        val attempt = currentCoroutineContext()[PlaybackDiagnosticAttempt]
        fun mark(stage: LiteAudioPlaybackDiagnostics.Stage) = LiteAudioPlaybackDiagnostics.emit(attempt, stage)
        val binding = request.remoteBinding
        if (binding?.provenance != KugouBackendProvenance.Known(KugouBackend.LITE) ||
            !identityMatches(request, binding) ||
            request.fileHash?.matches(Regex("[0-9a-fA-F]{32}")) != true
        ) {
            mark(LiteAudioPlaybackDiagnostics.Stage.IDENTITY_INVALID)
            return failure(RemotePlaybackSourceFailure.InvalidSource("Lite audio identity is unqualified."))
        }
        mark(LiteAudioPlaybackDiagnostics.Stage.IDENTITY_VALID)
        if ((request.requestedQuality ?: AudioQuality.Standard) != AudioQuality.Standard) {
            mark(LiteAudioPlaybackDiagnostics.Stage.REQUEST_REJECTED)
            return failure(RemotePlaybackSourceFailure.Unavailable("Requested Lite audio quality is not independently qualified."))
        }
        val captured = credentials()
            ?: run {
                mark(LiteAudioPlaybackDiagnostics.Stage.CREDENTIAL_MISSING)
                return failure(RemotePlaybackSourceFailure.SourceMissing)
            }
        mark(LiteAudioPlaybackDiagnostics.Stage.CREDENTIAL_AVAILABLE)
        val port = provider ?: run {
            mark(LiteAudioPlaybackDiagnostics.Stage.PROVIDER_MISSING)
            return failure(RemotePlaybackSourceFailure.SourceMissing)
        }
        val candidate = when (val providerResult = port.resolve(request, captured)) {
            is LiteQualifiedAudioSourceProviderResult.Success -> providerResult.source.also { mark(LiteAudioPlaybackDiagnostics.Stage.PROVIDER_ACCEPTED) }
            is LiteQualifiedAudioSourceProviderResult.Failure -> {
                mark(LiteAudioPlaybackDiagnostics.Stage.SOURCE_REJECTED)
                return failure(providerResult.failure)
            }
        }
        val current: () -> Boolean = {
            credentials()?.snapshot == captured.snapshot && elapsedMs() < candidate.expiresAtElapsedMs
        }
        val leaseCurrent = current()
        val identityQualified = candidate.registration == captured.snapshot &&
            candidate.identity == request.identity && candidate.remoteBinding == binding &&
            candidate.fileHash.equals(request.fileHash, ignoreCase = true) &&
            candidate.quality == AudioQuality.Standard
        if (!leaseCurrent || !identityQualified || !sourceUriPolicy(candidate.uri)) {
            mark(when {
                !leaseCurrent -> LiteAudioPlaybackDiagnostics.Stage.LEASE_EXPIRED
                !identityQualified -> LiteAudioPlaybackDiagnostics.Stage.SOURCE_REJECTED
                else -> LiteAudioPlaybackDiagnostics.Stage.URI_REJECTED
            })
            return failure(RemotePlaybackSourceFailure.InvalidSource("Lite audio source qualification expired or mismatched."))
        }
        mark(LiteAudioPlaybackDiagnostics.Stage.LEASE_VALID)
        val guard = object : RemotePlaybackSourceGuard {
            private val retired = java.util.concurrent.atomic.AtomicBoolean(false)
            private val activePlayback = java.util.concurrent.atomic.AtomicBoolean(false)
            override val exactUri: String = candidate.uri

            @Synchronized
            override fun isCurrent(): Boolean {
                if (retired.get()) return false
                if (credentials()?.snapshot != captured.snapshot) retired.set(true)
                if (!activePlayback.get() && elapsedMs() >= candidate.expiresAtElapsedMs) {
                    retired.set(true)
                }
                return !retired.get()
            }

            @Synchronized
            override fun activateForPlayback(): Boolean {
                if (!isCurrent()) return false
                activePlayback.set(true)
                return if (credentials()?.snapshot != captured.snapshot) {
                    retired.set(true)
                    false
                } else {
                    true
                }
            }

            override fun retire() {
                retired.set(true)
            }
        }
        mark(LiteAudioPlaybackDiagnostics.Stage.SOURCE_ACCEPTED)
        return RemotePlaybackSourceResult.Success(
            RemotePlayableSource(candidate.uri, candidate.quality, guard = guard),
        )
    }

    private fun failure(reason: RemotePlaybackSourceFailure) = RemotePlaybackSourceResult.Failure(reason)

    companion object {
        fun production(context: Context): KugouLitePlaybackSourceRepository =
            KugouLitePlaybackSourceRepository(
                credentials = { readExistingLiteAudioRegistrationCredentials(context) },
                provider = KugouLiteProductionAudioSourceProvider(),
            )

        fun offline(context: Context): KugouLitePlaybackSourceRepository =
            KugouLitePlaybackSourceRepository(
                credentials = { readExistingLiteAudioRegistrationCredentials(context) },
                provider = null,
            )
    }
}

private fun identityMatches(request: RemotePlaybackSourceRequest, binding: KugouRemoteBinding): Boolean =
    when (val identity = request.identity) {
        is RemotePlaybackSourceIdentity.CanonicalCatalog ->
            binding.nativeIdentity.role == KugouNativeIdentityRole.MIX_SONG_ID &&
                binding.nativeIdentity.value == identity.catalogRef.nativeId
        is RemotePlaybackSourceIdentity.KugouProviderNative ->
            binding.nativeIdentity.role == KugouNativeIdentityRole.ALBUM_AUDIO_ID &&
                binding.nativeIdentity.value == identity.albumAudioId
    }

internal fun String.isRestrictedLiteAudioUri(): Boolean {
    if (isBlank() || this != trim() || any { it.isWhitespace() || it.isISOControl() }) return false
    val parsed = runCatching { URI(this) }.getOrNull() ?: return false
    if (parsed.rawUserInfo != null || parsed.rawFragment != null || parsed.host.isNullOrBlank()) return false
    val host = parsed.host.lowercase()
    val rawPath = parsed.rawPath ?: return false
    if (!rawPath.startsWith("/")) return false
    if (parsed.scheme == "https") {
        return (host == "kugou.com" || host.endsWith(".kugou.com")) &&
            parsed.port in setOf(-1, 443)
    }
    return parsed.scheme == "http" &&
        host in LITE_FREE_HTTP_MEDIA_HOSTS &&
        parsed.port in setOf(-1, 80)
}

private val LITE_FREE_HTTP_MEDIA_HOSTS = setOf(
    "fsandroid.kugou.com",
    "fsandroid.tx.kugou.com",
    "fsmobile.kugou.com",
    "fsmobile.tx.kugou.com",
    "fs.youthandroid2.kugou.com",
    "fs.youthandroid.kugou.com",
)

/** Routing is chosen once from the queue entry; a Lite failure can never invoke Standard. */
internal class BackendBoundAudioSourceRepository(
    private val standard: RemotePlaybackSourceRepository,
    private val lite: RemotePlaybackSourceRepository,
) : RemotePlaybackSourceRepository {
    override suspend fun resolve(request: RemotePlaybackSourceRequest): RemotePlaybackSourceResult =
        when (request.remoteBinding?.provenance?.backendOrNull) {
            KugouBackend.LITE -> lite.resolve(request)
            KugouBackend.STANDARD, null -> standard.resolve(request)
        }
}

private fun sha256(value: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
