package com.wenking.samoyedmusic.feature.video

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoSourceTransportDecision
import com.wenking.samoyedmusic.data.remote.kugou.LiteVideoSourceTransportPolicy
import java.io.IOException
import java.net.URI

internal object VideoTransportPolicy {
    private val approvedCleartextHosts = setOf(
        "fsmvandroid.kugou.com",
        "fsmvandroid.tx.kugou.com",
        "fsmvpc.kugou.com",
        "fsmvpc.tx.kugou.com",
    )

    fun isApproved(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
        if (!uri.isAbsolute || uri.isOpaque || uri.rawUserInfo != null || uri.rawFragment != null) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host?.takeIf(String::isNotBlank) ?: return false
        if (isLocalOrIpLiteral(host)) return false
        val port = uri.port
        if (port != -1 && !((scheme == "http" && port == 80) || (scheme == "https" && port == 443))) return false
        return scheme == "https" || host in approvedCleartextHosts
    }

    private fun isLocalOrIpLiteral(host: String): Boolean {
        if (host.equals("localhost", ignoreCase = true) || host.endsWith(".localhost", ignoreCase = true)) return true
        if (':' in host) return true
        return host.all { it.isDigit() || it == '.' }
    }

    fun approvedUrls(source: ResolvedVideoSource): List<String> =
        (listOf(source.primaryUrl) + source.backupUrls)
            .filter { rawUrl ->
                when (source.remoteTransportPolicy) {
                    VideoRemoteTransportPolicy.SharedDefault -> isApproved(rawUrl)
                    VideoRemoteTransportPolicy.LiteZeroRedirectNoCredentials -> {
                        val uri = runCatching { URI(rawUrl) }.getOrNull()
                        uri != null &&
                            LiteVideoSourceTransportPolicy.classify(uri, redirectCount = 0) ==
                            LiteVideoSourceTransportDecision.ACCEPTED_EVIDENCED_HTTP
                    }
                }
            }
            .distinct()

    fun shouldAttemptBackup(failure: Throwable): Boolean = failure is IOException
}

internal fun videoFailoverDataSourceFactory(
    source: ResolvedVideoSource,
    delegateFactory: DataSource.Factory,
): DataSource.Factory {
    val approvedUrls = VideoTransportPolicy.approvedUrls(source)
    return DataSource.Factory {
        VideoFailoverDataSource(
            candidates = approvedUrls,
            delegateFactory = delegateFactory,
            isCurrentAuthority = source.isCurrentAuthority,
        )
    }
}

private class VideoFailoverDataSource(
    private val candidates: List<String>,
    private val delegateFactory: DataSource.Factory,
    private val isCurrentAuthority: () -> Boolean,
) : DataSource {
    private val transferListeners = mutableListOf<TransferListener>()
    private var delegate: DataSource? = null
    private var originalDataSpec: DataSpec? = null
    private var activeCandidateIndex: Int = -1
    private var bytesRead: Long = 0L

    override fun addTransferListener(transferListener: TransferListener) {
        transferListeners += transferListener
        delegate?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        check(delegate == null) { "Video DataSource is already open." }
        if (candidates.isEmpty()) throw IOException("No approved Video transport source is available.")
        originalDataSpec = dataSpec
        activeCandidateIndex = -1
        bytesRead = 0L
        return openFromCandidate(startIndex = 0, dataSpec = dataSpec)
    }

    private fun openFromCandidate(startIndex: Int, dataSpec: DataSpec): Long {
        var lastFailure: IOException? = null
        for (index in startIndex until candidates.size) {
            requireCurrentAuthority()
            val candidateUrl = candidates[index]
            val candidate = delegateFactory.createDataSource().also { dataSource ->
                transferListeners.forEach(dataSource::addTransferListener)
            }
            try {
                requireCurrentAuthority()
                val length = candidate.open(dataSpec.withUri(Uri.parse(candidateUrl)))
                delegate = candidate
                activeCandidateIndex = index
                return length
            } catch (failure: IOException) {
                runCatching { candidate.close() }
                lastFailure = failure
            }
        }
        throw IOException("All approved Video transport sources failed.", lastFailure)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        requireCurrentAuthority()
        val current = requireNotNull(delegate) { "Video DataSource is not open." }
        return try {
            current.read(buffer, offset, length).also { count ->
                if (count > 0) bytesRead += count.toLong()
            }
        } catch (failure: IOException) {
            if (!VideoTransportPolicy.shouldAttemptBackup(failure)) throw failure
            runCatching { current.close() }
            delegate = null
            val initial = requireNotNull(originalDataSpec) { "Video DataSource lost its original DataSpec." }
            val resumed = initial.subrange(bytesRead)
            openFromCandidate(activeCandidateIndex + 1, resumed)
            read(buffer, offset, length)
        }
    }

    override fun getUri(): Uri? = delegate?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = delegate?.responseHeaders.orEmpty()

    private fun requireCurrentAuthority() {
        if (!isCurrentAuthority()) throw IOException("Video source authority is no longer current.")
    }

    override fun close() {
        val current = delegate
        delegate = null
        originalDataSpec = null
        activeCandidateIndex = -1
        bytesRead = 0L
        current?.close()
    }
}
