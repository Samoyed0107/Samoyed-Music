package com.wenking.samoyedmusic.data.remote.kugou

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Optional provider image metadata. This never decides whether an entity can be used. */
internal fun normalizeKugouImageUrl(raw: String?): String? {
    val source = raw?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val sized = source.replace("{size}", "400")
    if (sized.any { it.isWhitespace() || it.isISOControl() || it == '{' || it == '}' || it == '\\' }) return null
    if (Regex("%(?![0-9a-fA-F]{2})").containsMatchIn(sized)) return null
    val schemeRelative = sized.startsWith("//")
    val url = (if (schemeRelative) "https:$sized" else sized).toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    // Pinned TuneWeave normalizes these provider-owned host families; never guess a relative filename.
    val providerHost = url.host == "kugou.com" || url.host.endsWith(".kugou.com") ||
        url.host == "kgimg.com" || url.host.endsWith(".kgimg.com")
    return when {
        schemeRelative -> url.takeIf { providerHost && it.port == 443 }?.toString()
        url.isHttps -> url.toString()
        providerHost && url.port == 80 -> url.newBuilder().scheme("https").build().toString()
        else -> null
    }
}
