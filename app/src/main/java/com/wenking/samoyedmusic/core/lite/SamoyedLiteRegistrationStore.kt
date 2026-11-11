package com.wenking.samoyedmusic.core.lite

import android.content.Context
import java.util.UUID

/**
 * Samoyed-owned Lite registration state. The install UUID is internal state; it is not the
 * Provider MID. Current product ownership is one Android application process.
 */
class SamoyedLiteRegistrationStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Only a durably recorded, never-dispatched attempt may be recovered without Provider proof. */
    fun productionRegistrationState(): LiteRegistrationState = synchronized(PROCESS_LOCK) {
        val current = readIdentityLocked() ?: return@synchronized LiteRegistrationState.READY
        if (current.dfid != null && LiteDfidRules.isValid(current.dfid) &&
            current.mid?.matches(Regex("[0-9]{15,42}")) == true &&
            current.midProvenance == MidProvenance.SOURCE_VERIFIED_SAMOYED
        ) return@synchronized LiteRegistrationState.REGISTERED
        if (current.dfid != null) return@synchronized LiteRegistrationState.INVALID_REGISTRATION
        if (!prefs.getBoolean(KEY_SPENT, false)) return@synchronized LiteRegistrationState.READY
        when (prefs.getString(KEY_ATTEMPT_PHASE, null)) {
            PHASE_PREPARING -> LiteRegistrationState.PROVEN_UNSENT
            PHASE_DISPATCH_CLAIMED -> LiteRegistrationState.REMOTE_OUTCOME_UNKNOWN
            else -> LiteRegistrationState.LEGACY_ATTEMPT_UNKNOWN
        }
    }

    /** Retire a proven unsent attempt; preserve owned MID/install identity and all account data. */
    fun recoverProvenUnsent(): Boolean = synchronized(PROCESS_LOCK) {
        if (productionRegistrationState() != LiteRegistrationState.PROVEN_UNSENT) return@synchronized false
        val current = readIdentityLocked() ?: return@synchronized false
        if (current.generation == Long.MAX_VALUE) return@synchronized false
        prefs.edit()
            .putLong(KEY_GENERATION, current.generation + 1L)
            .putBoolean(KEY_SPENT, false)
            .remove(KEY_ATTEMPT_PHASE)
            .remove(KEY_REQUEST_TOKEN)
            .remove(KEY_REQUEST_EPOCH)
            .remove(KEY_REQUEST_P_SHA256)
            .remove(KEY_REQUEST_SIGNATURE)
            .remove(KEY_REQUEST_BODY_SHA256)
            .commit()
    }

    fun identity(): LiteInstallIdentity = synchronized(PROCESS_LOCK) {
        readIdentityLocked() ?: createIdentityLocked()
    }

    fun ensureSourceVerifiedMid(mid: String): LiteInstallIdentity = synchronized(PROCESS_LOCK) {
        require(mid.isNotEmpty() && mid.all(Char::isDigit)) { "Provider MID must be decimal digits" }
        val current = readIdentityLocked() ?: createIdentityLocked()
        if (current.midProvenance == MidProvenance.SOURCE_VERIFIED_SAMOYED && current.mid != mid) {
            throw IllegalStateException("Source-verified MID changed within one Lite install")
        }
        if (current.mid == mid && current.midProvenance == MidProvenance.SOURCE_VERIFIED_SAMOYED) {
            return@synchronized current
        }
        check(
            prefs.edit()
                .putString(KEY_MID, mid)
                .putString(KEY_MID_PROVENANCE, MidProvenance.SOURCE_VERIFIED_SAMOYED.name)
                .commit()
        ) { "Unable to persist source-verified Lite MID" }
        readIdentityLocked() ?: error("Lite identity disappeared after MID commit")
    }

    /** Spend before native/request/transport work. Crash or unknown outcome intentionally stays spent. */
    fun beginOneShot(protocolMid: String): LiteAttempt = synchronized(PROCESS_LOCK) {
        val identity = ensureSourceVerifiedMid(protocolMid)
        check(identity.dfid == null) { "Lite registration already has an accepted DFID" }
        check(!prefs.getBoolean(KEY_SPENT, false)) { "Lite registration attempt already spent" }
        check(identity.generation < Long.MAX_VALUE) { "Lite registration generation exhausted" }
        val generation = identity.generation + 1L
        val token = UUID.randomUUID().toString()
        check(
            prefs.edit()
                .putLong(KEY_GENERATION, generation)
                .putBoolean(KEY_SPENT, true)
                .putString(KEY_ATTEMPT_PHASE, PHASE_PREPARING)
                .putString(KEY_REQUEST_TOKEN, token)
                .putLong(KEY_REQUEST_EPOCH, identity.credentialEpoch)
                .remove(KEY_REQUEST_P_SHA256)
                .remove(KEY_REQUEST_SIGNATURE)
                .remove(KEY_REQUEST_BODY_SHA256)
                .commit()
        ) { "Unable to durably spend Lite registration attempt" }
        LiteAttempt(generation, identity.credentialEpoch, token, identity.installUuid, protocolMid)
    }

    fun bindPreparedRequest(
        attempt: LiteAttempt,
        pSha256: String,
        signature: String,
        bodySha256: String,
    ): Boolean = synchronized(PROCESS_LOCK) {
        if (!isCurrentLocked(attempt)) return@synchronized false
        if (!SHA256_REGEX.matches(pSha256) || !MD5_REGEX.matches(signature) || !SHA256_REGEX.matches(bodySha256)) {
            return@synchronized false
        }
        prefs.edit()
            .putString(KEY_REQUEST_P_SHA256, pSha256)
            .putString(KEY_REQUEST_SIGNATURE, signature)
            .putString(KEY_REQUEST_BODY_SHA256, bodySha256)
            .commit()
    }

    fun isCurrent(attempt: LiteAttempt): Boolean = synchronized(PROCESS_LOCK) { isCurrentLocked(attempt) }

    fun preparedBinding(attempt: LiteAttempt): LitePreparedBinding? = synchronized(PROCESS_LOCK) {
        if (!isCurrentLocked(attempt)) return@synchronized null
        val p = prefs.getString(KEY_REQUEST_P_SHA256, null) ?: return@synchronized null
        val sig = prefs.getString(KEY_REQUEST_SIGNATURE, null) ?: return@synchronized null
        val body = prefs.getString(KEY_REQUEST_BODY_SHA256, null) ?: return@synchronized null
        LitePreparedBinding(p, sig, body)
    }

    /** Persist before invoking HTTP. Any crash after this boundary is REMOTE_OUTCOME_UNKNOWN. */
    fun claimTransport(attempt: LiteAttempt): Boolean = synchronized(PROCESS_LOCK) {
        if (productionRegistrationState() != LiteRegistrationState.PROVEN_UNSENT ||
            !isCurrentLocked(attempt) || preparedBinding(attempt) == null
        ) return@synchronized false
        prefs.edit().putString(KEY_ATTEMPT_PHASE, PHASE_DISPATCH_CLAIMED).commit()
    }

    /** Final atomic state fence after request-local decrypt and strict response validation. */
    fun persistValidatedDfid(attempt: LiteAttempt, dfid: String): Boolean = synchronized(PROCESS_LOCK) {
        if (!isCurrentLocked(attempt) || !LiteDfidRules.isValid(dfid)) return@synchronized false
        prefs.edit()
            .putString(KEY_DFID, dfid)
            .putString(KEY_ATTEMPT_PHASE, PHASE_REGISTERED)
            .remove(KEY_REQUEST_TOKEN)
            .remove(KEY_REQUEST_EPOCH)
            .remove(KEY_REQUEST_P_SHA256)
            .remove(KEY_REQUEST_SIGNATURE)
            .remove(KEY_REQUEST_BODY_SHA256)
            .commit()
    }

    /** App-data-equivalent Lite credential reset. Old in-memory exchanges are fenced by epoch. */
    fun resetLiteCredentials() = synchronized(PROCESS_LOCK) {
        val currentEpoch = prefs.getLong(KEY_CREDENTIAL_EPOCH, 0L)
        check(currentEpoch < Long.MAX_VALUE) { "Lite credential epoch exhausted" }
        val nextEpoch = currentEpoch + 1L
        check(
            prefs.edit().clear()
                .putLong(KEY_CREDENTIAL_EPOCH, nextEpoch)
                .putBoolean(KEY_SPENT, false)
                .commit()
        ) { "Unable to reset Lite credentials" }
    }

    private fun isCurrentLocked(attempt: LiteAttempt): Boolean {
        val identity = readIdentityLocked() ?: return false
        return prefs.getBoolean(KEY_SPENT, false) &&
            identity.dfid == null &&
            identity.installUuid == attempt.installUuid &&
            identity.mid == attempt.protocolMid &&
            identity.midProvenance == MidProvenance.SOURCE_VERIFIED_SAMOYED &&
            identity.generation == attempt.generation &&
            identity.credentialEpoch == attempt.credentialEpoch &&
            prefs.getLong(KEY_REQUEST_EPOCH, Long.MIN_VALUE) == attempt.credentialEpoch &&
            prefs.getString(KEY_REQUEST_TOKEN, null) == attempt.token
    }

    private fun readIdentityLocked(): LiteInstallIdentity? {
        val uuid = prefs.getString(KEY_INSTALL_UUID, null) ?: return null
        return LiteInstallIdentity(
            installUuid = uuid,
            generation = prefs.getLong(KEY_GENERATION, 0L),
            credentialEpoch = prefs.getLong(KEY_CREDENTIAL_EPOCH, 0L),
            dfid = prefs.getString(KEY_DFID, null)?.takeUnless { it == "-" || it.isBlank() },
            mid = prefs.getString(KEY_MID, null),
            midProvenance = prefs.getString(KEY_MID_PROVENANCE, null)
                ?.let { runCatching { MidProvenance.valueOf(it) }.getOrNull() }
                ?: MidProvenance.UNKNOWN,
        )
    }

    private fun createIdentityLocked(): LiteInstallIdentity {
        val uuid = UUID.randomUUID().toString()
        check(
            prefs.edit()
                .putString(KEY_INSTALL_UUID, uuid)
                .putLong(KEY_GENERATION, prefs.getLong(KEY_GENERATION, 0L))
                .putLong(KEY_CREDENTIAL_EPOCH, prefs.getLong(KEY_CREDENTIAL_EPOCH, 0L))
                .putBoolean(KEY_SPENT, false)
                .commit()
        ) { "Unable to create Lite install identity" }
        return readIdentityLocked() ?: error("Lite install identity was not persisted")
    }

    companion object {
        private const val PREFS = "samoyed_lite_registration_v1"
        private const val KEY_INSTALL_UUID = "install_uuid"
        private const val KEY_GENERATION = "generation"
        private const val KEY_CREDENTIAL_EPOCH = "credential_epoch"
        private const val KEY_DFID = "dfid"
        private const val KEY_MID = "mid"
        private const val KEY_MID_PROVENANCE = "mid_provenance"
        private const val KEY_SPENT = "registration_spent"
        private const val KEY_REQUEST_TOKEN = "request_token"
        private const val KEY_REQUEST_EPOCH = "request_epoch"
        private const val KEY_REQUEST_P_SHA256 = "request_p_sha256"
        private const val KEY_REQUEST_SIGNATURE = "request_signature"
        private const val KEY_REQUEST_BODY_SHA256 = "request_body_sha256"
        private const val KEY_ATTEMPT_PHASE = "registration_transport_phase_v1"
        private const val PHASE_PREPARING = "PREPARING_UNSENT"
        private const val PHASE_DISPATCH_CLAIMED = "DISPATCH_CLAIMED"
        private const val PHASE_REGISTERED = "REGISTERED"
        private val PROCESS_LOCK = Any()
        private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
        private val MD5_REGEX = Regex("^[0-9a-f]{32}$")
    }
}

data class LiteInstallIdentity(
    val installUuid: String,
    val generation: Long,
    val credentialEpoch: Long,
    val dfid: String?,
    val mid: String?,
    val midProvenance: MidProvenance,
)

enum class MidProvenance { UNKNOWN, SOURCE_VERIFIED_SAMOYED }

enum class LiteRegistrationState {
    READY, PROVEN_UNSENT, REMOTE_OUTCOME_UNKNOWN, LEGACY_ATTEMPT_UNKNOWN,
    INVALID_REGISTRATION, REGISTERED,
}

data class LiteAttempt(
    val generation: Long,
    val credentialEpoch: Long,
    val token: String,
    val installUuid: String,
    val protocolMid: String,
)

data class LitePreparedBinding(val pSha256: String, val signature: String, val bodySha256: String)

data class LitePublicEnvironment(
    val sdkInt: Int,
    val brand: String,
    val product: String,
    val device: String,
    val hardware: String,
    val manufacturer: String,
    val model: String,
    val density: Float,
    val widthPixels: Int,
    val heightPixels: Int,
    val release: String = "",
    val buildId: String = "",
    val display: String = "",
    val fingerprint: String = "",
    val buildType: String = "",
    val buildTags: String = "",
    val buildHost: String = "",
    val buildUser: String = "",
    val incremental: String = "",
    val board: String = "",
    val bootloader: String = "",
    val buildTime: Long = 0,
    val cpuAbi: String = "",
    val cpuAbi2: String = "",
    val supportedAbis: List<String> = emptyList(),
    val radioVersion: String? = null,
    val scaledDensity: Float = density,
    val xdpi: Float = 0f,
    val ydpi: Float = 0f,
    val availableRamBytes: Long = 0,
    val totalRamBytes: Long = 0,
    val availableRomBlocks: Int = 0,
    val totalRomBlocks: Int = 0,
    val availableSdBlocks: Int = 0,
    val totalSdBlocks: Int = 0,
    val elapsedRealtimeMillis: Long = 0,
    val batteryLevel: Int = 0,
    val batteryStatus: Int = 0,
    val language: String = "",
    val channelId: String? = "201",
)

object LiteDfidRules {
    fun isValid(value: String): Boolean =
        value.isNotEmpty() && value.length <= 256 && value != "-" &&
            value.none { it.isWhitespace() || Character.getType(it) in CONTROL_OR_FORMAT_TYPES }

    private val CONTROL_OR_FORMAT_TYPES = setOf(
        Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.SURROGATE.toInt(),
        Character.PRIVATE_USE.toInt(), Character.UNASSIGNED.toInt(),
    )
}
