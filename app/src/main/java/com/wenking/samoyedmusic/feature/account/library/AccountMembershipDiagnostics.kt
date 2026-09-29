package com.wenking.samoyedmusic.feature.account.library

import android.util.Log
import java.util.concurrent.atomic.AtomicLong

enum class AccountMembershipFailReason {
    INVALID_PROVIDER_LIST_OR_TYPE,
    PROVIDER_TYPE_NOT_IN_SNAPSHOT,
    HTTP_STALE_SESSION,
    HTTP_RATE_LIMITED,
    TRANSPORT_FAILURE,
    HTTP_PROVIDER_FAILURE,
    BODY_BYTES_MISSING,
    WIRE_DECODE_FAILED,
    WIRE_STATUS_REJECTED,
    WIRE_ERROR_CODE_REJECTED,
    WIRE_DATA_MISSING,
    COUNT_MISSING_OR_NEGATIVE,
    USERID_MISSING_OR_NONPOSITIVE,
    LISTID_MISSING_OR_NONPOSITIVE,
    PAGE_ROW_COUNT_EXCEEDS_LIMIT,
    USERID_MISMATCH,
    LISTID_MISMATCH,
    PAGE_MISMATCH,
    PAGESIZE_MISMATCH,
    COUNT_CHANGED,
    LIST_VERSION_CHANGED,
    FILEID_MISSING_OR_NONPOSITIVE,
    DUPLICATE_FILEID,
    ACCUMULATED_ROWS_EXCEED_COUNT,
    SNAP_MISSING_BEFORE_COMPLETE,
    SHORT_PAGE_BEFORE_COMPLETE,
    MAX_PAGES_BEFORE_COMPLETE,
}

enum class AccountMembershipListKind {
    FAVORITES,
    ORDINARY,
}

data class AccountMembershipDiagnosticContext(
    val attemptCorrelationId: String,
    val listKind: AccountMembershipListKind,
)

data class AccountMembershipDiagnostic(
    val attemptCorrelationId: String,
    val listKind: AccountMembershipListKind,
    val providerType: Int? = null,
    val requestedPage: Int? = null,
    val requestedPageSize: Int? = null,
    val requestSnapPresent: Boolean? = null,
    val httpStatus: Int? = null,
    val bodyBytesPresent: Boolean? = null,
    val bodyBytesLength: Int? = null,
    val wireDecodeSuccess: Boolean? = null,
    val status: Long? = null,
    val errorCode: Long? = null,
    val dataPresent: Boolean? = null,
    val useridPresent: Boolean? = null,
    val listidPresent: Boolean? = null,
    val countPresent: Boolean? = null,
    val pagePresent: Boolean? = null,
    val pagesizePresent: Boolean? = null,
    val listVersionPresent: Boolean? = null,
    val snapPresent: Boolean? = null,
    val count: Int? = null,
    val page: Int? = null,
    val pagesize: Int? = null,
    val rowCount: Int? = null,
    val useridMatches: Boolean? = null,
    val listidMatches: Boolean? = null,
    val rowsWithFileId: Int? = null,
    val rowsWithMixSongId: Int? = null,
    val rowsWithEmbeddedSong: Int? = null,
    val rowsWithResourceHash: Int? = null,
    val duplicateFileIdDetected: Boolean = false,
    val accumulatedRawRowCount: Int = 0,
    val unresolvedRowCount: Int = 0,
    val failReason: AccountMembershipFailReason? = null,
)

fun AccountMembershipDiagnostic.toSafeLogLine(): String = buildString {
    append("attemptCorrelationId=").append(attemptCorrelationId)
    append(" listKind=").append(listKind)
    append(" providerType=").append(providerType)
    append(" requestedPage=").append(requestedPage)
    append(" requestedPageSize=").append(requestedPageSize)
    append(" requestSnapPresent=").append(requestSnapPresent)
    append(" httpStatus=").append(httpStatus)
    append(" bodyBytesPresent=").append(bodyBytesPresent)
    append(" bodyBytesLength=").append(bodyBytesLength)
    append(" wireDecodeSuccess=").append(wireDecodeSuccess)
    append(" status=").append(status)
    append(" errorCode=").append(errorCode)
    append(" dataPresent=").append(dataPresent)
    append(" useridPresent=").append(useridPresent)
    append(" listidPresent=").append(listidPresent)
    append(" countPresent=").append(countPresent)
    append(" pagePresent=").append(pagePresent)
    append(" pagesizePresent=").append(pagesizePresent)
    append(" listVersionPresent=").append(listVersionPresent)
    append(" snapPresent=").append(snapPresent)
    append(" count=").append(count)
    append(" page=").append(page)
    append(" pagesize=").append(pagesize)
    append(" rowCount=").append(rowCount)
    append(" useridMatches=").append(useridMatches)
    append(" listidMatches=").append(listidMatches)
    append(" rowsWithFileId=").append(rowsWithFileId)
    append(" rowsWithMixSongId=").append(rowsWithMixSongId)
    append(" rowsWithEmbeddedSong=").append(rowsWithEmbeddedSong)
    append(" rowsWithResourceHash=").append(rowsWithResourceHash)
    append(" duplicateFileIdDetected=").append(duplicateFileIdDetected)
    append(" accumulatedRawRowCount=").append(accumulatedRawRowCount)
    append(" unresolvedRowCount=").append(unresolvedRowCount)
    append(" failReason=").append(failReason)
}

typealias AccountMembershipDiagnosticSink = (AccountMembershipDiagnostic) -> Unit

private val accountMembershipAttemptSequence = AtomicLong(0L)

internal fun newAccountMembershipDiagnosticContext(listKind: AccountMembershipListKind): AccountMembershipDiagnosticContext =
    AccountMembershipDiagnosticContext(
        attemptCorrelationId = "membership-${accountMembershipAttemptSequence.incrementAndGet()}",
        listKind = listKind,
    )

internal fun logAccountMembershipDiagnostic(diagnostic: AccountMembershipDiagnostic) {
    runCatching { Log.i("AccountMembership", diagnostic.toSafeLogLine()) }
}
