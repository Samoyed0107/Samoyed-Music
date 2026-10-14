package com.wenking.samoyedmusic.data.remote.kugou

import android.content.Context
import java.security.MessageDigest

/**
 * Read-only VIDEO-1 projection of the accepted Samoyed-owned Lite 5.2.9 registration store.
 *
 * This reader shares the accepted Audio registration persistence contract. It never registers,
 * mutates, resets, or invents credentials. Missing or partial state is not playback authority.
 */
internal class LiteVideoRegisteredAuthorityStore(
    context: Context,
) : LiteVideoRealPlaybackAuthorityProvider {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun current(): LiteVideoRealPlaybackAuthority? {
        val snapshot = prefs.all
        val identity = LiteVideoRegisteredIdentity(
            installUuid = snapshot[KEY_INSTALL_UUID] as? String,
            generation = (snapshot[KEY_GENERATION] as? Long) ?: 0L,
            recoveryGeneration = (snapshot[KEY_RECOVERY_GENERATION] as? Long) ?: 0L,
            credentialEpoch = (snapshot[KEY_CREDENTIAL_EPOCH] as? Long) ?: 0L,
            dfid = snapshot[KEY_DFID] as? String,
            mid = snapshot[KEY_MID] as? String,
            midProvenance = snapshot[KEY_MID_PROVENANCE] as? String,
        )
        return identity.toPlaybackAuthorityOrNull() ?: identity.toAnonymousPlaybackAuthorityOrNull()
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
    if (midProvenance != SOURCE_VERIFIED_MID_PROVENANCE) return null
    val effectiveGeneration = maxOf(generation, recoveryGeneration)
    if (effectiveGeneration <= 0L || credentialEpoch < 0L) return null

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
    val anonymousMid = mid?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
    if (midProvenance != SOURCE_VERIFIED_MID_PROVENANCE) return null
    val effectiveGeneration = maxOf(generation, recoveryGeneration)
    if (effectiveGeneration <= 0L || credentialEpoch < 0L) return null
    if (!dfid.isNullOrBlank() && dfid != "-") return null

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
