package com.wenking.samoyedmusic.feature.account.purchased

import android.util.Log
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.BuildConfig
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class PurchasedSongPage(
    val total: Int,
    val items: List<PurchasedSongRecord>,
    val rawRowCount: Int,
    val fingerprint: String,
)

internal data class PurchasedAlbumPage(
    val total: Int,
    val items: List<PurchasedAlbumRecord>,
    val rawRowCount: Int,
    val fingerprint: String,
)

internal class KugouPurchasedResponseParser {
    fun parseSongsPage(
        response: AuthenticatedResponse,
        authority: PurchasedAuthority,
        expectedPage: Int,
        expectedPageSize: Int,
    ): PurchasedReadResult<PurchasedSongPage> {
        val data = parseData(response.body) ?: return invalidResponse()
        val total = data.intOrNull("total")?.takeIf { it >= 0 } ?: return invalidResponse()
        val rows = data["goods"]?.takeIf(JsonElement::isJsonArray)?.asJsonArray ?: return invalidResponse()
        if (rows.size() > expectedPageSize) return invalidResponse()
        val items = mutableListOf<PurchasedSongRecord>()
        rows.forEach { element ->
            val item = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalidIdentity()
            items += parseSong(item, authority) ?: return invalidIdentity()
        }
        return PurchasedReadResult.Success(
            PurchasedSongPage(
                total = total,
                items = items,
                rawRowCount = rows.size(),
                fingerprint = "s:$expectedPage:$expectedPageSize:" + rows.toString().hashCode(),
            ),
        )
    }

    fun parseAlbumsPage(
        response: AuthenticatedResponse,
        authority: PurchasedAuthority,
        expectedPage: Int,
        expectedPageSize: Int,
    ): PurchasedReadResult<PurchasedAlbumPage> {
        val data = parseData(response.body) ?: return invalidResponse()
        val total = data.intOrNull("total")?.takeIf { it >= 0 } ?: return invalidResponse()
        val rows = data["goods"]?.takeIf(JsonElement::isJsonArray)?.asJsonArray ?: return invalidResponse()
        if (rows.size() > expectedPageSize) return invalidResponse()
        val items = mutableListOf<PurchasedAlbumRecord>()
        rows.forEach { element ->
            val item = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalidIdentity()
            val albumId = item.firstPositiveLong("album_id", "albumid", "AlbumID", "id") ?: return invalidIdentity()
            val goodsId = item.firstString("id", "goods_id") ?: albumId.toString()
            items += PurchasedAlbumRecord(
                providerGoodsId = goodsId,
                identity = PurchasedAlbumIdentity(
                    providerCatalogRef = RemoteCatalogRef(
                        RemoteCatalogProvider.Kugou,
                        RemoteCatalogEntityKind.Album,
                        albumId.toString(),
                    ),
                    albumId = albumId,
                ),
                accountIdentity = authority.accountIdentity,
                sessionGeneration = authority.sessionGeneration,
                backendNamespace = authority.sessionNamespace,
                title = item.firstString("album_name", "albumname", "AlbumName", "name"),
                artist = item.firstString("singer_name", "singerName", "singername", "artist_name", "author_name"),
                artworkUri = item.firstString("cover", "album_cover", "sizable_cover", "img", "imgurl", "pic")?.normalizeCover(),
            )
        }
        return PurchasedReadResult.Success(
            PurchasedAlbumPage(
                total = total,
                items = items,
                rawRowCount = rows.size(),
                fingerprint = "a:$expectedPage:$expectedPageSize:" + rows.toString().hashCode(),
            ),
        )
    }

    private fun parseSong(item: JsonObject, authority: PurchasedAuthority): PurchasedSongRecord? {
        val audio = item["audio_info"]?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return null
        val albumAudioId = when (
            val field = reconcileAuthorityFields(
                item.strictOptionalPositiveLong("album_audio_id"),
                item.strictOptionalPositiveLong("good_scid"),
                item.strictOptionalPositiveLong("mixsongid"),
            )
        ) {
            is StrictAuthorityField.Value -> field.value
            StrictAuthorityField.Absent,
            StrictAuthorityField.Invalid,
            -> return null
        }
        val albumId = when (
            val field = reconcileAuthorityFields(
                audio.strictOptionalPositiveLong("album_id"),
                item.strictOptionalPositiveLong("album_id"),
            )
        ) {
            StrictAuthorityField.Absent -> null
            StrictAuthorityField.Invalid -> return null
            is StrictAuthorityField.Value -> field.value
        }

        val audioBaseHash = audio.strictOptionalHash("hash")
        val itemBaseHash = item.strictOptionalHash("hash")
        if (reconcileAuthorityFields(audioBaseHash, itemBaseHash) === StrictAuthorityField.Invalid) return null

        val standardHash = audio.strictOptionalHash("hash_128")
        val highQualityHash = audio.strictOptionalHash("hash_320")
        val superQualityHash = audio.strictOptionalHash("hash_flac")
        val hiResHash = audio.strictOptionalHash("hash_high")
        if (listOf(standardHash, highQualityHash, superQualityHash, hiResHash).any { it === StrictAuthorityField.Invalid }) {
            return null
        }

        val hashes = linkedMapOf<AudioQuality, String>()
        (standardHash as? StrictAuthorityField.Value)?.value?.let { hashes[AudioQuality.Standard] = it }
        (highQualityHash as? StrictAuthorityField.Value)?.value?.let { hashes[AudioQuality.HighQuality] = it }
        (superQualityHash as? StrictAuthorityField.Value)?.value?.let { hashes[AudioQuality.SuperQuality] = it }
        (hiResHash as? StrictAuthorityField.Value)?.value?.let { hashes[AudioQuality.HiRes] = it }
        val reportedQualities = hashes.keys.toSet()

        val baseHash = (audioBaseHash as? StrictAuthorityField.Value)?.value
            ?: hashes[AudioQuality.Standard]
            ?: hashes[AudioQuality.HighQuality]
            ?: hashes[AudioQuality.SuperQuality]
            ?: hashes[AudioQuality.HiRes]
            ?: (itemBaseHash as? StrictAuthorityField.Value)?.value
            ?: return null
        if (hashes.isEmpty()) hashes[AudioQuality.Standard] = baseHash

        val identity = runCatching {
            PurchasedTrackIdentity(
                providerCatalogRef = RemoteCatalogRef(
                    RemoteCatalogProvider.Kugou,
                    RemoteCatalogEntityKind.Song,
                    albumAudioId.toString(),
                ),
                baseHash = baseHash,
                renditionHashes = hashes,
                albumAudioId = albumAudioId,
                albumId = albumId,
            ).normalized()
        }.getOrNull() ?: return null
        val goodsId = item.firstString("id", "goods_id") ?: return null
        return PurchasedSongRecord(
            providerGoodsId = goodsId,
            evidence = PurchasedContentEvidence(
                accountIdentity = authority.accountIdentity,
                sessionGeneration = authority.sessionGeneration,
                backendNamespace = authority.sessionNamespace,
                trackIdentity = identity,
                purchaseScope = PurchasedPurchaseScope.Single,
            ),
            title = item.firstString("songname", "audio_name", "name", "FileName"),
            artist = item.firstString("author_name", "singername", "artist_name") ?: audio.firstString("author_name"),
            albumName = audio.firstString("album_name") ?: item.firstString("album_name"),
            artworkUri = item.firstString("album_cover", "cover", "sizable_cover", "img", "imgurl")?.normalizeCover(),
            reportedQualities = reportedQualities,
        )
    }

    private fun parseData(body: String): JsonObject? = runCatching {
        val root = JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return@runCatching null
        if (root.intOrNull("status") != 1) return@runCatching null
        root["data"]?.takeIf(JsonElement::isJsonObject)?.asJsonObject
    }.getOrNull()
}

internal class KugouPurchasedReadRepository(
    private val requestFactory: KugouPurchasedReadRequestFactory = KugouPurchasedReadRequestFactory(),
    private val parser: KugouPurchasedResponseParser = KugouPurchasedResponseParser(),
    private val songPageSize: Int = 50,
    private val albumPageSize: Int = 15,
    private val maxPages: Int = 200,
) {
    init {
        require(songPageSize in 1..100)
        require(albumPageSize in 1..100)
        require(maxPages in 1..1_000)
    }

    suspend fun readCatalog(context: AuthenticatedRequestContext): PurchasedReadResult<PurchasedCatalogSnapshot> {
        val authority = PurchasedAuthority.from(context)
        val backend = authority.sessionNamespace.backendForPurchasedRead()
        val songs = when (val result = readSongs(context, authority, backend)) {
            is PurchasedReadResult.Failure -> return result
            is PurchasedReadResult.Success -> result.value
        }
        currentCoroutineContext().ensureActive()
        val albums = when (val result = readAlbums(context, authority, backend)) {
            is PurchasedReadResult.Failure -> return result
            is PurchasedReadResult.Success -> result.value
        }
        return PurchasedReadResult.Success(
            PurchasedCatalogSnapshot(
                accountIdentity = authority.accountIdentity,
                sessionGeneration = authority.sessionGeneration,
                backendNamespace = authority.sessionNamespace,
                songs = songs,
                albums = albums,
            ),
        )
    }

    private suspend fun readSongs(
        context: AuthenticatedRequestContext,
        authority: PurchasedAuthority,
        backend: KugouBackend,
    ): PurchasedReadResult<List<PurchasedSongRecord>> {
        val items = mutableListOf<PurchasedSongRecord>()
        val seenGoods = mutableSetOf<String>()
        val seenCatalog = mutableMapOf<RemoteCatalogRef, PurchasedTrackIdentity>()
        val fingerprints = mutableSetOf<String>()
        var total: Int? = null
        for (page in 1..maxPages) {
            currentCoroutineContext().ensureActive()
            val response = when (val result = execute(context, requestFactory.songs(page, songPageSize, backend))) {
                is PurchasedReadResult.Failure -> return result
                is PurchasedReadResult.Success -> result.value
            }
            val parsed = when (val result = parser.parseSongsPage(response, authority, page, songPageSize)) {
                is PurchasedReadResult.Failure -> return result
                is PurchasedReadResult.Success -> result.value
            }
            if (total == null) total = parsed.total else if (total != parsed.total) return invalidResponse()
            if (parsed.rawRowCount > 0 && !fingerprints.add(parsed.fingerprint)) return invalidResponse()
            parsed.items.forEach { record ->
                if (!seenGoods.add(record.providerGoodsId)) return invalidResponse()
                val identity = record.evidence.trackIdentity
                val prior = seenCatalog.putIfAbsent(identity.providerCatalogRef, identity)
                if (prior != null) {
                    if (prior.hasKnownIdentityConflict(identity)) return invalidIdentity()
                    return invalidResponse()
                }
                items += record
            }
            val expected = total ?: 0
            if (items.size > expected) return invalidResponse()
            if (items.size == expected) return PurchasedReadResult.Success(items.toList())
            if (parsed.rawRowCount < songPageSize) return invalidResponse()
        }
        return invalidResponse()
    }

    private suspend fun readAlbums(
        context: AuthenticatedRequestContext,
        authority: PurchasedAuthority,
        backend: KugouBackend,
    ): PurchasedReadResult<List<PurchasedAlbumRecord>> {
        val items = mutableListOf<PurchasedAlbumRecord>()
        val seenGoods = mutableSetOf<String>()
        val seenAlbums = mutableSetOf<RemoteCatalogRef>()
        val fingerprints = mutableSetOf<String>()
        var total: Int? = null
        for (page in 1..maxPages) {
            currentCoroutineContext().ensureActive()
            val response = when (val result = execute(context, requestFactory.albums(page, albumPageSize, backend))) {
                is PurchasedReadResult.Failure -> return result
                is PurchasedReadResult.Success -> result.value
            }
            val parsed = when (val result = parser.parseAlbumsPage(response, authority, page, albumPageSize)) {
                is PurchasedReadResult.Failure -> return result
                is PurchasedReadResult.Success -> result.value
            }
            if (total == null) total = parsed.total else if (total != parsed.total) return invalidResponse()
            if (parsed.rawRowCount > 0 && !fingerprints.add(parsed.fingerprint)) return invalidResponse()
            parsed.items.forEach { record ->
                if (!seenGoods.add(record.providerGoodsId) || !seenAlbums.add(record.identity.providerCatalogRef)) return invalidResponse()
                items += record
            }
            val expected = total ?: 0
            if (items.size > expected) return invalidResponse()
            if (items.size == expected) return PurchasedReadResult.Success(items.toList())
            if (parsed.rawRowCount < albumPageSize) return invalidResponse()
        }
        return invalidResponse()
    }

    private suspend fun execute(
        context: AuthenticatedRequestContext,
        request: AuthenticatedRequest,
    ): PurchasedReadResult<AuthenticatedResponse> = try {
        val response = context.executor.execute(request)
        purchasedReadWireDiag(
            endpoint = request.endpoint,
            backend = request.backend,
            statusCode = response.statusCode,
        )
        when (response.statusCode) {
            AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS -> PurchasedReadResult.Failure(PurchasedReadFailure.StaleSession)
            401, 403 -> PurchasedReadResult.Failure(PurchasedReadFailure.AuthRequired)
            429 -> PurchasedReadResult.Failure(PurchasedReadFailure.RateLimited)
            599 -> PurchasedReadResult.Failure(PurchasedReadFailure.Transport)
            in 200..299 -> PurchasedReadResult.Success(response)
            else -> PurchasedReadResult.Failure(
                PurchasedReadFailure.ProviderFailure(response.statusCode, "HTTP " + response.statusCode),
            )
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        PurchasedReadResult.Failure(PurchasedReadFailure.Transport)
    }
}

private fun purchasedReadWireDiag(
    endpoint: String,
    backend: KugouBackend,
    statusCode: Int,
) {
    if (!BuildConfig.DEBUG) return
    val endpointCategory = when (endpoint) {
        PURCHASED_SONGS_PATH -> "SONGS"
        PURCHASED_ALBUMS_PATH -> "ALBUMS"
        else -> "OTHER"
    }
    runCatching {
        Log.d(
            "PlaybackVipRankDiag",
            "event=PURCHASED_WIRE backend=${backend.name} endpoint=$endpointCategory http_status=$statusCode",
        )
    }
}

internal class PurchasedCatalogStateOwner(
    private val currentContext: () -> AuthenticatedRequestContext?,
    private val repository: KugouPurchasedReadRepository = KugouPurchasedReadRepository(),
) {
    var state: PurchasedReadState = PurchasedReadState.Unknown
        private set

    suspend fun refresh() {
        val context = currentContext()
        if (context == null) {
            state = PurchasedReadState.Unavailable(PurchasedReadFailure.AuthRequired)
            return
        }
        val authority = PurchasedAuthority.from(context)
        state = PurchasedReadState.Loading(authority)
        val result = repository.readCatalog(context)
        if (currentContext()?.let(authority::matches) != true) {
            state = PurchasedReadState.Stale
            return
        }
        state = when (result) {
            is PurchasedReadResult.Success -> PurchasedReadState.Current(result.value)
            is PurchasedReadResult.Failure -> when (result.failure) {
                PurchasedReadFailure.StaleSession -> PurchasedReadState.Stale
                PurchasedReadFailure.InvalidIdentity -> PurchasedReadState.InvalidIdentity
                else -> PurchasedReadState.Unavailable(result.failure)
            }
        }
    }

    suspend fun retry() = refresh()

    fun invalidate() {
        state = PurchasedReadState.Unknown
    }
}

private fun KugouSessionNamespace.backendForPurchasedRead(): KugouBackend = when (this) {
    KugouSessionNamespace.STANDARD -> KugouBackend.STANDARD
    KugouSessionNamespace.LITE -> KugouBackend.LITE
    else -> error("Unsupported Purchased backend namespace.")
}

private sealed interface StrictAuthorityField<out T> {
    data object Absent : StrictAuthorityField<Nothing>
    data object Invalid : StrictAuthorityField<Nothing>
    data class Value<T>(val value: T) : StrictAuthorityField<T>
}

private fun <T> reconcileAuthorityFields(vararg fields: StrictAuthorityField<T>): StrictAuthorityField<T> {
    if (fields.any { it === StrictAuthorityField.Invalid }) return StrictAuthorityField.Invalid
    val values = fields.mapNotNull { (it as? StrictAuthorityField.Value)?.value }
    if (values.isEmpty()) return StrictAuthorityField.Absent
    val first = values.first()
    return if (values.all { it == first }) StrictAuthorityField.Value(first) else StrictAuthorityField.Invalid
}

private fun JsonObject.strictOptionalHash(name: String): StrictAuthorityField<String> {
    val element = get(name) ?: return StrictAuthorityField.Absent
    if (element.isJsonNull) return StrictAuthorityField.Absent
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) return StrictAuthorityField.Invalid
    val raw = element.asString.trim()
    if (!STRICT_PURCHASED_HASH.matches(raw)) return StrictAuthorityField.Invalid
    return StrictAuthorityField.Value(raw.lowercase())
}

private fun JsonObject.strictOptionalPositiveLong(name: String): StrictAuthorityField<Long> {
    val element = get(name) ?: return StrictAuthorityField.Absent
    if (element.isJsonNull) return StrictAuthorityField.Absent
    if (!element.isJsonPrimitive) return StrictAuthorityField.Invalid
    val primitive = element.asJsonPrimitive
    if (!primitive.isNumber && !primitive.isString) return StrictAuthorityField.Invalid
    val raw = primitive.asString.trim()
    if (!STRICT_POSITIVE_LONG.matches(raw)) return StrictAuthorityField.Invalid
    val value = raw.toLongOrNull()?.takeIf { it > 0L } ?: return StrictAuthorityField.Invalid
    return StrictAuthorityField.Value(value)
}

private val STRICT_PURCHASED_HASH = Regex("[0-9a-fA-F]{32}")
private val STRICT_POSITIVE_LONG = Regex("[1-9][0-9]*")

private fun JsonObject.firstString(vararg names: String): String? =
    names.firstNotNullOfOrNull { name ->
        runCatching {
            get(name)?.takeUnless(JsonElement::isJsonNull)?.asString?.trim()?.takeIf { it.isNotBlank() && it != "null" }
        }.getOrNull()
    }

private fun JsonObject.firstPositiveLong(vararg names: String): Long? =
    names.firstNotNullOfOrNull { name -> firstString(name)?.toLongOrNull()?.takeIf { it > 0L } }

private fun JsonObject.intOrNull(name: String): Int? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asInt
}.getOrNull()

private fun String.normalizeCover(): String =
    (if (startsWith("//")) "https:$this" else this).replace("{size}", "400")

private fun <T> invalidResponse(): PurchasedReadResult<T> =
    PurchasedReadResult.Failure(PurchasedReadFailure.InvalidResponse)

private fun <T> invalidIdentity(): PurchasedReadResult<T> =
    PurchasedReadResult.Failure(PurchasedReadFailure.InvalidIdentity)
