package com.wenking.samoyedmusic.feature.profile

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * If Android denies the provider's HTTP host, try the exact host/path/query over HTTPS.
 * Only a successful Coil request proves that the server supports this candidate.
 */
internal data class ProfileBackgroundTransportChoice(
    val url: String?,
    val cleartextAllowed: Boolean?,
    val httpsUpgradeAttempted: Boolean,
)

internal fun chooseProfileBackgroundTransport(
    raw: String?,
    isCleartextAllowed: (String) -> Boolean,
): ProfileBackgroundTransportChoice {
    val url = raw ?: return ProfileBackgroundTransportChoice(null, null, false)
    val parsed = url.toHttpUrlOrNull()
    if (parsed == null || parsed.scheme != "http") {
        return ProfileBackgroundTransportChoice(url, null, false)
    }
    val allowed = isCleartextAllowed(parsed.host)
    if (allowed) return ProfileBackgroundTransportChoice(url, true, false)
    // Preserve path and signed query encoding: change the scheme only.
    return ProfileBackgroundTransportChoice(
        url = "https://" + url.substringAfter("://"),
        cleartextAllowed = false,
        httpsUpgradeAttempted = true,
    )
}
