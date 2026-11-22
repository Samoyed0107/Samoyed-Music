package com.wenking.samoyedmusic.feature.video.remote

import com.google.gson.JsonParser
import com.google.gson.JsonElement
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.data.remote.kugou.auth.standardSignParamsKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Standard public /v1/video metadata only; never a source or collection permission. */
internal class KugouVideoArtworkRepository(
    private val context: KugouAnonymousContext = KugouAnonymousContext(),
    private val execute: suspend (Request) -> RemoteDataResult<KugouHttpResponse> = KugouHttpClient()::execute,
) {
    private val gate = Mutex()
    private val cache = object : LinkedHashMap<String, String?>(256, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String?>): Boolean = size > 256
    }

    suspend fun loadPosters(ids: List<String>): Map<String, String> = gate.withLock {
        val requested = ids.filter { it.matches(Regex("[1-9][0-9]*")) }.distinct()
        val result = linkedMapOf<String, String>()
        requested.forEach { id -> cache[id]?.let { result[id] = it } }
        for (batch in requested.filterNot(cache::containsKey).chunked(20)) {
            val images = try {
                val response = execute(request(batch)) as? RemoteDataResult.Success
                response?.value?.takeIf { it.statusCode in 200..299 && !it.providerVerificationRequired }
                    ?.let { parse(it.body, batch.toSet()) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            // Only a successfully returned exact ID can establish an absent optional picture.
            // Transport/structure failures remain retryable on the next explicit read.
            if (images != null) {
                cache.putAll(images)
                images.forEach { (id, image) -> if (image != null) result[id] = image }
            }
        }
        result
    }

    private fun request(ids: List<String>): Request {
        val time = (System.currentTimeMillis() / 1000L).toString()
        // Pinned TuneWeave client/videos.rs: body-only Android signature, router kmr.service.
        val body = """{"appid":$KUGOU_APP_ID,"clientver":$KUGOU_CLIENT_VERSION,"clienttime":$time,"mid":"${context.mid}","uuid":"${md5Hex(context.dfid + context.mid)}","dfid":"${context.dfid}","token":"","key":"${standardSignParamsKey(KUGOU_APP_ID, KUGOU_CLIENT_VERSION, time)}","show_resolution":1,"data":[${ids.joinToString(",") { """{"video_id":"$it"}""" }}]}"""
        return Request.Builder()
            .url("https://gateway.kugou.com/v1/video?signature=${KugouRequestSigner.sign(emptyMap(), body)}")
            .header("x-router", "kmr.service.kugou.com")
            .header("User-Agent", "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi")
            .header("mid", context.mid).header("dfid", context.dfid).header("clienttime", time)
            .post(body.toRequestBody("application/json".toMediaType())).build()
    }

    private fun JsonElement?.integerOrNull(): Int? =
        this?.takeIf { it.isJsonPrimitive }?.asString?.toIntOrNull()

    private fun parse(body: String, requested: Set<String>): Map<String, String?>? {
        if (body.length > 1_048_576) return null
        val root = JsonParser.parseString(body).asJsonObject
        // The pinned detail envelope requires explicit success; errors are not absence.
        if (root.get("status").integerOrNull() != 1 || root.get("error_code").integerOrNull() != 0 ||
            root.get("errcode")?.takeUnless { it.isJsonNull }?.let { it.integerOrNull() != 0 } == true) return null
        val rows = root.getAsJsonArray("data") ?: return null
        val seen = hashSetOf<String>()
        return buildMap {
            for (element in rows) {
                val row = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val id = row.get("video_id")?.takeIf { it.isJsonPrimitive }?.asString ?: continue
                if (id !in requested) continue
                // Never accept an ambiguous ID; keep the other unique exact matches.
                if (!seen.add(id)) { remove(id); continue }
                val deleted = row.get("deleted")?.takeUnless { it.isJsonNull }
                val published = row.get("is_publish")?.takeUnless { it.isJsonNull }
                if (deleted != null && deleted.integerOrNull() !in setOf(0, 1) ||
                    published != null && published.integerOrNull() !in setOf(0, 1)) continue
                if (deleted.integerOrNull() == 1 || published.integerOrNull() == 0) {
                    put(id, null)
                    continue
                }
                val fields = listOf(row.get("hdpic"), row.get("cover"))
                val artwork = fields.firstNotNullOfOrNull { field ->
                    normalizeKugouImageUrl(field?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString)
                }
                // A nonblank invalid field is not proof of permanent absence.
                if (artwork != null || fields.all {
                        it == null || it.isJsonNull || (it.isJsonPrimitive && it.asJsonPrimitive.isString && it.asString.isBlank())
                    }) put(id, artwork)
            }
        }
    }
}

internal val standardVideoArtworkRepository by lazy { KugouVideoArtworkRepository() }
