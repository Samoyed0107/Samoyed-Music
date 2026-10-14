package com.wenking.samoyedmusic.core.lite

/** No state mutation or request construction occurs before the harness satisfies this gate. */
object Lite529LiveAuthorization {
    const val TASK = "R4-LITE-AUDIO-PRODUCTION-DESCRIPTOR-AND-REGISTRATION-DISPATCH-CLOSURE-R12"

    fun allows(parameters: Map<String,String>, packageName: String, installedApkSha256: String, nowMillis: Long): Boolean {
        if (packageName != "com.wenking.samoyedmusic" || !installedApkSha256.matches(Regex("[0-9a-f]{64}"))) return false
        val expected = mapOf(
            "r12_task" to TASK,
            "r12_action" to "ONE_INITIAL_REGISTRATION_POST",
            "r12_renewed_authorization" to "HUMAN_RENEWED_ONE_POST_NO_RETRY",
            "r12_package" to packageName,
            "r12_apk_sha256" to installedApkSha256,
            "r12_posts" to "1", "r12_retry" to "0", "r12_redirect" to "0",
            "r12_v5_url" to "0", "r12_media" to "0",
        )
        if (expected.any { (key,value) -> parameters[key] != value }) return false
        val expiry = parameters["r12_expires_epoch_ms"]?.toLongOrNull() ?: return false
        return nowMillis > 0 && expiry > nowMillis && expiry - nowMillis in 1..600_000L
    }
}
