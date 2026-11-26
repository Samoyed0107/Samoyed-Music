package com.wenking.samoyedmusic.feature.account.library.remote

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.model.ArtistRef
import com.wenking.samoyedmusic.core.model.AudioQuality
import com.wenking.samoyedmusic.core.model.PlaybackAccess
import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.model.Song
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.diagnostics.LiteHashIdentityCorrelationDiagnostics
import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountMembershipDiagnostic
import com.wenking.samoyedmusic.feature.account.library.AccountMembershipDiagnosticContext
import com.wenking.samoyedmusic.feature.account.library.AccountMembershipDiagnosticSink
import com.wenking.samoyedmusic.feature.account.library.AccountMembershipFailReason
import com.wenking.samoyedmusic.feature.account.library.AccountMembershipListKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistCreatorIdentity
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackProviderWriteMetadata
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure
import com.wenking.samoyedmusic.feature.account.library.AccountReadRepository
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import com.wenking.samoyedmusic.feature.account.library.logAccountMembershipDiagnostic
import com.wenking.samoyedmusic.feature.account.library.newAccountMembershipDiagnosticContext
import com.wenking.samoyedmusic.feature.account.library.presentation.AccountPlaylistTrackPresentation
import com.wenking.samoyedmusic.feature.playlist.remote.normalizeKugouPlaylistArtwork
import kotlinx.coroutines.CancellationException

internal class KugouAccountReadRepository(
    private val requestFactory: KugouAccountReadRequestFactory = KugouAccountReadRequestFactory(),
    private val pageSize: Int = 30,
    private val maxPages: Int = 200,
    private val diagnosticSink: AccountMembershipDiagnosticSink = ::logAccountMembershipDiagnostic,
) : AccountReadRepository, KugouPlaylistRenameReadRepository {
    private val membershipPageSize: Int = 300

    init {
        require(pageSize in 1..100)
        require(maxPages in 1..1_000)
    }

    override suspend fun readPlaylists(context: AuthenticatedRequestContext): AccountReadResult<AccountLibrarySnapshot> =
        when (val result = readPlaylistSync(context, captureRenameMetadata = false)) {
            is AccountReadResult.Failure -> result
            is AccountReadResult.Success -> AccountReadResult.Success(result.value.library)
        }

    override suspend fun readPlaylistsForRename(
        context: AuthenticatedRequestContext,
    ): AccountReadResult<KugouAccountPlaylistRenameSnapshot> {
        if (context.sessionNamespace != KugouSessionNamespace.STANDARD) return invalid()
        return when (val result = readPlaylistSync(context, captureRenameMetadata = true)) {
            is AccountReadResult.Failure -> result
            is AccountReadResult.Success -> AccountReadResult.Success(
                KugouAccountPlaylistRenameSnapshot(
                    accountIdentity = context.accountIdentity,
                    sessionGeneration = context.sessionGeneration,
                    sessionNamespace = context.sessionNamespace,
                    backend = KugouBackend.STANDARD,
                    library = result.value.library,
                    metadataByProviderListId = result.value.renameMetadata,
                ),
            )
        }
    }

    private suspend fun readPlaylistSync(
        context: AuthenticatedRequestContext,
        captureRenameMetadata: Boolean,
    ): AccountReadResult<PlaylistSyncEvidence> {
        val backend = context.collectionBackend()
        if (captureRenameMetadata && backend != KugouBackend.STANDARD) return invalid()
        val playlists = mutableListOf<AccountPlaylistMembership>()
        val renameMetadata = linkedMapOf<String, KugouPlaylistModifyMetadata>()
        val fingerprints = mutableSetOf<String>()
        val seenProviderListIds = mutableSetOf<String>()
        var expectedTotalVersion: Long? = null
        var rawRows = 0L
        var providerTotal = Long.MAX_VALUE

        for (page in 1..maxPages) {
            val response = execute(context, requestFactory.playlists(page, pageSize, backend))
            val parsed = when (response) {
                is AccountReadResult.Failure -> return response
                is AccountReadResult.Success -> parsePlaylistPage(
                    response = response.value,
                    context = context,
                    lite = backend == KugouBackend.LITE,
                    captureRenameMetadata = captureRenameMetadata,
                )
            }
            val pageValue = when (parsed) {
                is AccountReadResult.Failure -> return parsed
                is AccountReadResult.Success -> parsed.value
            }
            if (pageValue.rawRowCount > pageSize) return invalid()
            val revision = expectedTotalVersion
            if (revision == null) {
                expectedTotalVersion = pageValue.totalVersion
                providerTotal = pageValue.providerTotalCount
            } else if (revision != pageValue.totalVersion || providerTotal != pageValue.providerTotalCount) {
                return invalid()
            }
            if (pageValue.rawRowCount > 0 && !fingerprints.add(pageValue.fingerprint)) return invalid()

            pageValue.playlists.forEach { playlist ->
                if (!seenProviderListIds.add(playlist.providerListId)) return invalid()
                playlists += playlist
            }
            if (captureRenameMetadata) {
                pageValue.renameMetadata.forEach { (providerListId, metadata) ->
                    if (renameMetadata.putIfAbsent(providerListId, metadata) != null) return invalid()
                }
            }
            rawRows += pageValue.rawRowCount
            if (rawRows > providerTotal) return invalid()
            if (rawRows < providerTotal && pageValue.rawRowCount < pageSize) return invalid()
            if (rawRows == providerTotal) {
                val favorites = playlists.filter { it.systemKind == AccountPlaylistSystemKind.Favorites }
                if (favorites.size > 1) return invalid()
                val library = AccountLibrarySnapshot(
                        accountIdentity = context.accountIdentity,
                        sessionGeneration = context.sessionGeneration,
                        totalVersion = expectedTotalVersion ?: pageValue.totalVersion,
                        playlists = playlists.toList(),
                        favorites = favorites.singleOrNull(),
                    )
                return AccountReadResult.Success(
                    PlaylistSyncEvidence(
                        library = library,
                        renameMetadata = renameMetadata.toMap(),
                    ),
                )
            }
        }
        return invalid()
    }

    override suspend fun readPlaylistMembership(
        context: AuthenticatedRequestContext,
        providerListId: String,
        providerType: Int,
    ): AccountReadResult<AccountPlaylistTrackSnapshot> = readPlaylistMembership(
        context = context,
        providerListId = providerListId,
        providerType = providerType,
        diagnosticContext = newAccountMembershipDiagnosticContext(AccountMembershipListKind.ORDINARY),
    )

    override suspend fun readPlaylistMembership(
        context: AuthenticatedRequestContext,
        providerListId: String,
        providerType: Int,
        diagnosticContext: AccountMembershipDiagnosticContext,
    ): AccountReadResult<AccountPlaylistTrackSnapshot> {
        val backend = context.collectionBackend()
        if (standardV5MembershipListIdOrNull(providerListId) == null || providerType !in 0..1) {
            return MembershipDiagnosticRecorder(
                context = diagnosticContext,
                providerType = providerType,
                sink = diagnosticSink,
            ).invalid(AccountMembershipFailReason.INVALID_PROVIDER_LIST_OR_TYPE)
        }
        val presentations = mutableListOf<AccountPlaylistTrackPresentation>()
        val seenRows = mutableMapOf<MembershipRowIdentity, MembershipRowSignature>()
        var rawRows = 0
        var unresolvedRows = 0
        var providerTotal: Int? = null
        var listName: String? = null
        var expectedListVersion: Int? = null
        var snap: String? = null
        var lastRecorder: MembershipDiagnosticRecorder? = null

        for (page in 1..maxPages) {
            val recorder = MembershipDiagnosticRecorder(
                context = diagnosticContext,
                providerType = providerType,
                requestedPage = page,
                requestedPageSize = membershipPageSize,
                requestSnapPresent = !snap.isNullOrBlank(),
                accumulatedRawRowCount = rawRows,
                unresolvedRowCount = unresolvedRows,
                sink = diagnosticSink,
            )
            lastRecorder = recorder
            val response = execute(
                context,
                requestFactory.membership(
                    providerListId = providerListId,
                    page = page,
                    pageSize = membershipPageSize,
                    snap = snap.takeIf { backend == KugouBackend.STANDARD },
                    providerType = providerType,
                    backend = backend,
                ),
                recorder,
            )
            val parsed = when (response) {
                is AccountReadResult.Failure -> return response
                is AccountReadResult.Success -> if (backend == KugouBackend.LITE) {
                    parseLiteMembershipPage(response.value, recorder)
                } else {
                    parseMembershipPage(response.value, recorder)
                }
            }
            val pageValue = when (parsed) {
                is AccountReadResult.Failure -> return parsed
                is AccountReadResult.Success -> parsed.value
            }
            if (pageValue.rawRowCount > membershipPageSize) return recorder.invalid(AccountMembershipFailReason.PAGE_ROW_COUNT_EXCEEDS_LIMIT)
            val useridMatches = providerIdentityMatches(context.accountIdentity.nativeUserId, pageValue.providerUserId)
            val listidMatches = providerIdentityMatches(providerListId, pageValue.providerListId)
            recorder.update { it.copy(useridMatches = useridMatches, listidMatches = listidMatches) }
            if (!useridMatches) return recorder.invalid(AccountMembershipFailReason.USERID_MISMATCH)
            if (!listidMatches) return recorder.invalid(AccountMembershipFailReason.LISTID_MISMATCH)
            if (pageValue.page != null && pageValue.page != page) return recorder.invalid(AccountMembershipFailReason.PAGE_MISMATCH)
            if (pageValue.pageSize != null && pageValue.pageSize != membershipPageSize) return recorder.invalid(AccountMembershipFailReason.PAGESIZE_MISMATCH)
            val expectedTotal = providerTotal
            if (expectedTotal == null) {
                providerTotal = pageValue.providerTotalCount
                listName = pageValue.listName
            } else if (expectedTotal != pageValue.providerTotalCount) {
                return recorder.invalid(AccountMembershipFailReason.COUNT_CHANGED)
            }
            val pageListVersion = pageValue.listVersion
            if (pageListVersion != null) {
                val expectedRevision = expectedListVersion
                if (expectedRevision == null) expectedListVersion = pageListVersion
                else if (expectedRevision != pageListVersion) return recorder.invalid(AccountMembershipFailReason.LIST_VERSION_CHANGED)
            }

            pageValue.rows.forEach { row ->
                val identity = row.providerIdentity() ?: return recorder.invalid(AccountMembershipFailReason.FILEID_MISSING_OR_NONPOSITIVE)
                val signature = row.providerSignature()
                if (seenRows.putIfAbsent(identity, signature) != null) {
                    recorder.update { it.copy(duplicateFileIdDetected = true) }
                    return recorder.invalid(AccountMembershipFailReason.DUPLICATE_FILEID)
                }
                val providerPosition = rawRows + row.pagePosition
                val songNativeId = row.mixSongId
                if (songNativeId == null) {
                    unresolvedRows += 1
                } else {
                    val membership = AccountPlaylistTrackMembership(
                        canonicalSong = RemoteCatalogRef(
                            provider = RemoteCatalogProvider.Kugou,
                            entityKind = RemoteCatalogEntityKind.Song,
                            nativeId = songNativeId,
                        ),
                        providerFileId = row.fileId,
                        providerFsort = row.providerFsort,
                        collectTime = row.collectTime,
                        providerPosition = providerPosition,
                    )
                    presentations += AccountPlaylistTrackPresentation(
                        membership = membership,
                        song = row.song,
                        providerWriteMetadata = row.providerWriteMetadata,
                    )
                }
            }
            rawRows += pageValue.rawRowCount
            snap = pageValue.snap.takeIf { backend == KugouBackend.STANDARD }
            recorder.update {
                it.copy(
                    accumulatedRawRowCount = rawRows,
                    unresolvedRowCount = unresolvedRows,
                )
            }
            val total = providerTotal ?: pageValue.providerTotalCount
            if (rawRows > total) return recorder.invalid(AccountMembershipFailReason.ACCUMULATED_ROWS_EXCEED_COUNT)
            if (
                backend == KugouBackend.STANDARD &&
                rawRows < total &&
                pageValue.snap.isNullOrBlank()
            ) return recorder.invalid(AccountMembershipFailReason.SNAP_MISSING_BEFORE_COMPLETE)
            if (rawRows < total && pageValue.rawRowCount < membershipPageSize) return recorder.invalid(AccountMembershipFailReason.SHORT_PAGE_BEFORE_COMPLETE)
            if (rawRows == total) {
                val ordered = if (backend == KugouBackend.LITE) presentations.toList() else orderMembership(presentations)
                recorder.emit()
                return AccountReadResult.Success(
                    AccountPlaylistTrackSnapshot(
                        providerListId = providerListId,
                        providerListVersion = expectedListVersion,
                        providerTotalCount = total,
                        rawRowCount = rawRows,
                        unresolvedRowCount = unresolvedRows,
                        items = ordered.map { it.membership },
                        listName = listName,
                        presentations = ordered,
                    ),
                )
            }
            if (page < maxPages) recorder.emit()
        }
        return lastRecorder?.invalid(AccountMembershipFailReason.MAX_PAGES_BEFORE_COMPLETE) ?: invalid()
    }

    private suspend fun execute(
        context: AuthenticatedRequestContext,
        request: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest,
        membershipDiagnostic: MembershipDiagnosticRecorder? = null,
    ): AccountReadResult<AuthenticatedResponse> = try {
        val response = context.executor.execute(request)
        membershipDiagnostic?.update {
            it.copy(
                httpStatus = response.statusCode,
                bodyBytesPresent = response.bodyBytes != null,
                bodyBytesLength = response.bodyBytes?.size,
            )
        }
        when (response.statusCode) {
            AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS -> {
                membershipDiagnostic?.emit(AccountMembershipFailReason.HTTP_STALE_SESSION)
                AccountReadResult.Failure(AccountReadFailure.StaleSession)
            }
            429 -> {
                membershipDiagnostic?.emit(AccountMembershipFailReason.HTTP_RATE_LIMITED)
                AccountReadResult.Failure(AccountReadFailure.RateLimited)
            }
            599 -> {
                membershipDiagnostic?.emit(AccountMembershipFailReason.TRANSPORT_FAILURE)
                AccountReadResult.Failure(AccountReadFailure.Transport)
            }
            in 200..299 -> AccountReadResult.Success(response)
            else -> {
                membershipDiagnostic?.emit(AccountMembershipFailReason.HTTP_PROVIDER_FAILURE)
                AccountReadResult.Failure(
                    AccountReadFailure.ProviderFailure(response.statusCode, "HTTP ${response.statusCode}"),
                )
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        membershipDiagnostic?.emit(AccountMembershipFailReason.TRANSPORT_FAILURE)
        AccountReadResult.Failure(AccountReadFailure.Transport)
    }

    private fun parsePlaylistPage(
        response: AuthenticatedResponse,
        context: AuthenticatedRequestContext,
        lite: Boolean,
        captureRenameMetadata: Boolean,
    ): AccountReadResult<PlaylistPageEvidence> {
        val data = when (val envelope = if (lite) parseLiteEnvelope(response.body) else parseEnvelope(response.body)) {
            is AccountReadResult.Failure -> return envelope
            is AccountReadResult.Success -> envelope.value
        }
        if (lite) {
            val providerUserId = data.firstString("userid", "user_id") ?: return invalid()
            if (!providerIdentityMatches(context.accountIdentity.nativeUserId, providerUserId)) return invalid()
        } else if (captureRenameMetadata) {
            if (data.has("userid")) {
                val providerUserId = data.rawProviderIdentityOrNull("userid") ?: return invalid()
                if (!providerIdentityMatches(context.accountIdentity.nativeUserId, providerUserId)) return invalid()
            }
        }
        val totalVersion = data.longOrNull("total_ver")?.takeIf { it >= 0L } ?: return invalid()
        val listCount = data.intOrNull("list_count")?.takeIf { it >= 0 } ?: return invalid()
        data.intOrNull("collect_count")?.takeIf { it >= 0 } ?: return invalid()
        val providerTotal = listCount.toLong()

        val arrays = data.entrySet()
            .mapNotNull { (_, value) -> value.takeIf(JsonElement::isJsonArray)?.asJsonArray }
        val rows = if (providerTotal == 0L) {
            if (arrays.any(::looksLikePlaylistArray)) return invalid()
            emptyList()
        } else {
            val candidateArrays = arrays.filter(::looksLikePlaylistArray)
            val playlistArray = when {
                candidateArrays.size == 1 -> candidateArrays.single()
                candidateArrays.size > 1 -> return invalid()
                arrays.size == 1 && arrays.single().size() == 0 -> arrays.single()
                else -> return invalid()
            }
            playlistArray.toList()
        }
        val mapped = ArrayList<AccountPlaylistMembership>(rows.size)
        val renameMetadata = linkedMapOf<String, KugouPlaylistModifyMetadata>()
        for (element in rows) {
            val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalid()
            val playlist = mapPlaylist(row, liteCompatibilityFallback = lite) ?: return invalid()
            mapped += playlist
            if (captureRenameMetadata) {
                row.toRenameMetadataOrNull()?.let { metadata ->
                    if (metadata.providerListId != playlist.providerListId) return invalid()
                    renameMetadata[metadata.providerListId] = metadata
                }
            }
        }
        return AccountReadResult.Success(
            PlaylistPageEvidence(
                totalVersion = totalVersion,
                providerTotalCount = providerTotal,
                rawRowCount = rows.size,
                playlists = mapped,
                renameMetadata = renameMetadata,
                fingerprint = rows.joinToString("\u001f") { row -> row.toString() },
            ),
        )
    }

    private fun parseMembershipPage(
        response: AuthenticatedResponse,
        recorder: MembershipDiagnosticRecorder,
    ): AccountReadResult<MembershipPageEvidence> {
        val bytes = response.bodyBytes ?: return recorder.invalid(AccountMembershipFailReason.BODY_BYTES_MISSING)
        val wire = try {
            KugouGetListAllFileV5WireDecoder.decode(bytes)
        } catch (_: IllegalArgumentException) {
            recorder.update { it.copy(wireDecodeSuccess = false) }
            return recorder.invalid(AccountMembershipFailReason.WIRE_DECODE_FAILED)
        }
        recorder.update {
            it.copy(
                wireDecodeSuccess = true,
                status = wire.status,
                errorCode = wire.errorCode,
                dataPresent = wire.data != null,
            )
        }
        if (wire.status != 1L) {
            recorder.emit(AccountMembershipFailReason.WIRE_STATUS_REJECTED)
            return AccountReadResult.Failure(AccountReadFailure.ProviderFailure(wire.errorCode.toIntOrSafe(), null))
        }
        if (wire.errorCode != 0L) {
            recorder.emit(AccountMembershipFailReason.WIRE_ERROR_CODE_REJECTED)
            return AccountReadResult.Failure(AccountReadFailure.ProviderFailure(wire.errorCode.toIntOrSafe(), null))
        }
        val data = wire.data ?: return recorder.invalid(AccountMembershipFailReason.WIRE_DATA_MISSING)
        recorder.update {
            it.copy(
                useridPresent = data.userid != null,
                listidPresent = data.listid != null,
                countPresent = data.count != null,
                pagePresent = data.page != null,
                pagesizePresent = data.pageSize != null,
                listVersionPresent = data.listVer != null,
                snapPresent = data.snap != null,
                count = data.count,
                page = data.page,
                pagesize = data.pageSize,
                rowCount = data.info.size,
                rowsWithFileId = data.info.count { row -> row.fileid != null },
                rowsWithMixSongId = data.info.count { row -> row.mixsongid != null },
                rowsWithEmbeddedSong = data.info.count { row -> row.song != null },
                rowsWithResourceHash = data.info.count { row -> !row.hash.isNullOrBlank() },
            )
        }
        val count = data.count?.takeIf { it >= 0 } ?: return recorder.invalid(AccountMembershipFailReason.COUNT_MISSING_OR_NEGATIVE)
        val providerUserId = data.userid?.takeIf { it > 0L }?.toString()
            ?: return recorder.invalid(AccountMembershipFailReason.USERID_MISSING_OR_NONPOSITIVE)
        val providerListId = data.listid?.takeIf { it > 0 }?.toString()
            ?: return recorder.invalid(AccountMembershipFailReason.LISTID_MISSING_OR_NONPOSITIVE)
        val listVersion = data.listVer?.takeIf { it >= 0 }
        val providerPage = data.page?.takeIf { it >= 1 }
        val providerPageSize = data.pageSize?.takeIf { it in 1..300 }
        val rows = data.info.mapIndexed { index, row ->
            val mixSongId = row.mixsongid?.takeIf { it > 0L }?.toString()
            val embeddedSong = mixSongId?.let { mapWireMembershipSong(row, it) }
            MembershipRowEvidence(
                mixSongId = mixSongId,
                fileId = row.fileid?.takeIf { it > 0 }?.toString(),
                providerFsort = row.fsort,
                collectTime = row.collecttime,
                pagePosition = index,
                song = embeddedSong?.song,
                providerWriteMetadata = embeddedSong?.providerWriteMetadata,
            )
        }
        return AccountReadResult.Success(
            MembershipPageEvidence(
                providerTotalCount = count,
                providerUserId = providerUserId,
                providerListId = providerListId,
                listVersion = listVersion,
                page = providerPage,
                pageSize = providerPageSize,
                snap = data.snap,
                rawRowCount = rows.size,
                rows = rows,
                listName = null,
            ),
        )
    }

    private fun parseLiteMembershipPage(
        response: AuthenticatedResponse,
        recorder: MembershipDiagnosticRecorder,
    ): AccountReadResult<MembershipPageEvidence> {
        val root = try {
            JsonParser.parseString(response.body).takeIf(JsonElement::isJsonObject)?.asJsonObject
        } catch (_: RuntimeException) {
            null
        }
        if (root == null) {
            recorder.update { it.copy(wireDecodeSuccess = false) }
            return recorder.invalid(AccountMembershipFailReason.WIRE_DECODE_FAILED)
        }
        val status = root.intOrNull("status")
        val errorCode = root.intOrNull("error_code")
        val data = root.get("data")?.takeIf(JsonElement::isJsonObject)?.asJsonObject
        recorder.update {
            it.copy(
                wireDecodeSuccess = true,
                status = status?.toLong(),
                errorCode = errorCode?.toLong(),
                dataPresent = data != null,
            )
        }
        if (status != 1) {
            recorder.emit(AccountMembershipFailReason.WIRE_STATUS_REJECTED)
            return AccountReadResult.Failure(
                mapProviderFailure(
                    errorCode,
                    root.firstString("error_msg", "errmsg", "message", "msg"),
                    root,
                ),
            )
        }
        if (errorCode != null && errorCode != 0) {
            recorder.emit(AccountMembershipFailReason.WIRE_ERROR_CODE_REJECTED)
            return AccountReadResult.Failure(
                mapProviderFailure(
                    errorCode,
                    root.firstString("error_msg", "errmsg", "message", "msg"),
                    root,
                ),
            )
        }
        val payload = data ?: return recorder.invalid(AccountMembershipFailReason.WIRE_DATA_MISSING)
        val count = payload.intOrNull("count")?.takeIf { it >= 0 }
            ?: return recorder.invalid(AccountMembershipFailReason.COUNT_MISSING_OR_NEGATIVE)
        val providerUserId = payload.firstString("userid", "user_id")
            ?.takeIf { it.toLongOrNull()?.let { id -> id > 0L } == true }
            ?: return recorder.invalid(AccountMembershipFailReason.USERID_MISSING_OR_NONPOSITIVE)
        val providerListId = payload.firstString("listid", "list_id")
            ?.takeIf { it.toIntOrNull()?.let { id -> id > 0 } == true }
            ?: return recorder.invalid(AccountMembershipFailReason.LISTID_MISSING_OR_NONPOSITIVE)
        val listVersion = payload.intOrNull("list_ver")?.takeIf { it >= 0 }
            ?: return recorder.invalid(AccountMembershipFailReason.LIST_VERSION_CHANGED)
        val infoElement = payload.get("info")
        val info = when {
            infoElement == null || infoElement.isJsonNull -> {
                if (count == 0) emptyList() else return recorder.invalid(AccountMembershipFailReason.WIRE_DATA_MISSING)
            }
            infoElement.isJsonArray -> infoElement.asJsonArray.toList()
            else -> return recorder.invalid(AccountMembershipFailReason.WIRE_DECODE_FAILED)
        }
        recorder.update {
            it.copy(
                useridPresent = true,
                listidPresent = true,
                countPresent = true,
                pagePresent = false,
                pagesizePresent = false,
                listVersionPresent = true,
                snapPresent = false,
                count = count,
                rowCount = info.size,
                rowsWithFileId = info.count { item ->
                    item.takeIf(JsonElement::isJsonObject)?.asJsonObject?.intOrNull("fileid")?.let { id -> id > 0 } == true
                },
                rowsWithMixSongId = info.count { item ->
                    item.takeIf(JsonElement::isJsonObject)?.asJsonObject?.longOrNull("mixsongid")?.let { id -> id > 0L } == true
                },
                rowsWithEmbeddedSong = info.count { item ->
                    item.takeIf(JsonElement::isJsonObject)?.asJsonObject?.firstString("songname", "name") != null
                },
                rowsWithResourceHash = info.count { item ->
                    item.takeIf(JsonElement::isJsonObject)?.asJsonObject?.litePlaybackHash() != null
                },
            )
        }
        val rows = ArrayList<MembershipRowEvidence>(info.size)
        info.forEachIndexed { index, element ->
            val row = element.takeIf(JsonElement::isJsonObject)?.asJsonObject
                ?: return recorder.invalid(AccountMembershipFailReason.WIRE_DECODE_FAILED)
            val mixSongId = row.longOrNull("mixsongid")?.takeIf { it > 0L }?.toString()
            val mappedSong = mixSongId?.let { mapLiteMembershipSong(row, it) }
            val writeMetadata = row.litePlaybackHash()?.let { hash ->
                AccountPlaylistTrackProviderWriteMetadata(
                    providerHash = hash,
                    timelenMs = row.longOrNull("timelen")?.takeIf { it >= 0L } ?: 0L,
                    sizeBytes = row.longOrNull("size")?.takeIf { it >= 0L } ?: 0L,
                    providerBitrate = row.intOrNull("bitrate")?.takeIf { it >= 0 } ?: 0,
                )
            }
            rows += MembershipRowEvidence(
                mixSongId = mixSongId,
                fileId = row.intOrNull("fileid")?.takeIf { it > 0 }?.toString(),
                providerFsort = row.doubleOrNull("sort"),
                collectTime = row.liteCollectTimeOrNull(),
                pagePosition = index,
                song = mappedSong,
                providerWriteMetadata = writeMetadata,
            )
        }
        return AccountReadResult.Success(
            MembershipPageEvidence(
                providerTotalCount = count,
                providerUserId = providerUserId,
                providerListId = providerListId,
                listVersion = listVersion,
                page = null,
                pageSize = null,
                snap = null,
                rawRowCount = rows.size,
                rows = rows,
                listName = null,
            ),
        )
    }

    private fun mapLiteMembershipSong(row: JsonObject, mixSongId: String): Song? {
        val rawTitle = row.firstString("songname", "name") ?: return null
        val singerRows = row.get("singerinfo")
            ?.takeIf(JsonElement::isJsonArray)
            ?.asJsonArray
            ?.mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }
            .orEmpty()
        val singerNames = singerRows.mapNotNull { singer ->
            singer.firstString("name", "singername", "singer_name")
        }
        val artist = row.firstString("singername", "singer_name")
            ?: singerNames.takeIf(List<String>::isNotEmpty)?.joinToString("、")
            ?: ""
        val title = normalizeMembershipSongTitle(rawTitle, artist)
        val artistRef = singerRows.singleOrNull()?.let { singer ->
            val nativeId = singer.firstString("id", "singerid", "singer_id") ?: return@let null
            val name = singer.firstString("name", "singername", "singer_name") ?: return@let null
            ArtistRef(
                id = RemoteCatalogRef(
                    provider = RemoteCatalogProvider.Kugou,
                    entityKind = RemoteCatalogEntityKind.Artist,
                    nativeId = nativeId,
                ).canonicalId(),
                name = name,
            )
        }
        val album = row.objectOrNull("albuminfo")?.firstString("name", "album_name")
        val durationMs = row.longOrNull("timelen")?.takeIf { it >= 0L }
        val hashEvidence = row.litePlaybackHashEvidence()
        LiteHashIdentityCorrelationDiagnostics.registerFavorite(
            mixSongId = mixSongId,
            topLevelHash = hashEvidence.topLevelHash,
            level2Hash = hashEvidence.level2Hash,
            selectedHash = hashEvidence.selectedHash,
        )
        return Song(
            id = RemoteCatalogRef(
                RemoteCatalogProvider.Kugou,
                RemoteCatalogEntityKind.Song,
                mixSongId,
            ).canonicalId(),
            hash = hashEvidence.selectedHash,
            title = title,
            artist = artist,
            album = album,
            artworkUrl = normalizeKugouPlaylistArtwork(row.stringOrNull("cover")),
            durationMs = durationMs,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
            artistRef = artistRef,
            providerAlbumAudioId = null,
            providerAudioId = null,
            providerAlbumId = row.stringOrNull("album_id")?.takeUnless { it == "0" },
        )
    }

    private fun mapWireMembershipSong(row: GetListAllSongInfo, mixSongId: String): EmbeddedMembershipSongEvidence? {
        val base = row.song?.base ?: return null
        val artist = base.authorName.orEmpty()
        val title = normalizeMembershipSongTitle(base.songName ?: return null, artist)
        val mappedSong = Song(
            id = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, mixSongId).canonicalId(),
            hash = row.hash?.trim()?.takeIf(String::isNotEmpty),
            title = title,
            artist = artist,
            album = base.albumName,
            artworkUrl = normalizeKugouPlaylistArtwork(row.song?.albumInfo?.cover),
            durationMs = null,
            quality = AudioQuality.Unknown,
            playbackAccess = PlaybackAccess.Unresolved,
            artistRef = null,
            providerAlbumAudioId = base.albumAudioId?.takeIf { it > 0L }?.toString(),
            providerAudioId = base.audioId?.takeIf { it > 0L }?.toString(),
            providerAlbumId = base.albumId?.takeIf { it > 0L }?.toString(),
        )
        return EmbeddedMembershipSongEvidence(mappedSong, null)
    }

    private fun mapEmbeddedMembershipSong(row: JsonObject, mixSongId: String): EmbeddedMembershipSongEvidence? {
        val song = row.objectOrNull("song") ?: return null
        val base = song.objectOrNull("base") ?: return null
        val nestedIdentity = song.firstString("mixsongid", "mix_song_id")
            ?: base.firstString("mixsongid", "mix_song_id")
        if (nestedIdentity != null && nestedIdentity != mixSongId) return null
        val rawTitle = base.firstString("songname", "song_name", "name") ?: return null

        val authorRows = song.get("authors")?.takeIf(JsonElement::isJsonArray)?.asJsonArray
            ?.mapNotNull { element -> element.takeIf(JsonElement::isJsonObject)?.asJsonObject }
            .orEmpty()
        val authorNames = authorRows.mapNotNull { author -> author.firstString("author_name", "name") }
        val artist = authorNames.takeIf { it.isNotEmpty() }?.joinToString("、")
            ?: base.firstString("author_name", "singername", "singer_name").orEmpty()
        val title = normalizeMembershipSongTitle(rawTitle, artist)
        val singleAuthor = authorRows.singleOrNull()
        val artistRef = singleAuthor?.let { author ->
            val nativeId = author.firstString("author_id", "id") ?: return@let null
            val name = author.firstString("author_name", "name") ?: return@let null
            ArtistRef(
                id = RemoteCatalogRef(
                    provider = RemoteCatalogProvider.Kugou,
                    entityKind = RemoteCatalogEntityKind.Artist,
                    nativeId = nativeId,
                ).canonicalId(),
                name = name,
            )
        }
        val albumInfo = song.objectOrNull("album_info")
        val album = albumInfo?.firstString("album_name", "name") ?: base.firstString("album_name")
        val artwork = normalizeKugouPlaylistArtwork(
            albumInfo?.firstString("cover", "sizable_cover", "imgurl") ?: base.firstString("cover"),
        )
        val quality = firstQualityInfo(song.get("quality_infos"))
        val hash = quality?.firstString("hash", "file_hash") ?: row.stringOrNull("hash")
        val durationMs = quality?.firstLong("timelen", "duration")
            ?: song.firstLong("timelen", "duration")
            ?: base.firstLong("timelen", "duration")
        if (durationMs != null && durationMs < 0L) return null
        val sizeBytes = quality?.firstLong("size", "filesize")?.takeIf { it > 0L }
        val providerBitrate = quality?.firstLong("bitrate")
            ?.takeIf { it in 0L..Int.MAX_VALUE.toLong() }
            ?.toInt()
        val songRef = RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Song, mixSongId)
        val mappedSong = Song(
            id = songRef.canonicalId(),
            hash = hash,
            title = title,
            artist = artist,
            album = album,
            artworkUrl = artwork,
            durationMs = durationMs,
            quality = AudioQuality.Standard,
            playbackAccess = PlaybackAccess.Unresolved,
            artistRef = artistRef,
        )
        val providerWriteMetadata = if (hash != null && durationMs != null && sizeBytes != null && providerBitrate != null) {
            AccountPlaylistTrackProviderWriteMetadata(
                providerHash = hash,
                timelenMs = durationMs,
                sizeBytes = sizeBytes,
                providerBitrate = providerBitrate,
            )
        } else {
            null
        }
        return EmbeddedMembershipSongEvidence(mappedSong, providerWriteMetadata)
    }

    private fun parseEnvelope(body: String): AccountReadResult<JsonObject> {
        val root = try {
            JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
        } catch (_: RuntimeException) {
            null
        } ?: return invalid()
        val status = root.intOrNull("status") ?: return invalid()
        val errorCode = root.intOrNull("error_code")
        val message = root.firstString("error_msg", "errmsg", "message", "msg")
        if (status != 1) {
            return AccountReadResult.Failure(mapProviderFailure(errorCode, message, root))
        }
        if (errorCode == null) return invalid()
        if (errorCode != 0) return AccountReadResult.Failure(mapProviderFailure(errorCode, message, root))
        val data = root.get("data")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalid()
        return AccountReadResult.Success(data)
    }

    private fun parseLiteEnvelope(body: String): AccountReadResult<JsonObject> {
        val root = try {
            JsonParser.parseString(body).takeIf(JsonElement::isJsonObject)?.asJsonObject
        } catch (_: RuntimeException) {
            null
        } ?: return invalid()
        val status = root.intOrNull("status") ?: return invalid()
        val errorCode = root.intOrNull("error_code")
        val message = root.firstString("error_msg", "errmsg", "message", "msg")
        if (status != 1 || (errorCode != null && errorCode != 0)) {
            return AccountReadResult.Failure(mapProviderFailure(errorCode, message, root))
        }
        val data = root.get("data")?.takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return invalid()
        return AccountReadResult.Success(data)
    }

    private fun mapProviderFailure(code: Int?, message: String?, root: JsonObject): AccountReadFailure = when (code) {
        20017 -> AccountReadFailure.SessionExpired
        20028 -> root.firstString("ssaCode", "ssa_code")
            ?.let(AccountReadFailure::RiskVerificationRequired)
            ?: AccountReadFailure.ProviderFailure(code, message)
        else -> AccountReadFailure.ProviderFailure(code, message)
    }

    private fun mapPlaylist(
        row: JsonObject,
        liteCompatibilityFallback: Boolean = false,
    ): AccountPlaylistMembership? {
        val providerListId = row.firstString("listid", "list_id") ?: return null
        val title = row.stringOrNull("name") ?: return null
        val count = row.intOrNull("count")?.also { if (it < 0) return null }
        val providerType = row.intOrNull("type") ?: return null
        val providerSource = row.intOrNull("source")
        val savedResourceKind = when {
            providerType != 1 -> AccountSavedResourceKind.Unknown
            providerSource == 1 -> AccountSavedResourceKind.Playlist
            providerSource == 2 -> AccountSavedResourceKind.Album
            (providerSource == null || providerSource == 0) &&
                listOf("list_create_gid", "global_collection_id").any {
                    row.stringOrNull(it)?.startsWith("collection_") == true
                } -> AccountSavedResourceKind.Playlist
            else -> AccountSavedResourceKind.Unknown
        }
        val canProjectGlobalCollectionAsPlaylist =
            providerType != 1 ||
                providerSource == null ||
                savedResourceKind == AccountSavedResourceKind.Playlist
        val canonicalPlaylist = row.stringOrNull("global_collection_id")
            ?.takeIf { canProjectGlobalCollectionAsPlaylist }
            ?.let { nativeId ->
                RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Playlist, nativeId)
            }
        val providerListVersion = row.intOrNull("list_ver")?.takeIf { it >= 0 } ?: return null
        val relationship = when (providerType) {
            0 -> AccountPlaylistRelationship.Owned
            1 -> AccountPlaylistRelationship.Saved
            else -> AccountPlaylistRelationship.Unknown
        }
        val providerDefaultFlag = row.intOrNull("is_def")
        val systemKind = when (providerDefaultFlag) {
            1 -> AccountPlaylistSystemKind.DefaultCollection
            2 -> AccountPlaylistSystemKind.Favorites
            null -> when {
                liteCompatibilityFallback && providerType == 0 && title == "我喜欢" ->
                    AccountPlaylistSystemKind.Favorites
                liteCompatibilityFallback && providerType == 0 && title == "默认收藏" ->
                    AccountPlaylistSystemKind.DefaultCollection
                else -> AccountPlaylistSystemKind.Regular
            }
            else -> AccountPlaylistSystemKind.Regular
        }
        val creator = AccountPlaylistCreatorIdentity(
            providerUserId = row.stringOrNull("list_create_userid"),
            displayName = row.firstString("list_create_username", "nickname"),
            providerListId = row.stringOrNull("list_create_listid"),
            providerGid = row.stringOrNull("list_create_gid"),
        ).takeIf { creatorIdentity ->
            creatorIdentity.providerUserId != null || creatorIdentity.displayName != null ||
                creatorIdentity.providerListId != null || creatorIdentity.providerGid != null
        }
        return AccountPlaylistMembership(
            providerListId = providerListId,
            canonicalPlaylist = canonicalPlaylist,
            relationship = relationship,
            providerType = providerType,
            providerListVersion = providerListVersion,
            title = title,
            description = row.stringOrNull("intro"),
            artworkUrl = normalizeKugouPlaylistArtwork(row.stringOrNull("pic")),
            creator = creator,
            providerPrivateFlag = row.intOrNull("is_pri"),
            providerPublishFlag = row.intOrNull("is_publish"),
            trackCount = count,
            providerSort = row.longOrNull("sort"),
            createdAt = row.longOrNull("create_time"),
            updatedAt = row.longOrNull("update_time"),
            systemKind = systemKind,
            providerDefaultFlag = providerDefaultFlag,
            tags = extractTags(row.get("tags")),
            providerSource = providerSource,
            savedResourceKind = savedResourceKind,
        )
    }

    private fun looksLikePlaylistArray(array: JsonArray): Boolean =
        array.size() > 0 && array.all { element ->
            element.isJsonObject && element.asJsonObject.let { row ->
                row.has("listid") || row.has("list_id") || row.has("global_collection_id")
            }
        }

    private fun orderMembership(items: List<AccountPlaylistTrackPresentation>): List<AccountPlaylistTrackPresentation> = when {
        items.isEmpty() -> emptyList()
        items.all { it.membership.providerFsort != null } -> items.sortedBy { it.membership.providerFsort }
        else -> items.sortedBy { it.membership.providerPosition }
    }

    private data class PlaylistPageEvidence(
        val totalVersion: Long,
        val providerTotalCount: Long,
        val rawRowCount: Int,
        val playlists: List<AccountPlaylistMembership>,
        val renameMetadata: Map<String, KugouPlaylistModifyMetadata>,
        val fingerprint: String,
    )

    private data class PlaylistSyncEvidence(
        val library: AccountLibrarySnapshot,
        val renameMetadata: Map<String, KugouPlaylistModifyMetadata>,
    )

    private data class MembershipPageEvidence(
        val providerTotalCount: Int,
        val providerUserId: String,
        val providerListId: String,
        val listVersion: Int?,
        val page: Int?,
        val pageSize: Int?,
        val snap: String?,
        val rawRowCount: Int,
        val rows: List<MembershipRowEvidence>,
        val listName: String?,
    )

    private data class MembershipRowEvidence(
        val mixSongId: String?,
        val fileId: String?,
        val providerFsort: Double?,
        val collectTime: Long?,
        val pagePosition: Int,
        val song: Song?,
        val providerWriteMetadata: AccountPlaylistTrackProviderWriteMetadata?,
    ) {
        fun providerIdentity(): MembershipRowIdentity? =
            fileId?.trim()?.takeIf(String::isNotEmpty)?.let(::MembershipRowIdentity)

        fun providerSignature(): MembershipRowSignature = MembershipRowSignature(
            fileId = fileId?.trim(),
            mixSongId = mixSongId?.trim(),
            providerFsort = providerFsort,
            collectTime = collectTime,
        )
    }

    private data class MembershipRowIdentity(val providerFileId: String)

    private data class MembershipRowSignature(
        val fileId: String?,
        val mixSongId: String?,
        val providerFsort: Double?,
        val collectTime: Long?,
    )

    private data class EmbeddedMembershipSongEvidence(
        val song: Song,
        val providerWriteMetadata: AccountPlaylistTrackProviderWriteMetadata?,
    )

    private class MembershipDiagnosticRecorder(
        context: AccountMembershipDiagnosticContext,
        providerType: Int,
        requestedPage: Int? = null,
        requestedPageSize: Int? = null,
        requestSnapPresent: Boolean? = null,
        accumulatedRawRowCount: Int = 0,
        unresolvedRowCount: Int = 0,
        private val sink: AccountMembershipDiagnosticSink,
    ) {
        private var diagnostic = AccountMembershipDiagnostic(
            attemptCorrelationId = context.attemptCorrelationId,
            listKind = context.listKind,
            providerType = providerType,
            requestedPage = requestedPage,
            requestedPageSize = requestedPageSize,
            requestSnapPresent = requestSnapPresent,
            accumulatedRawRowCount = accumulatedRawRowCount,
            unresolvedRowCount = unresolvedRowCount,
        )

        fun update(transform: (AccountMembershipDiagnostic) -> AccountMembershipDiagnostic) {
            diagnostic = transform(diagnostic)
        }

        fun emit(reason: AccountMembershipFailReason? = null) {
            runCatching { sink(diagnostic.copy(failReason = reason)) }
        }

        fun <T> invalid(reason: AccountMembershipFailReason): AccountReadResult<T> {
            emit(reason)
            return AccountReadResult.Failure(AccountReadFailure.InvalidResponse)
        }
    }
}

private fun JsonObject.stringOrNull(name: String): String? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asString?.trim()?.takeIf(String::isNotEmpty)
}.getOrNull()

private fun JsonObject.rawProviderIdentityOrNull(name: String): String? {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
    if (!primitive.isString && !primitive.isNumber) return null
    return primitive.asString.takeIf(String::isNotBlank)
}

private fun JsonObject.strictRawStringOrNull(name: String): String? {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
    return primitive.takeIf { it.isString }?.asString
}

private fun JsonObject.strictRawIntOrNull(name: String): Int? {
    val primitive = get(name)?.takeIf(JsonElement::isJsonPrimitive)?.asJsonPrimitive ?: return null
    if (!primitive.isNumber) return null
    return primitive.asString.toIntOrNull()
}

private fun JsonObject.toRenameMetadataOrNull(): KugouPlaylistModifyMetadata? {
    val listId = rawProviderIdentityOrNull("listid")?.toIntOrNull()?.takeIf { it > 0 } ?: return null
    val providerType = strictRawIntOrNull("type") ?: return null
    val providerDefaultFlag = strictRawIntOrNull("is_def") ?: return null
    if (providerDefaultFlag != 0) return null
    val currentName = strictRawStringOrNull("name")?.takeIf(String::isNotBlank) ?: return null
    val sort = strictRawIntOrNull("sort") ?: return null
    val tags = strictRawStringOrNull("tags") ?: return null
    val intro = strictRawStringOrNull("intro") ?: return null
    val privateValue = strictRawIntOrNull("is_pri")?.takeIf { it in 0..1 } ?: return null
    val mutualValue = if (!has("is_mutual")) {
        0
    } else {
        strictRawIntOrNull("is_mutual")?.takeIf { it in 0..1 } ?: return null
    }
    val preservation = JsonObject().apply {
        addProperty("type", providerType)
        addProperty("sort", sort)
        addProperty("tags", tags)
        addProperty("intro", intro)
        addProperty("is_pri", privateValue == 1)
        addProperty("is_mutual", mutualValue == 1)
        RENAME_PRESERVE_RAW_FIELDS.forEach { field ->
            val present = this@toRenameMetadataOrNull.has(field)
            add(field, JsonObject().apply {
                addProperty("present", present)
                if (present) {
                    add("value", this@toRenameMetadataOrNull.get(field).deepCopy())
                }
            })
        }
    }
    return KugouPlaylistModifyMetadata(
        providerListId = listId.toString(),
        providerType = providerType,
        currentName = currentName,
        sort = sort,
        tags = tags,
        intro = intro,
        isPrivate = privateValue == 1,
        isMutual = mutualValue == 1,
        preservationFingerprint = preservation.toString(),
    )
}

private fun JsonObject.firstString(vararg names: String): String? = names.firstNotNullOfOrNull(::stringOrNull)

private fun JsonObject.objectOrNull(name: String): JsonObject? =
    get(name)?.takeIf(JsonElement::isJsonObject)?.asJsonObject

private fun JsonObject.intOrNull(name: String): Int? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asInt
}.getOrNull()

private fun JsonObject.longOrNull(name: String): Long? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asLong
}.getOrNull()

private fun JsonObject.firstLong(vararg names: String): Long? = names.firstNotNullOfOrNull(::longOrNull)

private fun JsonObject.doubleOrNull(name: String): Double? = runCatching {
    get(name)?.takeUnless(JsonElement::isJsonNull)?.asDouble?.takeIf(Double::isFinite)
}.getOrNull()

private fun JsonObject.firstDouble(vararg names: String): Double? = names.firstNotNullOfOrNull(::doubleOrNull)

private fun firstQualityInfo(element: JsonElement?): JsonObject? {
    if (element == null || element.isJsonNull) return null
    return when {
        element.isJsonArray -> element.asJsonArray.firstNotNullOfOrNull { child -> firstQualityInfo(child) }
        element.isJsonObject -> element.asJsonObject.let { objectValue ->
            if (objectValue.has("hash") || objectValue.has("timelen") || objectValue.has("size") || objectValue.has("bitrate")) {
                objectValue
            } else {
                objectValue.entrySet().firstNotNullOfOrNull { (_, child) -> firstQualityInfo(child) }
            }
        }
        else -> null
    }
}

private fun normalizeMembershipSongTitle(rawTitle: String, artist: String): String {
    if (artist.isBlank()) return rawTitle
    val prefix = "$artist - "
    if (!rawTitle.startsWith(prefix)) return rawTitle
    return rawTitle.removePrefix(prefix).trim().takeIf(String::isNotBlank) ?: rawTitle
}

private fun extractTags(element: JsonElement?): List<String> {
    if (element == null || element.isJsonNull) return emptyList()
    return when {
        element.isJsonPrimitive -> element.asString.trim().takeIf(String::isNotEmpty)?.let(::listOf).orEmpty()
        element.isJsonArray -> element.asJsonArray.flatMap(::extractTags)
        element.isJsonObject -> element.asJsonObject.firstString("name", "title", "tag")?.let(::listOf).orEmpty()
        else -> emptyList()
    }.distinct()
}

private fun AuthenticatedRequestContext.collectionBackend(): KugouBackend = when (sessionNamespace) {
    KugouSessionNamespace.STANDARD -> KugouBackend.STANDARD
    KugouSessionNamespace.LITE -> KugouBackend.LITE
    else -> error("Unsupported KuGou account collection session namespace.")
}

private data class LitePlaybackHashEvidence(
    val topLevelHash: String?,
    val level2Hash: String?,
    val selectedHash: String?,
)

private fun JsonObject.litePlaybackHashEvidence(): LitePlaybackHashEvidence {
    val related128 = get("relate_goods")
        ?.takeIf(JsonElement::isJsonArray)
        ?.asJsonArray
        ?.asSequence()
        ?.mapNotNull { it.takeIf(JsonElement::isJsonObject)?.asJsonObject }
        ?.firstNotNullOfOrNull { related ->
            if (related.intOrNull("level") == 2) related.stringOrNull("hash")?.validKugouHashOrNull() else null
        }
    val topLevel = stringOrNull("hash")?.validKugouHashOrNull()
    return LitePlaybackHashEvidence(
        topLevelHash = topLevel,
        level2Hash = related128,
        selectedHash = topLevel,
    )
}

private fun JsonObject.litePlaybackHash(): String? = litePlaybackHashEvidence().selectedHash

private fun String.validKugouHashOrNull(): String? =
    trim().takeIf { it.matches(Regex("(?i)[0-9a-f]{32}")) }?.lowercase()

private fun JsonObject.liteCollectTimeOrNull(): Long? {
    val raw = stringOrNull("collecttime") ?: stringOrNull("collect_time") ?: return null
    if (!raw.all(Char::isDigit)) return raw.toLongOrNull()
    val normalized = if (raw.length in 1..12) raw.padEnd(13, '0') else raw
    return normalized.toLongOrNull()
}

private fun <T> invalid(): AccountReadResult<T> = AccountReadResult.Failure(AccountReadFailure.InvalidResponse)

private fun Long.toIntOrSafe(): Int? = takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()

private fun providerIdentityMatches(expected: String, actual: String): Boolean {
    fun canonical(value: String): String? {
        val trimmed = value.trim().takeIf(String::isNotEmpty) ?: return null
        return if (trimmed.all(Char::isDigit)) trimmed.trimStart('0').ifEmpty { "0" } else trimmed
    }
    return canonical(expected) == canonical(actual)
}

private val RENAME_PRESERVE_RAW_FIELDS = listOf(
    "pic",
    "list_create_userid",
    "list_create_listid",
    "list_create_gid",
    "list_create_username",
    "source",
    "global_collection_id",
    "ifpublish",
    "is_publish",
    "is_def",
    "count",
    "list_ver",
)
