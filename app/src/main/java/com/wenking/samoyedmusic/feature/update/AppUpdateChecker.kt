package com.wenking.samoyedmusic.feature.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Immutable
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.BuildConfig
import java.io.IOException
import java.math.BigDecimal
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionSpec
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

object AppUpdateContract {
    const val MANIFEST_URL: String =
        "https://raw.githubusercontent.com/Samoyed0107/Samoyed-Music/main/update/version.json"
    const val RELEASES_URL: String =
        "https://github.com/Samoyed0107/Samoyed-Music/releases"
    const val AUTO_CHECK_INTERVAL_MILLIS: Long = 12L * 60L * 60L * 1000L
    internal const val MAX_MANIFEST_BYTES: Long = 64L * 1024L
}

@Immutable
data class RemoteAppVersion(
    val versionCode: Long,
    val versionName: String,
    val releaseNotes: List<String> = emptyList(),
) {
    val displayVersionName: String
        get() {
            val cleaned = versionName.trim().removePrefix("v").removePrefix("V")
            return if (cleaned.isEmpty()) versionName.trim() else "v$cleaned"
        }
}

sealed interface AppUpdateFetchResult {
    data class Success(val remote: RemoteAppVersion) : AppUpdateFetchResult
    data object Failure : AppUpdateFetchResult
}

fun isRemoteVersionNewer(remoteVersionCode: Long, installedVersionCode: Long): Boolean =
    remoteVersionCode > installedVersionCode

fun shouldRunAutoUpdateCheck(
    lastSuccessfulCheckAtMillis: Long?,
    nowMillis: Long,
    intervalMillis: Long = AppUpdateContract.AUTO_CHECK_INTERVAL_MILLIS,
): Boolean {
    if (lastSuccessfulCheckAtMillis == null) return true
    if (nowMillis < lastSuccessfulCheckAtMillis) return true
    return (nowMillis - lastSuccessfulCheckAtMillis) >= intervalMillis
}

fun parseRemoteAppVersion(json: String): RemoteAppVersion? {
    if (json.isBlank()) return null
    return try {
        val root = JsonParser.parseString(json)
        if (!root.isJsonObject) return null
        val obj = root.asJsonObject

        val versionCode = parseStrictPositiveLong(obj.get("versionCode")) ?: return null
        val versionNameElement = obj.get("versionName")
        if (versionNameElement == null || !versionNameElement.isJsonPrimitive || !versionNameElement.asJsonPrimitive.isString) {
            return null
        }
        val versionName = versionNameElement.asString.trim()
        if (versionName.isEmpty()) return null

        val notesElement = obj.get("releaseNotes")
        val releaseNotes = when {
            notesElement == null || notesElement.isJsonNull -> emptyList()
            !notesElement.isJsonArray -> return null
            else -> {
                val notes = ArrayList<String>()
                for (item in notesElement.asJsonArray) {
                    if (item == null || !item.isJsonPrimitive || !item.asJsonPrimitive.isString) {
                        return null
                    }
                    val trimmed = item.asString.trim()
                    if (trimmed.isNotEmpty()) {
                        notes.add(trimmed)
                    }
                }
                notes
            }
        }

        RemoteAppVersion(
            versionCode = versionCode,
            versionName = versionName,
            releaseNotes = releaseNotes,
        )
    } catch (_: Exception) {
        null
    }
}

private fun parseStrictPositiveLong(element: JsonElement?): Long? {
    if (element == null || !element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    if (!primitive.isNumber) return null
    return try {
        val decimal = BigDecimal(primitive.asString.trim())
        val longValue = decimal.longValueExact()
        longValue.takeIf { it > 0L }
    } catch (_: Exception) {
        null
    }
}

interface AppUpdateThrottleStore {
    fun readLastSuccessfulAutoCheckAtMillis(): Long?
    fun recordSuccessfulAutoCheck(timestampMillis: Long)
}

class SharedPreferencesAppUpdateThrottleStore(
    context: Context,
) : AppUpdateThrottleStore {
    private val appContext = context.applicationContext
    private val preferences by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        appContext.getSharedPreferences(
            PREFERENCES_NAME,
            Context.MODE_PRIVATE,
        )
    }

    override fun readLastSuccessfulAutoCheckAtMillis(): Long? {
        val stored = preferences.getLong(KEY_LAST_AUTO_CHECK_SUCCESS_AT_MS, MISSING_TIMESTAMP)
        return stored.takeIf { it >= 0L }
    }

    override fun recordSuccessfulAutoCheck(timestampMillis: Long) {
        preferences.edit()
            .putLong(KEY_LAST_AUTO_CHECK_SUCCESS_AT_MS, timestampMillis)
            .commit()
    }

    companion object {
        internal const val PREFERENCES_NAME: String = "samoyed_app_update_v1"
        internal const val KEY_LAST_AUTO_CHECK_SUCCESS_AT_MS: String = "last_auto_check_success_at_ms"
        private const val MISSING_TIMESTAMP: Long = -1L
    }
}

interface AppUpdateRemoteDataSource {
    suspend fun fetchLatestVersion(): AppUpdateFetchResult
}

/**
 * Clean standalone manifest fetcher using OkHttp without any Kugou headers, cookies,
 * DFID, account credentials, or proxy overrides.
 */
class OkHttpAppUpdateRemoteDataSource(
    private val manifestUrl: String = AppUpdateContract.MANIFEST_URL,
    private val clientProvider: () -> OkHttpClient = ::defaultClient,
) : AppUpdateRemoteDataSource {
    constructor(
        manifestUrl: String,
        client: OkHttpClient,
    ) : this(
        manifestUrl = manifestUrl,
        clientProvider = { client },
    )

    private val client: OkHttpClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        clientProvider()
    }
    override suspend fun fetchLatestVersion(): AppUpdateFetchResult = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(manifestUrl)
                .get()
                .header("Accept", "application/json")
                .header("Cache-Control", "no-cache")
                .build()
            val call = client.newCall(request)
            val response = call.awaitResponse()
            response.use { res ->
                if (res.code != 200) return@withContext AppUpdateFetchResult.Failure
                val body = res.body ?: return@withContext AppUpdateFetchResult.Failure
                val source = body.source()
                if (source.request(AppUpdateContract.MAX_MANIFEST_BYTES + 1L)) {
                    return@withContext AppUpdateFetchResult.Failure
                }
                val payload = body.string()
                val parsed = parseRemoteAppVersion(payload)
                if (parsed != null) {
                    AppUpdateFetchResult.Success(parsed)
                } else {
                    AppUpdateFetchResult.Failure
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AppUpdateFetchResult.Failure
        }
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followSslRedirects(false)
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS))
            .cookieJar(CookieJar.NO_COOKIES)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }
}

private suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation {
        cancel()
    }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) {
                continuation.resumeWith(Result.failure(e))
            }
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) {
                continuation.resume(response)
            } else {
                response.close()
            }
        }
    })
}

fun installedAppVersionCode(context: Context): Long = runCatching {
    context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
}.getOrElse {
    BuildConfig.VERSION_CODE.toLong()
}

fun buildAppUpdateReleasesIntent(
    url: String = AppUpdateContract.RELEASES_URL,
    addNewTaskFlag: Boolean = false,
): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    .addCategory(Intent.CATEGORY_BROWSABLE)
    .apply {
        if (addNewTaskFlag) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

fun openAppUpdateReleasesPage(
    context: Context,
    url: String = AppUpdateContract.RELEASES_URL,
): Boolean = runCatching {
    context.startActivity(
        buildAppUpdateReleasesIntent(
            url = url,
            addNewTaskFlag = context !is Activity,
        ),
    )
    true
}.getOrDefault(false)
