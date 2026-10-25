package com.wenking.samoyedmusic.diagnostics

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import com.wenking.samoyedmusic.data.remote.kugou.KugouHttpClient
import com.wenking.samoyedmusic.data.remote.kugou.KugouLiteSearchRequestFactory
import com.wenking.samoyedmusic.data.remote.kugou.newKugouLiteSearchHttpClient
import com.wenking.samoyedmusic.feature.search.remote.KugouLiteSearchResponseParser
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Debug-only, ADB-driven exact identity probe.
 *
 * It never emits a raw MixSongID or provider hash. Each invocation performs exactly one bounded
 * anonymous Lite Search page so WebCodex can orchestrate page-by-page without a long-lived
 * BroadcastReceiver.
 */
class FavoriteExactSearchProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val query = intent.getStringExtra(EXTRA_QUERY)?.trim().orEmpty()
        val page = intent.getIntExtra(EXTRA_PAGE, 1)
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                runProbe(context, query, page)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun runProbe(context: Context, query: String, page: Int) {
        val lines = mutableListOf<String>()
        fun finish(result: String) {
            lines += "END result=$result"
            writeResult(context, lines)
        }

        val target = LiteHashIdentityCorrelationDiagnostics.lastFavoritePlaybackMixSongIdForDebug()
        if (target == null) {
            finish("TARGET_NOT_READY")
            return
        }
        if (query.isBlank() || page !in 1..MAX_PAGE) {
            finish("INVALID_INPUT")
            return
        }

        lines += "TARGET READY"
        lines += "PAGE index=$page"
        val request = runCatching {
            KugouLiteSearchRequestFactory().createDiagnosticsPage(query, page)
        }.getOrElse {
            finish("REQUEST_REJECTED")
            return
        }
        val transport = KugouHttpClient(newKugouLiteSearchHttpClient()).execute(request)
        val response = when (transport) {
            is RemoteDataResult.Failure -> {
                finish("TRANSPORT_FAILURE")
                return
            }
            is RemoteDataResult.Success -> transport.value
        }
        if (response.statusCode !in 200..299) {
            lines += "HTTP class=NON_2XX"
            finish("HTTP_FAILURE")
            return
        }

        val parsed = when (val parsedResult = KugouLiteSearchResponseParser().parse(response.body)) {
            is RemoteDataResult.Failure -> {
                finish("PARSE_FAILURE")
                return
            }
            is RemoteDataResult.Success -> parsedResult.value
        }
        lines += "PAGE_RESULT rows=${parsed.songs.size} total=${parsed.total}"
        val matches = parsed.songs.filter { it.mixSongId?.trim() == target }
        if (matches.size > 1) {
            finish("EXACT_ID_AMBIGUOUS")
            return
        }
        val match = matches.singleOrNull()
        if (match == null) {
            val complete = parsed.songs.isEmpty() || page * PAGE_SIZE >= parsed.total
            lines += "MATCH NOT_FOUND"
            lines += "SEARCH_COMPLETE $complete"
            finish(if (complete) "NOT_FOUND_COMPLETE" else "NOT_FOUND_PAGE")
            return
        }

        LiteHashIdentityCorrelationDiagnostics.registerSearch(target, match.fileHash)
        val searchRelations = LiteHashIdentityCorrelationDiagnostics.relations(
            mixSongId = target,
            requestHash = null,
            returnedHash = null,
            returnedStandardHash = null,
        ).filter { it.name.startsWith("SEARCH_") }
            .sortedBy { it.name }
        lines += "MATCH FOUND"
        lines += "SEARCH_HASH ${if (match.fileHash?.trim()?.matches(HASH_REGEX) == true) "VALID" else "MISSING_OR_INVALID"}"
        lines += "RELATIONS ${searchRelations.joinToString(",") { it.name }}"
        finish("FOUND")
    }

    private fun writeResult(context: Context, lines: List<String>) {
        val target = File(context.filesDir, RESULT_FILE)
        val temp = File(context.filesDir, "$RESULT_FILE.tmp")
        temp.writeText(lines.joinToString(separator = "\n", postfix = "\n"))
        check(temp.renameTo(target) || run {
            target.writeText(temp.readText())
            temp.delete()
            true
        })
    }

    private companion object {
        const val ACTION = "com.wenking.samoyedmusic.DEBUG_FAVORITE_EXACT_SEARCH_PROBE"
        const val EXTRA_QUERY = "query"
        const val EXTRA_PAGE = "page"
        const val RESULT_FILE = "favorite-exact-search-probe.txt"
        const val PAGE_SIZE = 30
        const val MAX_PAGE = 50
        val HASH_REGEX = Regex("(?i)[0-9a-f]{32}")
    }
}
