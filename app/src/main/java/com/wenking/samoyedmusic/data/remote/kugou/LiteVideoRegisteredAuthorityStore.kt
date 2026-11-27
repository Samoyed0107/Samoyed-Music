package com.wenking.samoyedmusic.data.remote.kugou

import android.content.Context
import android.app.Application
import com.wenking.samoyedmusic.core.lite.Lite529MidDeriver
import com.wenking.samoyedmusic.core.lite.SamoyedLiteRegistrationStore
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntimes
import java.security.MessageDigest

/**
 * Read-only VIDEO-1 projection of the accepted Samoyed-owned Lite 5.2.9 registration store.
 *
 * This reader shares Lite registration persistence, but can construct the
 * separate anonymous video request profile without registered DFID. It never
 * registers or grants content rights; the Provider still decides the source.
 */
internal class LiteVideoRegisteredAuthorityStore(
    context: Context,
) : LiteVideoRealPlaybackAuthorityProvider {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val authRuntime by lazy { ProductionAuthRuntimes.production(appContext as Application).lite }

    override fun current(): LiteVideoRealPlaybackAuthority? {
        val snapshot = prefs.all
        val identity = LiteVideoRegisteredIdentity(
            installUuid = (snapshot[KEY_INSTALL_UUID] as? String)
                ?: SamoyedLiteRegistrationStore(appContext).identity().installUuid,
            generation = (snapshot[KEY_GENERATION] as? Long) ?: 0L,
            recoveryGeneration = (snapshot[KEY_RECOVERY_GENERATION] as? Long) ?: 0L,
            credentialEpoch = (snapshot[KEY_CREDENTIAL_EPOCH] as? Long) ?: 0L,
            dfid = snapshot[KEY_DFID] as? String,
            mid = snapshot[KEY_MID] as? String,
            midProvenance = snapshot[KEY_MID_PROVENANCE] as? String,
        )
        val device = identity.toPlaybackAuthorityOrNull() ?: identity.toAnonymousPlaybackAuthorityOrNull()
            ?: return null
        val runtime = authRuntime
        val account = runtime.authenticatedRequestContext?.takeIf(runtime::isCurrent)
        val generation = runtime.currentSessionGeneration()
        return device.withLiteAccount(account, "${generation.runtimeIncarnation.value}:${generation.value}")
    }

    private companion object {
        const val PREFS = "samoyed_lite_registration_v1"
        const val KEY_INSTALL_UUID = "install_uuid"
        const val KEY_GENERATION = "generation"
        const val KEY_RECOVERY_GENERATION = "recovery_generation"
        const val KEY_CREDENTIAL_EPOCH = "credential_epoch"
        const val KEY_DFID = "dfid"
        const val KEY_MID = "mid"
        const val KEY_MID_PROVENANCE = "mid_provenance"
    }
}

internal data class LiteVideoRegisteredIdentity(
    val installUuid: String?,
    val generation: Long,
    val credentialEpoch: Long,
    val dfid: String?,
    val mid: String?,
    val midProvenance: String?,
    val recoveryGeneration: Long = 0L,
)

internal fun LiteVideoRegisteredIdentity.toPlaybackAuthorityOrNull(): LiteVideoRealPlaybackAuthority? {
    val uuid = installUuid?.takeIf(String::isNotBlank) ?: return null
    val registeredMid = mid?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
    val registeredDfid = dfid?.takeIf {
        it.isNotEmpty() && it.length <= 256 && it != "-" &&
            it.none { character ->
                character.isWhitespace() ||
                    Character.getType(character) in LITE_REGISTERED_DFID_FORBIDDEN_TYPES
            }
    } ?: return null
    // Existing own MID/DFID can be checked by Provider directly. The local
    // provenance string is bookkeeping, not a server authorization token.
    val effectiveGeneration = maxOf(generation, recoveryGeneration)
    if (effectiveGeneration < 0L || credentialEpoch < 0L) return null

    return LiteVideoRealPlaybackAuthority(
        deviceContext = LiteVideoDeviceContext(
            backend = LiteVideoBackend.LITE,
            kind = LiteVideoContextKind.REGISTERED_LITE_529,
            endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            mid = registeredMid,
            dfid = registeredDfid,
        ),
        namespace = "samoyed-lite-529:$uuid:${liteVideoCredentialFingerprint(uuid, credentialEpoch, generation, recoveryGeneration, registeredMid, registeredDfid)}",
        namespaceEpoch = effectiveGeneration,
        credentialSubject = uuid,
        credentialEpoch = credentialEpoch,
    )
}

internal fun LiteVideoRegisteredIdentity.toAnonymousPlaybackAuthorityOrNull(): LiteVideoRealPlaybackAuthority? {
    val uuid = installUuid?.takeIf(String::isNotBlank) ?: return null
    // Accepted anonymous Lite profile uses a deterministic, protocol-derived
    // privacy-denied MID and dfid='-'. No completed registration is required.
    val anonymousMid = (if (midProvenance == SOURCE_VERIFIED_MID_PROVENANCE) mid else null)
        ?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
        ?: Lite529MidDeriver.privacyDenied()
    val effectiveGeneration = maxOf(generation, recoveryGeneration)
    if (effectiveGeneration < 0L || credentialEpoch < 0L) return null
    // Anonymous video is independent. It yields only to a *fully constructible*
    // registered authority; a stray DFID with invalid/missing MID must not suppress
    // a legitimate anonymous public request.
    if (toPlaybackAuthorityOrNull() != null) return null

    return LiteVideoRealPlaybackAuthority(
        deviceContext = LiteVideoDeviceContext(
            backend = LiteVideoBackend.LITE,
            kind = LiteVideoContextKind.ANONYMOUS_LITE_529,
            endpointProfile = LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            mid = anonymousMid,
            dfid = "-",
        ),
        namespace = "samoyed-lite-529-anonymous:$uuid:${liteVideoCredentialFingerprint(uuid, credentialEpoch, generation, recoveryGeneration, anonymousMid, "-")}",
        namespaceEpoch = effectiveGeneration,
        credentialSubject = uuid,
        credentialEpoch = credentialEpoch,
    )
}

private const val SOURCE_VERIFIED_MID_PROVENANCE = "SOURCE_VERIFIED_SAMOYED"

/** Content-bound, non-reversible namespace revision; raw credentials never enter navigation. */
private fun liteVideoCredentialFingerprint(
    uuid: String, epoch: Long, generation: Long, recoveryGeneration: Long, mid: String, dfid: String,
): String {
    val bytes = "$uuid\u0000$epoch\u0000$generation\u0000$recoveryGeneration\u0000$mid\u0000$dfid".toByteArray(Charsets.UTF_8)
    return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
private val LITE_REGISTERED_DFID_FORBIDDEN_TYPES = setOf(
    Character.CONTROL.toInt(),
    Character.FORMAT.toInt(),
    Character.SURROGATE.toInt(),
    Character.PRIVATE_USE.toInt(),
    Character.UNASSIGNED.toInt(),
)
