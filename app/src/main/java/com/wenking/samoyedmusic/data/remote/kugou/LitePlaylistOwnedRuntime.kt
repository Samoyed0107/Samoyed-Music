package com.wenking.samoyedmusic.data.remote.kugou

import android.content.Context
import android.os.Build

/**
 * Read-only bridge to the Samoyed-owned Lite registration identity, not the Standard
 * anonymous context. R10's durable schema is independent of the original client's
 * CommonSettingPrefs: only a source-verified Samoyed MID is eligible here.
 * This bridge never creates, resets, registers, or upgrades an identity.
 */
internal class LitePlaylistOwnedRuntime(private val applicationContext: Context) {
    fun currentDetailContext(): LitePlaylistDetailContext? = runCatching {
        val prefs = applicationContext.getSharedPreferences("samoyed_lite_registration_v1", Context.MODE_PRIVATE)
        if (prefs.getString("mid_provenance", null) != "SOURCE_VERIFIED_SAMOYED") return null
        val mid = prefs.getString("mid", null)?.takeIf { it.matches(Regex("[0-9]{1,40}")) }
            ?: return null
        val installUuid = prefs.getString("install_uuid", null)
            ?.takeIf { it.matches(Regex("[0-9a-fA-F-]{36}")) } ?: return null
        // The install UUID proves a Samoyed-owned durable slot; it is NOT the original
        // CommonSettingPrefs UUID. The accepted first-install Lite request uses '-'.
        val dfid = prefs.getString("dfid", null)
            ?.takeIf { it.isNotBlank() && it.length <= 256 && it.none(Char::isISOControl) }
            ?: "-"
        val androidRelease = Build.VERSION.RELEASE.replace(".", "")
        require(installUuid.isNotBlank())
        LitePlaylistDetailContext(
            mid = mid, uuid = "-", dfid = dfid,
            // Original AbsAckInterceptor derives this component from Build.VERSION.RELEASE
            // with dots removed; it is not the Android API level.
            userAgent = "Android${androidRelease}-1070-0-201-0-PlaylistInfoNewProtocol",
            internalTestingUser = false,
        )
    }.getOrNull()
}
