package com.wenking.samoyedmusic.feature.video

import androidx.media3.common.PlaybackException
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Media3FailureDiagnosticTest {
    @Test fun dnsRootCauseIsClassifiedWithoutLeakingMessage() {
        val root = UnknownHostException("secret.example?token=private")
        val failure = PlaybackException("https://secret.example?token=private", root, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        val result = classifyMedia3Failure(failure)
        assertEquals("DNS", result.classification)
        assertEquals(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, result.errorCode)
        assertEquals(listOf("PlaybackException", "UnknownHostException"), result.exceptionClasses)
        assertFalse(result.toString().contains("private"))
        assertFalse(result.toString().contains("secret.example"))
    }

    @Test fun timeoutTakesPriorityOverGenericIo() {
        val failure = PlaybackException("source error", IOException("outer", SocketTimeoutException("private")), PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
        val result = classifyMedia3Failure(failure)
        assertEquals("TIMEOUT", result.classification)
        assertEquals(listOf("PlaybackException", "IOException", "SocketTimeoutException"), result.exceptionClasses)
    }

    @Test fun genericMedia3FailureDoesNotInventHttp() {
        val failure = PlaybackException("private", null, PlaybackException.ERROR_CODE_DECODING_FAILED)
        val result = classifyMedia3Failure(failure)
        assertEquals("MEDIA3", result.classification)
        assertEquals(null, result.httpResponseCode)
        assertFalse(result.toString().contains("private"))
    }

    @Test fun liteHttpFailureRetainsOnlySafeStatusRangeAndInvariant() {
        val root = LiteVideoTransportException(
            invariant = "LITE_NONZERO_RANGE_REQUIRES_206",
            httpResponseCode = 200,
            requestPositionCategory = "NONZERO",
        )
        val failure = PlaybackException(
            "https://private.example/path?token=never-retain",
            root,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        )

        val result = classifyMedia3Failure(failure)

        assertEquals("HTTP_STATUS", result.classification)
        assertEquals(200, result.httpResponseCode)
        assertEquals("NONZERO", result.requestPositionCategory)
        assertEquals("LITE_NONZERO_RANGE_REQUIRES_206", result.invariant)
        assertEquals(
            listOf("PlaybackException", "LiteVideoTransportException"),
            result.exceptionClasses,
        )
        assertFalse(result.toString().contains("private.example"))
        assertFalse(result.toString().contains("never-retain"))
    }

    @Test fun connectAndTlsRootCausesAreClassified() {
        val connect = classifyMedia3Failure(
            PlaybackException(
                "private",
                IOException("outer", ConnectException("secret")),
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            ),
        )
        val tls = classifyMedia3Failure(
            PlaybackException(
                "private",
                SSLException("secret"),
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            ),
        )

        assertEquals("CONNECT", connect.classification)
        assertEquals("TLS", tls.classification)
        assertFalse(connect.toString().contains("secret"))
        assertFalse(tls.toString().contains("secret"))
    }
}
