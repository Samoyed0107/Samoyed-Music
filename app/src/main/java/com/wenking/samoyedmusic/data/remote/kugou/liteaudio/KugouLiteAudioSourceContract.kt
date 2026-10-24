package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import com.wenking.samoyedmusic.data.remote.kugou.KugouSigningProfile
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request

private val DECIMAL_MID = Regex("[0-9]{15,42}")
private val FILE_HASH = Regex("[0-9a-fA-F]{32}")
private val POSITIVE_DECIMAL = Regex("[1-9][0-9]*")
private val TEN_DIGIT_UNIX_SECONDS = Regex("[0-9]{10}")

/**
 * Caller-owned Lite namespace only. This leaf neither registers nor persists a DFID.
 *
 * Implementations may supply a synthetic/unregistered or separately qualified DFID, but this
 * interface does not claim that the Provider issued or accepted it.
 */
internal interface KugouLiteAudioNamespaceBinding {
    val backend: KugouBackend
    val mid: String
    val dfid: String
}

internal data class OwnKugouLiteAudioNamespaceBinding(
    override val mid: String,
    override val dfid: String,
) : KugouLiteAudioNamespaceBinding {
    override val backend: KugouBackend = KugouBackend.LITE

    init {
        require(mid.matches(DECIMAL_MID)) { "Lite Audio MID must be a decimal Lite identity." }
        require(dfid.isNotBlank() && dfid != "-") {
            "Lite Audio source construction requires an explicit non-placeholder DFID."
        }
        require(dfid.none(Char::isISOControl)) {
            "Lite Audio DFID must not contain control characters."
        }
    }
}

/** Closed request-side rendition set proven by frozen source parity. */
internal enum class KugouLiteAudioRendition(val wireQuality: String) {
    STANDARD_128("128"),
    MAGIC_PIANO("magic_piano"),
}

/**
 * Backend-qualified source identity. FileHash is the source identity; AlbumAudioID, when present,
 * must arrive under its own provider-native role rather than being smuggled through another ID.
 */
internal data class KugouLiteAudioSourceIdentity(
    val fileHashBinding: KugouRemoteBinding,
    val rendition: KugouLiteAudioRendition = KugouLiteAudioRendition.STANDARD_128,
    val albumId: Long = 0L,
    val albumAudioBinding: KugouRemoteBinding? = null,
    val isFreePart: Boolean = false,
) {
    val fileHash: String = requireLiteFileHash(fileHashBinding)
    val albumAudioId: Long = albumAudioBinding?.let(::requireLiteAlbumAudioId) ?: 0L

    init {
        require(albumId >= 0L) { "Lite Audio album_id must be zero or positive." }
    }
}

internal object KugouLiteAudioSourceProfile {
    const val APP_ID = "3116"
    const val CLIENT_VERSION = "11430"
    const val VERSION = "11430"
    const val URL = "https://gateway.kugou.com/v5/url"
    const val ROUTER = "trackercdn.kugou.com"
    const val USER_AGENT = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
    const val KG_RF = "B9EDA08A64250DEFFBCADDEE00F8F25F"
    const val KG_THASH = "5d816a0"
    const val KEY_SALT = "185672dd44712f60bb1736df5a377e82"

    fun sign(parameters: Map<String, String>): String =
        KugouSigningProfile.LITE_ANDROID.sign(parameters)
}

/**
 * Pure request construction only. This class intentionally owns no HTTP client / execute method:
 * Provider traffic remains disabled until a later execution gate is independently approved.
 */
internal class KugouLiteAudioSourceRequestFactory(
    namespace: KugouLiteAudioNamespaceBinding,
    private val clockSeconds: () -> Long = { System.currentTimeMillis() / 1_000L },
) {
    // Snapshot caller-owned getters once; later context changes cannot bypass validation.
    private val namespace = namespace.let {
        require(namespace.backend == KugouBackend.LITE) {
            "Lite Audio source requests may bind only to the Lite namespace."
        }
        OwnKugouLiteAudioNamespaceBinding(mid = it.mid, dfid = it.dfid)
    }

    fun create(identity: KugouLiteAudioSourceIdentity): Request {
        val clientTime = clockSeconds().toString()
        require(clientTime.matches(TEN_DIGIT_UNIX_SECONDS)) {
            "Lite Audio clienttime must match the accepted ten-digit UNIX-seconds wire profile."
        }

        val params = linkedMapOf(
            "dfid" to namespace.dfid,
            "mid" to namespace.mid,
            "uuid" to "-",
            "appid" to KugouLiteAudioSourceProfile.APP_ID,
            "clientver" to KugouLiteAudioSourceProfile.CLIENT_VERSION,
            "clienttime" to clientTime,
            "album_id" to identity.albumId.toString(),
            "area_code" to "1",
            "hash" to identity.fileHash,
            "ssa_flag" to "is_fromtrack",
            "version" to KugouLiteAudioSourceProfile.VERSION,
            "need_ogg" to "1",
            "page_id" to "967177915",
            "quality" to identity.rendition.wireQuality,
            "album_audio_id" to identity.albumAudioId.toString(),
            "behavior" to "play",
            "pid" to "411",
            "cmd" to "26",
            "pidversion" to "3001",
            "IsFreePart" to if (identity.isFreePart) "1" else "0",
            "ppage_id" to "356753938,823673182,967485191",
            "cdnBackup" to "1",
            "module" to "",
        )
        params["key"] = md5Hex(
            identity.fileHash +
                KugouLiteAudioSourceProfile.KEY_SALT +
                KugouLiteAudioSourceProfile.APP_ID +
                namespace.mid +
                "0",
        )
        params["signature"] = KugouLiteAudioSourceProfile.sign(params)

        val url = KugouLiteAudioSourceProfile.URL.toHttpUrl()
            .newBuilder()
            .apply { params.forEach { (key, value) -> addQueryParameter(key, value) } }
            .build()

        return Request.Builder()
            .url(url)
            .get()
            .header("x-router", KugouLiteAudioSourceProfile.ROUTER)
            .header("User-Agent", KugouLiteAudioSourceProfile.USER_AGENT)
            .header("dfid", namespace.dfid)
            .header("clienttime", clientTime)
            .header("mid", namespace.mid)
            .header("kg-rc", "1")
            .header("kg-thash", KugouLiteAudioSourceProfile.KG_THASH)
            .header("kg-rec", "1")
            .header("kg-rf", KugouLiteAudioSourceProfile.KG_RF)
            .build()
    }
}

private fun requireLiteFileHash(binding: KugouRemoteBinding): String {
    require(binding.provenance == KugouBackendProvenance.Known(KugouBackend.LITE)) {
        "FileHash binding must be qualified to the Lite backend."
    }
    require(binding.nativeIdentity.role == KugouNativeIdentityRole.HASH) {
        "Lite Audio source identity requires the provider FileHash role."
    }
    return binding.nativeIdentity.value.also {
        require(it.matches(FILE_HASH)) { "Lite Audio FileHash must be exactly 32 hexadecimal characters." }
    }.lowercase()
}

private fun requireLiteAlbumAudioId(binding: KugouRemoteBinding): Long {
    require(binding.provenance == KugouBackendProvenance.Known(KugouBackend.LITE)) {
        "AlbumAudioID binding must be qualified to the Lite backend."
    }
    require(binding.nativeIdentity.role == KugouNativeIdentityRole.ALBUM_AUDIO_ID) {
        "Lite Audio AlbumAudioID must use the ALBUM_AUDIO_ID provider-native role."
    }
    val value = binding.nativeIdentity.value
    require(value.matches(POSITIVE_DECIMAL)) { "Lite Audio AlbumAudioID must be a positive decimal ID." }
    return requireNotNull(value.toLongOrNull()) { "Lite Audio AlbumAudioID is outside the supported range." }
}

private fun md5Hex(value: String): String =
    MessageDigest.getInstance("MD5")
        .digest(value.toByteArray(StandardCharsets.UTF_8))
        .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }
