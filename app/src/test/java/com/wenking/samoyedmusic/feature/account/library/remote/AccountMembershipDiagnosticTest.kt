package com.wenking.samoyedmusic.feature.account.library.remote

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountMembershipDiagnostic
import com.wenking.samoyedmusic.feature.account.library.AccountMembershipDiagnosticContext
import com.wenking.samoyedmusic.feature.account.library.AccountMembershipFailReason
import com.wenking.samoyedmusic.feature.account.library.AccountMembershipListKind
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import com.wenking.samoyedmusic.feature.account.library.toSafeLogLine
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountMembershipDiagnosticTest {
    @Test
    fun majorFailClosedBranchesHaveExactSanitizedReasons() = runBlocking {
        assertEquals(AccountMembershipFailReason.INVALID_PROVIDER_LIST_OR_TYPE, diagnose(emptyList(), providerType = 2))
        assertEquals(AccountMembershipFailReason.HTTP_STALE_SESSION, diagnose(listOf(AuthenticatedResponse(409, ""))))
        assertEquals(AccountMembershipFailReason.HTTP_RATE_LIMITED, diagnose(listOf(AuthenticatedResponse(429, ""))))
        assertEquals(AccountMembershipFailReason.TRANSPORT_FAILURE, diagnose(listOf(AuthenticatedResponse(599, ""))))
        assertEquals(AccountMembershipFailReason.HTTP_PROVIDER_FAILURE, diagnose(listOf(AuthenticatedResponse(503, ""))))
        assertEquals(AccountMembershipFailReason.BODY_BYTES_MISSING, diagnose(listOf(AuthenticatedResponse(200, "legacy"))))
        assertEquals(
            AccountMembershipFailReason.WIRE_DECODE_FAILED,
            diagnose(listOf(AuthenticatedResponse(200, "binary", bodyBytes = byteArrayOf(0x0a, 0x05, 0x01)))),
        )
        assertEquals(AccountMembershipFailReason.WIRE_STATUS_REJECTED, diagnose(listOf(wireResponse(status = 0, error = 0, data = data(count = 0)))))
        assertEquals(AccountMembershipFailReason.WIRE_ERROR_CODE_REJECTED, diagnose(listOf(wireResponse(status = 1, error = 29999, data = data(count = 0)))))
        assertEquals(AccountMembershipFailReason.WIRE_DATA_MISSING, diagnose(listOf(AuthenticatedResponse(200, "binary", bodyBytes = top(status = 1, error = 0, data = null)))))
        assertEquals(AccountMembershipFailReason.COUNT_MISSING_OR_NEGATIVE, diagnose(listOf(wireResponse(data = data(count = null)))))
        assertEquals(AccountMembershipFailReason.USERID_MISSING_OR_NONPOSITIVE, diagnose(listOf(wireResponse(data = data(count = 0, userId = 0)))))
        assertEquals(AccountMembershipFailReason.LISTID_MISSING_OR_NONPOSITIVE, diagnose(listOf(wireResponse(data = data(count = 0, listId = 0)))))

        val fullPage = List(300) { index -> row(fileId = index + 1, mixSongId = index.toLong() + 101) }
        assertEquals(
            AccountMembershipFailReason.PAGE_ROW_COUNT_EXCEEDS_LIMIT,
            diagnose(listOf(wireResponse(data = data(count = 301, rows = fullPage + row(fileId = 301, mixSongId = 401))))),
        )
        assertEquals(AccountMembershipFailReason.USERID_MISMATCH, diagnose(listOf(wireResponse(data = data(count = 0, userId = 43)))))
        assertEquals(AccountMembershipFailReason.LISTID_MISMATCH, diagnose(listOf(wireResponse(data = data(count = 0, listId = 3004)))))
        assertEquals(AccountMembershipFailReason.PAGE_MISMATCH, diagnose(listOf(wireResponse(data = data(count = 0, page = 2)))))
        assertEquals(AccountMembershipFailReason.PAGESIZE_MISMATCH, diagnose(listOf(wireResponse(data = data(count = 0, pageSize = 299)))))

        assertEquals(
            AccountMembershipFailReason.COUNT_CHANGED,
            diagnose(
                listOf(
                    wireResponse(data = data(count = 301, page = 1, snap = "s1", rows = fullPage)),
                    wireResponse(data = data(count = 302, page = 2, snap = "s2", rows = listOf(row(301, 401)))),
                ),
            ),
        )
        assertEquals(
            AccountMembershipFailReason.LIST_VERSION_CHANGED,
            diagnose(
                listOf(
                    wireResponse(data = data(count = 301, page = 1, listVersion = 9, snap = "s1", rows = fullPage)),
                    wireResponse(data = data(count = 301, page = 2, listVersion = 10, snap = "s2", rows = listOf(row(301, 401)))),
                ),
            ),
        )
        assertEquals(AccountMembershipFailReason.FILEID_MISSING_OR_NONPOSITIVE, diagnose(listOf(wireResponse(data = data(count = 1, rows = listOf(row(fileId = null, mixSongId = 101)))))))
        assertEquals(AccountMembershipFailReason.DUPLICATE_FILEID, diagnose(listOf(wireResponse(data = data(count = 2, rows = listOf(row(1, 101), row(1, 102)))))))
        assertEquals(AccountMembershipFailReason.ACCUMULATED_ROWS_EXCEED_COUNT, diagnose(listOf(wireResponse(data = data(count = 0, rows = listOf(row(1, 101)))))))
        assertEquals(AccountMembershipFailReason.SNAP_MISSING_BEFORE_COMPLETE, diagnose(listOf(wireResponse(data = data(count = 301, page = 1, snap = null, rows = fullPage)))))
        assertEquals(AccountMembershipFailReason.SHORT_PAGE_BEFORE_COMPLETE, diagnose(listOf(wireResponse(data = data(count = 301, page = 1, snap = "s1", rows = listOf(row(1, 101)))))))
        assertEquals(AccountMembershipFailReason.MAX_PAGES_BEFORE_COMPLETE, diagnose(listOf(wireResponse(data = data(count = 600, page = 1, snap = "s1", rows = fullPage))), maxPages = 1))
    }

    @Test
    fun invalidProviderInputRemainsInvalidResponseWhenDiagnosticSinkThrowsWithoutProviderRequest() = runBlocking {
        var providerRequestCount = 0
        val context = AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
            sessionGeneration = SessionGeneration(1),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
            executor = AuthenticatedRequestExecutor {
                providerRequestCount += 1
                error("provider request must not execute for invalid provider input")
            },
        )

        val result = runCatching {
            KugouAccountReadRepository(diagnosticSink = { error("diagnostic sink failure") })
                .readPlaylistMembership(
                    context,
                    "3003",
                    2,
                    AccountMembershipDiagnosticContext("attempt-throwing-sink", AccountMembershipListKind.ORDINARY),
                )
        }

        assertTrue("diagnostic failure must not escape", result.isSuccess)
        assertEquals(
            AccountReadResult.Failure(AccountReadFailure.InvalidResponse),
            result.getOrThrow(),
        )
        assertEquals(0, providerRequestCount)
    }

    @Test
    fun diagnosticRecordsAllowedStructuralEvidenceAndSafeLogLineDoesNotExposeRawIdsOrSecrets() = runBlocking {
        val diagnostics = mutableListOf<AccountMembershipDiagnostic>()
        val rawAccountId = "98765432123456789"
        val rawProviderListId = "87654321"
        val authSecret = "ACCOUNT_AUTH_SECRET_SENTINEL"
        val fullUrl = "https://account-diagnostic-secret.invalid/path?token=URL_SECRET_SENTINEL"
        val rawBytesSecret = "RAW_BYTES_SECRET_SENTINEL"
        val artistSecret = "ARTIST_SECRET_SENTINEL"
        val albumSecret = "ALBUM_SECRET_SENTINEL"
        val rawMembershipSecret = "RAW_MEMBERSHIP_SECRET_SENTINEL"
        val titleSecret = "ACCOUNT_TITLE_SECRET_SENTINEL"
        val hashSecret = "ACCOUNT_HASH_SECRET_SENTINEL"
        val tokenSecret = "TOKEN_SECRET_SENTINEL_7F31"
        val vipTokenSecret = "VIP_TOKEN_SECRET_SENTINEL_8A42"
        val cookieSecret = "COOKIE_SECRET_SENTINEL_9B53"
        val signatureSecret = "SIGNATURE_SECRET_SENTINEL_AC64"
        val membershipRow = row(
            fileId = 7,
            mixSongId = 7001,
            resourceHash = hashSecret,
            embeddedSongTitle = titleSecret,
            artist = artistSecret,
            album = albumSecret,
            rawMembershipContent = rawMembershipSecret,
        )
        val membershipRowText = String(membershipRow, Charsets.UTF_8)
        assertTrue("title sentinel must enter raw membership-row fixture", membershipRowText.contains(titleSecret))
        assertTrue("hash sentinel must enter raw membership-row fixture", membershipRowText.contains(hashSecret))
        val response = wireResponse(
            data = data(
                count = 1,
                userId = rawAccountId.toLong(),
                listId = rawProviderListId.toInt(),
                rows = listOf(membershipRow),
            ),
            rawBytesMarker = rawBytesSecret,
        ).copy(
            body = fullUrl,
            safeProviderHeaders = mapOf(
                "Authorization" to "Bearer $authSecret",
                "X-Credential-Token" to tokenSecret,
                "X-Vip-Token" to vipTokenSecret,
                "Set-Cookie" to cookieSecret,
                "X-Request-Signature" to signatureSecret,
            ),
        )
        val result = KugouAccountReadRepository(diagnosticSink = diagnostics::add).readPlaylistMembership(
            context(ArrayDeque(listOf(response)), rawAccountId),
            rawProviderListId,
            0,
            AccountMembershipDiagnosticContext("attempt-safe", AccountMembershipListKind.FAVORITES),
        )

        assertTrue(result is com.wenking.samoyedmusic.feature.account.library.AccountReadResult.Success)
        val diagnostic = diagnostics.single()
        assertEquals(1, diagnostic.rowsWithFileId)
        assertEquals(1, diagnostic.rowsWithMixSongId)
        assertEquals(1, diagnostic.rowsWithEmbeddedSong)
        assertEquals(1, diagnostic.rowsWithResourceHash)
        assertEquals(1, diagnostic.accumulatedRawRowCount)
        assertEquals(0, diagnostic.unresolvedRowCount)
        val line = diagnostic.toSafeLogLine()
        assertTrue(line.contains("attemptCorrelationId=attempt-safe"))
        assertTrue(line.contains("listKind=FAVORITES"))
        assertFalse(line.contains(rawAccountId))
        assertFalse(line.contains(rawProviderListId))
        assertFalse(line.contains(hashSecret))
        assertFalse(line.contains(titleSecret))
        assertFalse(line.contains("SECRET-HASH-VALUE"))
        assertFalse(line.contains("Secret Title"))
        assertFalse(line.contains("providerListId="))
        assertFalse(line.contains("body="))
        assertFalse(line.contains("query="))
        assertFalse(line.contains("token="))
        assertFalse(line.contains("vipToken="))
        assertFalse(line.contains("cookie="))
        assertFalse(line.contains("signature="))
        listOf(
            authSecret,
            "Bearer $authSecret",
            fullUrl,
            "URL_SECRET_SENTINEL",
            rawBytesSecret,
            artistSecret,
            albumSecret,
            rawMembershipSecret,
            titleSecret,
            hashSecret,
            tokenSecret,
            vipTokenSecret,
            cookieSecret,
            signatureSecret,
        ).forEach { sentinel ->
            assertFalse("diagnostic output must not expose $sentinel", line.contains(sentinel))
        }
    }

    private suspend fun diagnose(
        responses: List<AuthenticatedResponse>,
        providerListId: String = "3003",
        providerType: Int = 0,
        maxPages: Int = 2,
    ): AccountMembershipFailReason {
        val diagnostics = mutableListOf<AccountMembershipDiagnostic>()
        KugouAccountReadRepository(maxPages = maxPages, diagnosticSink = diagnostics::add).readPlaylistMembership(
            context(ArrayDeque(responses)),
            providerListId,
            providerType,
            AccountMembershipDiagnosticContext("attempt-classify", AccountMembershipListKind.ORDINARY),
        )
        return requireNotNull(diagnostics.lastOrNull()?.failReason) { "No failure diagnostic: $diagnostics" }
    }

    private fun context(
        responses: ArrayDeque<AuthenticatedResponse>,
        userId: String = "42",
    ) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, userId),
        sessionGeneration = SessionGeneration(1),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { responses.removeFirst() },
    )

    private fun wireResponse(
        status: Int = 1,
        error: Int = 0,
        data: ByteArray? = data(count = 0),
        rawBytesMarker: String? = null,
    ) = AuthenticatedResponse(
        200,
        "legacy-json-must-not-be-used",
        bodyBytes = top(status, error, data, rawBytesMarker),
    )

    private fun top(status: Int, error: Int, data: ByteArray?, rawBytesMarker: String? = null): ByteArray = message(
        f(1, 0, varint(status.toLong())),
        f(2, 0, varint(error.toLong())),
        data?.let { f(3, 2, it) },
        rawBytesMarker?.let { f(99, 2, it.toByteArray()) },
    )

    private fun data(
        count: Int?,
        userId: Long? = 42,
        listId: Int? = 3003,
        listVersion: Int? = 9,
        page: Int? = 1,
        pageSize: Int? = 300,
        snap: String? = "0",
        rows: List<ByteArray> = emptyList(),
    ): ByteArray {
        val fields = mutableListOf<Field?>(
            userId?.let { f(1, 0, varint(it)) },
            listId?.let { f(2, 0, varint(it.toLong())) },
            listVersion?.let { f(3, 0, varint(it.toLong())) },
            f(4, 2, "cursor".toByteArray()),
            count?.let { f(5, 0, varint(it.toLong())) },
            page?.let { f(6, 0, varint(it.toLong())) },
            pageSize?.let { f(7, 0, varint(it.toLong())) },
            snap?.let { f(9, 2, it.toByteArray()) },
        )
        rows.forEach { fields += f(8, 2, it) }
        return message(*fields.toTypedArray())
    }

    private fun row(
        fileId: Int? = 1,
        mixSongId: Long? = 101,
        resourceHash: String? = null,
        embeddedSongTitle: String? = null,
        artist: String? = null,
        album: String? = null,
        rawMembershipContent: String? = null,
    ): ByteArray = message(
        fileId?.let { f(1, 0, varint(it.toLong())) },
        mixSongId?.let { f(2, 0, varint(it)) },
        rawMembershipContent?.let { f(3, 2, it.toByteArray()) },
        resourceHash?.let { f(4, 2, it.toByteArray()) },
        embeddedSongTitle?.let { f(8, 2, embeddedSong(it, artist, album)) },
    )

    private fun embeddedSong(title: String, artist: String?, album: String?): ByteArray {
        val base = message(
            f(1, 2, title.toByteArray()),
            artist?.let { f(2, 2, it.toByteArray()) },
            album?.let { f(3, 2, it.toByteArray()) },
        )
        val author = artist?.let { message(f(2, 2, it.toByteArray())) }
        val albumInfo = album?.let { message(f(1, 2, it.toByteArray())) }
        return message(
            f(1, 2, base),
            author?.let { f(2, 2, it) },
            albumInfo?.let { f(3, 2, it) },
        )
    }

    private fun varint(value: Long): ByteArray = ByteArrayOutputStream().also { out ->
        var remaining = value
        while (remaining and -128L != 0L) {
            out.write((remaining.toInt() and 127) or 128)
            remaining = remaining ushr 7
        }
        out.write(remaining.toInt())
    }.toByteArray()

    private data class Field(val number: Int, val wireType: Int, val payload: ByteArray)
    private fun f(number: Int, wireType: Int, payload: ByteArray) = Field(number, wireType, payload)
    private fun message(vararg fields: Field?): ByteArray = ByteArrayOutputStream().also { out ->
        fields.filterNotNull().forEach { field ->
            out.write(varint(((field.number shl 3) or field.wireType).toLong()))
            if (field.wireType == 2) out.write(varint(field.payload.size.toLong()))
            out.write(field.payload)
        }
    }.toByteArray()
}
