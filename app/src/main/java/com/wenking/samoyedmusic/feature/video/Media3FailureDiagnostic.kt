package com.wenking.samoyedmusic.feature.video

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.HttpDataSource
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Immutable, allowlisted diagnostic without exception messages, URLs or headers. */
internal data class Media3FailureDiagnostic(
    val errorCode: Int,
    val errorCodeName: String,
    val classification: String,
    val exceptionClasses: List<String>,
    val httpResponseCode: Int?,
    val requestPositionCategory: String?,
    val invariant: String?,
)

internal fun classifyMedia3Failure(error: PlaybackException): Media3FailureDiagnostic {
    val chain = generateSequence(error as Throwable) { it.cause }.take(24).toList()
    val http = chain.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
    val lite = chain.filterIsInstance<LiteVideoTransportException>().firstOrNull()
    val category = when {
        lite?.invariant in HTTP_STATUS_INVARIANTS -> "HTTP_STATUS"
        lite != null -> "LITE_TRANSPORT"
        http != null -> "HTTP_STATUS"
        chain.any { it is SSLException } -> "TLS"
        chain.any { it is UnknownHostException } -> "DNS"
        chain.any { it is ConnectException } -> "CONNECT"
        chain.any { it is SocketTimeoutException } -> "TIMEOUT"
        chain.any { it is HttpDataSource.HttpDataSourceException } -> "HTTP_DATASOURCE"
        chain.any { it is DataSourceException } -> "DATASOURCE"
        chain.any { it is IOException } -> "IO"
        else -> "MEDIA3"
    }
    return Media3FailureDiagnostic(
        errorCode = error.errorCode,
        errorCodeName = error.errorCodeName,
        classification = category,
        exceptionClasses = chain.map {
            when (it) {
                is HttpDataSource.InvalidResponseCodeException -> "InvalidResponseCodeException"
                is HttpDataSource.HttpDataSourceException -> "HttpDataSourceException"
                is DataSourceException -> "DataSourceException"
                is LiteVideoTransportException -> "LiteVideoTransportException"
                is SSLException -> "SSLException"
                is UnknownHostException -> "UnknownHostException"
                is ConnectException -> "ConnectException"
                is SocketTimeoutException -> "SocketTimeoutException"
                is IOException -> "IOException"
                is PlaybackException -> "PlaybackException"
                else -> "OtherException"
            }
        },
        httpResponseCode = lite?.httpResponseCode ?: http?.responseCode,
        requestPositionCategory = lite?.requestPositionCategory
            ?: http?.dataSpec?.position?.let { if (it == 0L) "ZERO" else "NONZERO" },
        invariant = lite?.invariant,
    )
}

private val HTTP_STATUS_INVARIANTS = setOf(
    "LITE_REDIRECT_REJECTED",
    "LITE_HTTP_STATUS_REJECTED",
    "LITE_NONZERO_RANGE_REQUIRES_206",
)
