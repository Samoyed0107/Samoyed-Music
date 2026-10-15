package com.wenking.samoyedmusic.feature.playlist.remote

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import org.junit.Assert.*
import org.junit.Test

class LiteMembershipDiagnosticsTest {
    private val parser = KugouPlaylistTracksResponseParser(liteAnonymous = true)

    private fun body(rows: String, count: Int = 1, begin: Int = 0) =
        """{"status":1,"error_code":0,"data":{"begin_idx":$begin,"pagesize":100,"count":$count,"songs":[$rows]}}"""
    private val song = """{"mixsongid":"782301","name":"Offline","timelen":1000}"""

    @Test fun successfulPageCarriesSafeCounts() {
        val stages = mutableListOf<LiteMembershipDiagnosticSink.Stage>()
        val result = parser.parse(body(song)) { stage, _, _, _, _ -> stages += stage }
        assertTrue(result is RemoteDataResult.Success)
        assertEquals(listOf(LiteMembershipDiagnosticSink.Stage.PROVIDER_ENVELOPE), stages)
    }

    @Test fun validZeroIsNotRejected() {
        val result = parser.parse(body("", count = 0))
        assertTrue(result is RemoteDataResult.Success)
        assertEquals(0, (result as RemoteDataResult.Success).value.rawRowCount)
    }

    @Test fun identitylessRowsAreCountedWithoutLoggingIdentity() {
        val events = mutableListOf<String>()
        val sink = LiteMembershipDiagnosticSink(true, events::add)
        parser.parse(body("""{"name":"SECRET_ROW_TITLE"}""")) { stage, code, raw, mapped, status ->
            if (stage == LiteMembershipDiagnosticSink.Stage.IDENTITYLESS_ROWS)
                sink.emit(12, 0, stage, raw = raw, mapped = mapped, code = code, providerStatus = status)
        }
        assertEquals(1, events.size)
        assertTrue(events.single().contains("stage=IDENTITYLESS_ROWS"))
        assertTrue(events.single().contains("rawRowCount=1 mappedRowCount=0"))
        assertFalse(events.single().contains("SECRET_ROW_TITLE"))
    }

    @Test fun malformedEnvelopeIsClassified() {
        val stages = mutableListOf<LiteMembershipDiagnosticSink.Stage>()
        assertTrue(parser.parse("{") { stage, _, _, _, _ -> stages += stage } is RemoteDataResult.Failure)
        assertEquals(listOf(LiteMembershipDiagnosticSink.Stage.PROVIDER_ENVELOPE,
            LiteMembershipDiagnosticSink.Stage.ENVELOPE_SCHEMA), stages)
    }

    @Test fun providerBusinessFailureUsesValidatedNumericCode() {
        val events = mutableListOf<String>()
        val sink = LiteMembershipDiagnosticSink(true, events::add)
        parser.parse("""{"status":0,"error_code":20006,"error_msg":"SECRET_PROVIDER_MESSAGE"}""") { stage, code, raw, mapped, status ->
            if (stage == LiteMembershipDiagnosticSink.Stage.PROVIDER_FAILURE)
                sink.emit(33, 1, stage, code = code, raw = raw, mapped = mapped, providerStatus = status)
        }
        assertTrue(events.single().contains("providerCode=20006"))
        assertFalse(events.single().contains("SECRET_PROVIDER_MESSAGE"))
    }

    @Test fun strictDiagnosticProjectionAndNestedFailure() {
        val cases = listOf(
            """{"status":0,"error_code":"20006"}""" to (null to 0),
            """{"status":"1","error_code":0,"data":{"begin_idx":0,"pagesize":100,"count":0,"songs":[]}}""" to (0 to null),
            """{"status":0,"error_code":20006,"data":{"songs":{}}}""" to (20006 to 0),
            """{"status":1,"error_code":1.5}""" to (null to 1),
            """{"status":1,"error_code":2147483648}""" to (null to 1),
        )
        for ((body, expected) in cases) {
            val observations = mutableListOf<Pair<Int?, Int?>>()
            parser.parse(body) { stage, code, _, _, status ->
                if (stage == LiteMembershipDiagnosticSink.Stage.PROVIDER_ENVELOPE)
                    observations += code to status
            }
            assertEquals(expected, observations.single())
        }
    }

    @Test fun nullRowIsExceptionalAndDiagnosedWithoutBusinessConversion() {
        val stages = mutableListOf<LiteMembershipDiagnosticSink.Stage>()
        try {
            parser.parse(body("null")) { stage, _, _, _, _ -> stages += stage }
            fail("null row must retain inherited exception")
        } catch (_: NullPointerException) {
            assertEquals(LiteMembershipDiagnosticSink.Stage.ROW_SCHEMA_EXCEPTION, stages.last())
        }
    }

    @Test fun invalidRowIsSeparateFromIdentityless() {
        val stages = mutableListOf<LiteMembershipDiagnosticSink.Stage>()
        val result = parser.parse(body("""{"mixsongid":"11","name":""}""")) { stage, _, _, _, _ -> stages += stage }
        assertTrue(result is RemoteDataResult.Failure)
        assertEquals(LiteMembershipDiagnosticSink.Stage.ROW_MAPPING_REJECTION, stages.last())
    }

    @Test fun diagnosticSinkIsNonThrowing() {
        val sink = LiteMembershipDiagnosticSink(true) { throw IllegalStateException("unsafe") }
        sink.emit(1, 0, LiteMembershipDiagnosticSink.Stage.SELECTED_ACCEPTED)
    }

    @Test fun diagnosticSinkBoundsIntegersAndHasFixedVocabulary() {
        val events = mutableListOf<String>()
        LiteMembershipDiagnosticSink(true, events::add).emit(5, 2,
            LiteMembershipDiagnosticSink.Stage.HTTP_STATUS, -1, 1000001, 0, 42, 40, -20)
        assertTrue(events.single().contains("beginIndex=NA pageSize=NA returnedTotal=0"))
        assertTrue(events.single().contains("providerCode=NA"))
    }
}
