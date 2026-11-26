package com.wenking.samoyedmusic.feature.profile

import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** No provider host assumptions: only absolute network URLs or scheme-relative URLs are usable. */
internal enum class ProfileBackgroundUrlKind {
    Absent,
    AbsoluteHttps,
    AbsoluteHttp,
    SchemeRelativeHttps,
    RelativeUnsupported,
    TemplateUnsupported,
    AnimatedGifUnsupported,
    Invalid,
}

internal data class ProfileBackgroundImageSource(
    val url: String?,
    val kind: ProfileBackgroundUrlKind,
)

internal fun resolveProfileBackgroundImageSource(
    raw: String?,
    allowAnimatedGif: Boolean = false,
): ProfileBackgroundImageSource {
    val input = raw?.trim().orEmpty()
    if (input.isEmpty()) return ProfileBackgroundImageSource(null, ProfileBackgroundUrlKind.Absent)
    // The current Coil configuration provides no confirmed animated GIF decoder.
    if (!allowAnimatedGif && input.substringBefore('?').endsWith(".gif", ignoreCase = true)) {
        return ProfileBackgroundImageSource(null, ProfileBackgroundUrlKind.AnimatedGifUnsupported)
    }
    // Never guess a CDN host or replace a provider template without verified API evidence.
    if ('{' in input || '}' in input) {
        return ProfileBackgroundImageSource(null, ProfileBackgroundUrlKind.TemplateUnsupported)
    }
    val source = if (input.startsWith("//")) "https:$input" else input
    val kind = when {
        input.startsWith("//") -> ProfileBackgroundUrlKind.SchemeRelativeHttps
        input.startsWith("https://", ignoreCase = true) -> ProfileBackgroundUrlKind.AbsoluteHttps
        input.startsWith("http://", ignoreCase = true) -> ProfileBackgroundUrlKind.AbsoluteHttp
        "://" in input -> ProfileBackgroundUrlKind.Invalid
        else -> ProfileBackgroundUrlKind.RelativeUnsupported
    }
    if (kind == ProfileBackgroundUrlKind.RelativeUnsupported || kind == ProfileBackgroundUrlKind.Invalid) {
        return ProfileBackgroundImageSource(null, kind)
    }
    val parsed = source.toHttpUrlOrNull()
    if (parsed == null || parsed.host.isBlank()) {
        return ProfileBackgroundImageSource(null, ProfileBackgroundUrlKind.Invalid)
    }
    // Do not re-encode signed query strings or alter the resource path.
    return ProfileBackgroundImageSource(source, kind)
}

internal enum class ProfileBackgroundLoadFailure { Http, Network, Decode, Unknown }

/** Error category only: never expose private image URLs, query signatures, account IDs or stack traces. */
internal fun classifyProfileBackgroundLoadFailure(error: Throwable): ProfileBackgroundLoadFailure {
    val chain = generateSequence(error) { it.cause }.take(8).toList()
    if (chain.any {
            val name = it.javaClass.simpleName
            name.contains("Http", ignoreCase = true) || name.contains("ResponseException", ignoreCase = true)
        }
    ) return ProfileBackgroundLoadFailure.Http
    if (chain.any {
            val name = it.javaClass.simpleName
            name.contains("Decod", ignoreCase = true) || name.contains("Unsupported", ignoreCase = true)
        }
    ) return ProfileBackgroundLoadFailure.Decode
    if (chain.any { it is IOException }) return ProfileBackgroundLoadFailure.Network
    return ProfileBackgroundLoadFailure.Unknown
}
