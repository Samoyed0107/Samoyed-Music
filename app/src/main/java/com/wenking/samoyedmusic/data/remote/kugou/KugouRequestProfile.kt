package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.KugouBackend
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

internal enum class KugouEndpointFamily {
    MAIN,
    SEARCH_SONGS,
    SEARCH_VIDEOS,
    SEARCH_ALBUMS,
    SEARCH_PUBLIC_PLAYLISTS,
    SEARCH_ARTISTS,
    PLAYBACK_SOURCE,
    ACCOUNT_MEMBERSHIP,
    ACCOUNT_WRITE,
    RECOGNITION,
    COMMENTS,
}

internal data class KugouRequestProfileId(
    val backend: KugouBackend,
    val endpointFamily: KugouEndpointFamily,
    val contractRevision: String,
) {
    init {
        require(contractRevision.isNotBlank()) { "Kugou request-profile revision must be nonblank." }
    }
}

internal enum class KugouSigningProfile {
    STANDARD_ANDROID,
    LITE_ANDROID,
    ;

    fun sign(parameters: Map<String, String>, body: String = ""): String =
        sign(parameters, body.toByteArray(StandardCharsets.UTF_8))

    fun sign(parameters: Map<String, String>, body: ByteArray): String {
        require("signature" !in parameters) { "Signature input must not already contain signature." }
        val canonical = parameters.entries
            .sortedBy(Map.Entry<String, String>::key)
            .joinToString(separator = "") { (key, value) -> "$key=$value" }
        val saltBytes = salt.toByteArray(StandardCharsets.UTF_8)
        return MessageDigest.getInstance("MD5").run {
            update(saltBytes)
            update(canonical.toByteArray(StandardCharsets.UTF_8))
            update(body)
            update(saltBytes)
            digest().joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
        }
    }

    private val salt: String
        get() = when (this) {
            STANDARD_ANDROID -> STANDARD_ANDROID_SIGNATURE_SALT
            LITE_ANDROID -> LITE_ANDROID_SIGNATURE_SALT
        }

    private companion object {
        const val STANDARD_ANDROID_SIGNATURE_SALT = "OIlwieks28dk2k092lksi2UIkp"
        const val LITE_ANDROID_SIGNATURE_SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
    }
}

internal data class KugouRequestProfile(
    val id: KugouRequestProfileId,
    val appId: String,
    val clientVersion: String,
    val signingProfile: KugouSigningProfile,
) {
    init {
        require(appId.isNotBlank()) { "Kugou request-profile appid must be nonblank." }
        require(clientVersion.isNotBlank()) { "Kugou request-profile clientver must be nonblank." }
    }

    val backend: KugouBackend
        get() = id.backend

    val endpointFamily: KugouEndpointFamily
        get() = id.endpointFamily

    fun sign(parameters: Map<String, String>, body: String = ""): String =
        signingProfile.sign(parameters, body)

    fun sign(parameters: Map<String, String>, body: ByteArray): String =
        signingProfile.sign(parameters, body)
}

internal object KugouRequestProfiles {
    val STANDARD_MAIN_1005_20489 = profile(
        backend = KugouBackend.STANDARD,
        endpointFamily = KugouEndpointFamily.MAIN,
        contractRevision = "standard-main-1005-20489-r1",
        appId = "1005",
        clientVersion = "20489",
        signingProfile = KugouSigningProfile.STANDARD_ANDROID,
    )

    val ACCEPTED_LITE_SEARCH_3116_11520 = profile(
        backend = KugouBackend.LITE,
        endpointFamily = KugouEndpointFamily.SEARCH_SONGS,
        contractRevision = "accepted-lite-search-3116-11520-r1",
        appId = "3116",
        clientVersion = "11520",
        signingProfile = KugouSigningProfile.LITE_ANDROID,
    )

    val STANDARD_COMMENTS_1005_20489 = profile(
        backend = KugouBackend.STANDARD,
        endpointFamily = KugouEndpointFamily.COMMENTS,
        contractRevision = "standard-comments-1005-20489-r1",
        appId = "1005",
        clientVersion = "20489",
        signingProfile = KugouSigningProfile.STANDARD_ANDROID,
    )

    val LITE_COMMENTS_3116_11590 = profile(
        backend = KugouBackend.LITE,
        endpointFamily = KugouEndpointFamily.COMMENTS,
        contractRevision = "lite-comments-3116-11590-r1",
        appId = "3116",
        clientVersion = "11590",
        signingProfile = KugouSigningProfile.LITE_ANDROID,
    )

    val STANDARD_SEARCH_VIDEOS_1005_20489 = profile(
        backend = KugouBackend.STANDARD,
        endpointFamily = KugouEndpointFamily.SEARCH_VIDEOS,
        contractRevision = "standard-search-videos-1005-20489-r1",
        appId = "1005",
        clientVersion = "20489",
        signingProfile = KugouSigningProfile.STANDARD_ANDROID,
    )

    val ACCEPTED_LITE_SEARCH_VIDEOS_3116_11440 = profile(
        backend = KugouBackend.LITE,
        endpointFamily = KugouEndpointFamily.SEARCH_VIDEOS,
        contractRevision = "accepted-lite-search-videos-3116-11440-r1",
        appId = "3116",
        clientVersion = "11440",
        signingProfile = KugouSigningProfile.LITE_ANDROID,
    )

    val STANDARD_SEARCH_ALBUMS_1005_20489 = profile(
        backend = KugouBackend.STANDARD,
        endpointFamily = KugouEndpointFamily.SEARCH_ALBUMS,
        contractRevision = "standard-search-albums-1005-20489-r1",
        appId = "1005",
        clientVersion = "20489",
        signingProfile = KugouSigningProfile.STANDARD_ANDROID,
    )

    val ACCEPTED_LITE_SEARCH_ALBUMS_3116_201 = profile(
        backend = KugouBackend.LITE,
        endpointFamily = KugouEndpointFamily.SEARCH_ALBUMS,
        contractRevision = "accepted-lite-search-albums-3116-201-r1",
        appId = "3116",
        clientVersion = "201",
        signingProfile = KugouSigningProfile.LITE_ANDROID,
    )

    val STANDARD_SEARCH_PUBLIC_PLAYLISTS_1005_20489 = profile(
        backend = KugouBackend.STANDARD,
        endpointFamily = KugouEndpointFamily.SEARCH_PUBLIC_PLAYLISTS,
        contractRevision = "standard-search-public-playlists-1005-20489-r1",
        appId = "1005",
        clientVersion = "20489",
        signingProfile = KugouSigningProfile.STANDARD_ANDROID,
    )

    val ACCEPTED_LITE_SEARCH_PUBLIC_PLAYLISTS_3116_11440 = profile(
        backend = KugouBackend.LITE,
        endpointFamily = KugouEndpointFamily.SEARCH_PUBLIC_PLAYLISTS,
        contractRevision = "accepted-lite-search-public-playlists-3116-11440-r1",
        appId = "3116",
        clientVersion = "11440",
        signingProfile = KugouSigningProfile.LITE_ANDROID,
    )

    val STANDARD_SEARCH_ARTISTS_1005_20489 = profile(
        backend = KugouBackend.STANDARD,
        endpointFamily = KugouEndpointFamily.SEARCH_ARTISTS,
        contractRevision = "standard-search-artists-1005-20489-r1",
        appId = "1005",
        clientVersion = "20489",
        signingProfile = KugouSigningProfile.STANDARD_ANDROID,
    )

    val LITE_SEARCH_ARTISTS_3116_11440 = profile(
        backend = KugouBackend.LITE,
        endpointFamily = KugouEndpointFamily.SEARCH_ARTISTS,
        contractRevision = "lite-search-artists-3116-11440-r1",
        appId = "3116",
        clientVersion = "11440",
        signingProfile = KugouSigningProfile.LITE_ANDROID,
    )

    val STANDARD_SOURCE_1005_11430 = profile(
        backend = KugouBackend.STANDARD,
        endpointFamily = KugouEndpointFamily.PLAYBACK_SOURCE,
        contractRevision = "standard-source-1005-11430-r1",
        appId = "1005",
        clientVersion = "11430",
        signingProfile = KugouSigningProfile.STANDARD_ANDROID,
    )

    val STANDARD_ACCOUNT_MEMBERSHIP_1005_20829 = profile(
        backend = KugouBackend.STANDARD,
        endpointFamily = KugouEndpointFamily.ACCOUNT_MEMBERSHIP,
        contractRevision = "standard-account-membership-1005-20829-r1",
        appId = "1005",
        clientVersion = "20829",
        signingProfile = KugouSigningProfile.STANDARD_ANDROID,
    )

    val STANDARD_ACCOUNT_WRITE_1005_20809 = profile(
        backend = KugouBackend.STANDARD,
        endpointFamily = KugouEndpointFamily.ACCOUNT_WRITE,
        contractRevision = "standard-account-write-1005-20809-r1",
        appId = "1005",
        clientVersion = "20809",
        signingProfile = KugouSigningProfile.STANDARD_ANDROID,
    )

    val LEGACY_RECOGNITION_LITE_3116_11350 = profile(
        backend = KugouBackend.LITE,
        endpointFamily = KugouEndpointFamily.RECOGNITION,
        contractRevision = "legacy-recognition-lite-3116-11350-r1",
        appId = "3116",
        clientVersion = "11350",
        signingProfile = KugouSigningProfile.LITE_ANDROID,
    )

    val ACCEPTED_RECOGNITION_LITE_3116_11440 = profile(
        backend = KugouBackend.LITE,
        endpointFamily = KugouEndpointFamily.RECOGNITION,
        contractRevision = "accepted-recognition-lite-3116-11440-r1",
        appId = "3116",
        clientVersion = "11440",
        signingProfile = KugouSigningProfile.LITE_ANDROID,
    )

    val ACCEPTED_RECOGNITION_STANDARD_1005_20489 = profile(
        backend = KugouBackend.STANDARD,
        endpointFamily = KugouEndpointFamily.RECOGNITION,
        contractRevision = "accepted-recognition-standard-1005-20489-r1",
        appId = "1005",
        clientVersion = "20489",
        signingProfile = KugouSigningProfile.STANDARD_ANDROID,
    )

    private fun profile(
        backend: KugouBackend,
        endpointFamily: KugouEndpointFamily,
        contractRevision: String,
        appId: String,
        clientVersion: String,
        signingProfile: KugouSigningProfile,
    ) = KugouRequestProfile(
        id = KugouRequestProfileId(backend, endpointFamily, contractRevision),
        appId = appId,
        clientVersion = clientVersion,
        signingProfile = signingProfile,
    )
}
