package com.wenking.samoyedmusic.data.remote.kugou

import android.content.Context
import android.os.Build
import com.wenking.samoyedmusic.core.lite.Lite529MidDeriver

/**
 * Read-only bridge to the Samoyed-owned Lite registration identity, not the Standard
 * anonymous context. R10's durable schema is independent of the original client's
 * CommonSettingPrefs. Public playlist metadata may use the Lite protocol's
 * source-derived anonymous MID, rather than requiring registered credentials.
 * This bridge never sends registration or mutates any Provider identity.
 */
internal class LitePlaylistOwnedRuntime(private val applicationContext: Context) {
    fun currentDetailContext(): LitePlaylistDetailContext? = runCatching {
        val prefs = applicationContext.getSharedPreferences("samoyed_lite_registration_v1", Context.MODE_PRIVATE)
        val verified = prefs.getString("mid_provenance", null) == "SOURCE_VERIFIED_SAMOYED"
        val mid = (if (verified) prefs.getString("mid", null) else null)
            ?.takeIf { it.matches(Regex("[0-9]{1,40}")) }
            ?: Lite529MidDeriver.privacyDenied()
        // The install UUID proves a Samoyed-owned durable slot; it is NOT the original
        // CommonSettingPrefs UUID. The accepted first-install Lite request uses '-'.
        val dfid = (if (verified) prefs.getString("dfid", null) else null)
            ?.takeIf { it.isNotBlank() && it.length <= 256 && it.none(Char::isISOControl) }
            ?: "-"
        val androidRelease = Build.VERSION.RELEASE.replace(".", "")
        LitePlaylistDetailContext(
            mid = mid, uuid = "-", dfid = dfid,
            // Original AbsAckInterceptor derives this component from Build.VERSION.RELEASE
            // with dots removed; it is not the Android API level.
            userAgent = "Android${androidRelease}-1070-0-201-0-PlaylistInfoNewProtocol",
            internalTestingUser = false,
        )
    }.getOrNull()
}
