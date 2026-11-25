package com.wenking.samoyedmusic.playback

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CancellationException
import javax.net.ssl.SSLException

internal enum class RemoteMediaLoadFailure {
    Network,
    Timeout,
    ExpiredUrl,
    HttpAccessRejected,
    StaleGuard;

    val isTransient: Boolean get() = this == Network || this == Timeout
}

internal class RemoteMediaLoadException(
    val failure: RemoteMediaLoadFailure,
    message: String,
    cause: IOException? = null,
) : IOException(message, cause)

internal class RemoteMediaHttpException(val status: Int) : IOException("Remote audio HTTP $status")

@UnstableApi
internal fun PlaybackException.remoteMediaLoadFailure(): RemoteMediaLoadFailure? {
    if (this is ExoPlaybackException && type != ExoPlaybackException.TYPE_SOURCE) return null
    return classifyRemoteMediaLoadFailure(this)
}

@UnstableApi
internal fun classifyRemoteMediaLoadFailure(error: Throwable): RemoteMediaLoadFailure? {
    var networkFailure: RemoteMediaLoadFailure? = null
    for (cause in generateSequence(error) { it.cause }) {
        when (cause) {
            is RemoteMediaLoadException -> return cause.failure
            is RemoteMediaHttpException -> return remoteHttpFailure(cause.status)
            is HttpDataSource.InvalidResponseCodeException -> return remoteHttpFailure(cause.responseCode)
            is HttpDataSource.InvalidContentTypeException,
            is HttpDataSource.CleartextNotPermittedException,
            is SSLException,
            is ProtocolException,
            is EOFException,
            is CancellationException -> return null
            is SocketTimeoutException -> networkFailure = RemoteMediaLoadFailure.Timeout
            is InterruptedIOException -> return null
            is SocketException, is UnknownHostException -> {
                if (networkFailure == null) networkFailure = RemoteMediaLoadFailure.Network
            }
            is PlaybackException -> when (cause.errorCode) {
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> networkFailure = RemoteMediaLoadFailure.Network
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> networkFailure = RemoteMediaLoadFailure.Timeout
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> Unit
                else -> return null
            }
        }
    }
    return networkFailure
}

@UnstableApi
internal fun Throwable.remoteMediaHttpStatus(): Int? = generateSequence(this) { it.cause }
    .firstNotNullOfOrNull { cause ->
        when (cause) {
            is RemoteMediaHttpException -> cause.status
            is HttpDataSource.InvalidResponseCodeException -> cause.responseCode
            else -> null
        }
    }

private fun remoteHttpFailure(status: Int): RemoteMediaLoadFailure? = when (status) {
    401, 403 -> RemoteMediaLoadFailure.HttpAccessRejected
    410 -> RemoteMediaLoadFailure.ExpiredUrl
    408, 504 -> RemoteMediaLoadFailure.Timeout
    500, 502, 503, 599 -> RemoteMediaLoadFailure.Network
    else -> null
}

/** A short HTTP body with a known byte count must reach Media3 as a load error. */
@UnstableApi
internal class RemoteHttpBodyDataSource(private val delegate: DataSource) : DataSource by delegate {
    private var remaining = C.LENGTH_UNSET.toLong()

    override fun open(dataSpec: DataSpec): Long {
        remaining = C.LENGTH_UNSET.toLong()
        val length = delegate.open(dataSpec)
        // For a caller-specified length, the server may legally return a smaller range.
        if (dataSpec.length == C.LENGTH_UNSET.toLong() && delegate.uri?.scheme in setOf("http", "https")) {
            remaining = length
        }
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = try {
            delegate.read(buffer, offset, length)
        } catch (error: IOException) {
            val cause = error.cause ?: error
            if (remaining > 0 && (cause is EOFException ||
                    (cause is ProtocolException && cause.message == "unexpected end of stream"))
            ) throw truncatedHttpBody(error)
            throw error
        }
        if (remaining > 0 && count == C.RESULT_END_OF_INPUT) throw truncatedHttpBody()
        if (remaining >= 0 && count > 0) remaining -= count
        return count
    }

    private fun truncatedHttpBody(cause: IOException? = null) = RemoteMediaLoadException(
        RemoteMediaLoadFailure.Network, "Remote audio HTTP body ended before its declared length", cause,
    )
}
