package com.wenking.samoyedmusic.data.remote.kugou.video

import android.app.Application
import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.VideoRendition
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthRuntime
import com.wenking.samoyedmusic.feature.account.auth.ProductionAuthState
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Explicit diagnostic only. No Activity, player, downloader, credential access or media fetch. */
class StandardMvR16cLiveDiagnosticTest {
    @Test fun oneExactSdPlayAndDownload() = runBlocking(Dispatchers.IO) {
        val mode = InstrumentationRegistry.getArguments().getString("standardMvR16c")
        assumeTrue(mode in listOf("RUN_EXACT_SD_ONCE", "DIAGNOSE_PLAY_ONCE"))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun emit(line: String) = instrumentation.sendStatus(0, Bundle().apply { putString("stream", "R16C $line\n") })
        val wire = StandardMvWireObservation()
        var identityCount = 0; var relationCount = 0; var sourceCount = 0
        val http = OkHttpClient.Builder().retryOnConnectionFailure(false).followRedirects(false)
            .followSslRedirects(false).connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS).build()
        fun json(request: Request, kind: String): JsonObject {
            when (kind) { "identity" -> identityCount++; "relation" -> relationCount++; "source" -> sourceCount++; else -> error("Unknown diagnostic operation") }
            return http.newCall(request).execute().use { response ->
                emit("${kind}_http=${response.code}")
                check(response.code in 200..299)
                val output = ByteArrayOutputStream()
                response.body!!.byteStream().use { stream ->
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = stream.read(buffer, 0, minOf(buffer.size, 262145 - output.size()))
                        if (count < 0) break
                        output.write(buffer, 0, count); check(output.size() <= 262144)
                    }
                }
                JsonParser.parseString(output.toString("UTF-8")).asJsonObject
            }
        }
        try {
            val app = instrumentation.targetContext.applicationContext as Application
            val runtime = ProductionAuthRuntime.production(app)
            val settled = withTimeoutOrNull(30_000) {
                runtime.state.first { it !is ProductionAuthState.Restoring && it !is ProductionAuthState.Validating }
            }
            val context = runtime.authenticatedRequestContext
            emit("auth_state=${settled?.javaClass?.simpleName ?: "TIMEOUT"} validated_context=${context != null}")
            if (context == null || !runtime.isCurrent(context)) return@runBlocking
            val generation = context.sessionGeneration
            fun current() = runtime.isCurrent(context) && runtime.isCurrentSessionGeneration(generation)
            check(current())
            emit("session_current_before=true authority_epoch_ref=${reference(generation.toString())}")
            val anonymous = KugouAnonymousContext() // Fresh anonymous metadata only; never borrowed identity.
            val identity = json(KugouAudioIdentityRequestFactory(anonymous).create("32100650"), "identity")
            check(identity["status"].asInt == 1 && identity["error_code"].asInt == 0)
            val row = identity.getAsJsonArray("data").single().asJsonObject
            check(row.getAsJsonObject("audio_info")["hash"].asString.lowercase() == "b3a52a7a958bf0aed0ebfba2e9a818b7")
            val albumAudioId = row.getAsJsonObject("base")["album_audio_id"].asString
            check(Regex("[1-9][0-9]*").matches(albumAudioId))
            val relation = json(KugouVideoRelationRequestFactory(anonymous).create(listOf(
                RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, albumAudioId))), "relation")
            check(relation["status"].asInt == 1 && relation["error_code"].asInt == 0)
            val video = relation.getAsJsonArray("data").single().asJsonArray.map { it.asJsonObject }.filter {
                it["mv_name"]?.asString == "晴天" && it["singer"]?.asString?.contains("周杰伦") == true && it["is_recommend"]?.asString == "1"
            }.single()
            val videoId = video["video_id"].asString
            val family = video.getAsJsonObject("h264")
            val hash = family["sd_hash"].asString.lowercase()
            check(reference(videoId) == "ff88ce1c1c42300b956a" && reference(hash) == "53ba65a15fbbc3f7d8ef")
            emit("same_sample=true video_ref=${reference(videoId)} hash_ref=${reference(hash)} level=2 relation_filesize=${family["sd_filesize"]?.asLong} vip_hint=official_unhydrated_default_65530")
            val client = StandardMvPrivilegeClient(runtime)
            withContext(wire) {
                val behaviors = if (mode == "DIAGNOSE_PLAY_ONCE") listOf(StandardMvBehavior.PLAY) else StandardMvBehavior.entries
                for (behavior in behaviors) {
                    check(current())
                    val result = client.check(videoId, 2, hash, behavior)
                    emit(result.sanitizedSummary() + " session_current_after=${current()}")
                    if (mode == "DIAGNOSE_PLAY_ONCE" || result.decision != StandardMvDecision.GRANTED || !current()) continue
                    // Exact authorized hash only; request JSON source metadata, never the downurl.
                    val rendition = VideoRendition(
                        videoRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Video, videoId),
                        providerFamily = RemoteCatalogProvider.Kugou, codecFamily = "AVC_H264", providerTier = "sd", providerHash = hash,
                    )
                    val sourceContext = KugouAnonymousContext(context.deviceContext.mid, context.deviceContext.uuid,
                        requireNotNull(context.deviceContext.dfid), context.accountIdentity.nativeUserId)
                    try {
                        check(current())
                        val source = json(KugouVideoSourceRequestFactory(sourceContext).create(rendition), "source")
                        check(current())
                        val item = source.getAsJsonObject("data")?.getAsJsonObject(hash)
                            ?: source.getAsJsonObject("data")?.getAsJsonObject(hash.uppercase())
                        val sourceOk = source["status"]?.asInt == 1 && item?.get("downurl")?.asString?.isNotBlank() == true
                        val size = sourceFilesize(item)
                        val sizeType = item?.get("filesize")?.let {
                            when { !it.isJsonPrimitive -> "invalid"; it.asJsonPrimitive.isString -> "string"; it.asJsonPrimitive.isNumber -> "number"; else -> "invalid" }
                        } ?: "missing"
                        emit("source behavior=${behavior.wireValue} status=${source["status"]?.asInt} errcode=${source["errcode"]?.asInt} exact_hash_key=${item != null} source_present=$sourceOk source_filesize=$size filesize_type=$sizeType filesize_field=data[exact_hash].filesize provenance=source_response session_current_after=true")
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) {
                        // A PLAY source failure cannot consume or suppress the independent DOWNLOAD check.
                        emit("source behavior=${behavior.wireValue} failure_type=${failure.javaClass.simpleName} session_current_after=${current()}")
                    }
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { emit("stopped_exception_type=${failure.javaClass.simpleName}") }
        finally {
            emit("counts identity=$identityCount relation=$relationCount play=${wire.count(StandardMvBehavior.PLAY)} download=${wire.count(StandardMvBehavior.DOWNLOAD)} source=$sourceCount probe=0 media_bytes=0")
            http.connectionPool.evictAll(); http.dispatcher.executorService.shutdown()
        }
    }

    @Test fun sourceFilesizeAcceptsCanonicalStringWithoutCoercion() {
        assertEquals(25324955L, sourceFilesize(JsonParser.parseString("""{"filesize":"25324955"}""").asJsonObject))
        assertEquals(25324955L, sourceFilesize(JsonParser.parseString("""{"filesize":25324955}""").asJsonObject))
        for (value in listOf("null", "true", "[]", "{}", "\"1.5\"", "\"-1\"", "\"0\"", "\"01\"", "\"9223372036854775808\"")) {
            assertNull(sourceFilesize(JsonParser.parseString("""{"filesize":$value}""").asJsonObject))
        }
    }

    private fun sourceFilesize(item: JsonObject?): Long? = item?.get("filesize")
        ?.takeIf { it.isJsonPrimitive && (it.asJsonPrimitive.isString || it.asJsonPrimitive.isNumber) }
        ?.asString?.takeIf { Regex("[1-9][0-9]*").matches(it) }?.toLongOrNull()

    private fun reference(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 255) }.take(20)
}
