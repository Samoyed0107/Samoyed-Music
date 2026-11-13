package com.wenking.samoyedmusic.feature.account.write.remote

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.LITE_V3_DELETE_OWNED_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V3_UNSAVE_PLAYLIST_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_ADD_SONGS_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_CREATE_OWNED_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_DELETE_SONGS_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_SAVE_PLAYLIST_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V4_COLLECT_ALBUM_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LITE_V3_UNCOLLECT_ALBUM_CONTRACT
import com.wenking.samoyedmusic.feature.account.auth.LiteAccountCollectionWriteAdmission
import com.wenking.samoyedmusic.feature.account.auth.LiteAccountCollectionWriteContract
import com.wenking.samoyedmusic.feature.account.auth.LiteAccountCollectionWriteProviderGate
import com.wenking.samoyedmusic.feature.account.auth.MutationAdmission
import com.wenking.samoyedmusic.feature.account.auth.accountLiteCollectionWriteAuthorityOrNull
import com.wenking.samoyedmusic.feature.account.albumcollect.AlbumRelationshipTruthValidation
import com.wenking.samoyedmusic.feature.account.albumcollect.validateAlbumRelationshipTruth
import com.wenking.samoyedmusic.feature.account.albumcollect.LiteAlbumSource2Candidate
import com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
import com.wenking.samoyedmusic.feature.account.library.AccountReadFailure
import com.wenking.samoyedmusic.feature.account.library.AccountReadRepository
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import com.wenking.samoyedmusic.feature.account.library.remote.KugouAccountPlaylistRenameSnapshot
import com.wenking.samoyedmusic.feature.account.library.remote.KugouAccountReadRepository
import com.wenking.samoyedmusic.feature.account.library.remote.KugouPlaylistRenameReadRepository
import com.wenking.samoyedmusic.feature.account.write.AccountWriteFailure
import com.wenking.samoyedmusic.feature.account.write.FavoriteLatencyLog
import com.wenking.samoyedmusic.feature.account.write.AccountWriteMultiTargetResult
import com.wenking.samoyedmusic.feature.account.write.AccountWriteOutcome
import com.wenking.samoyedmusic.feature.account.write.AccountWriteRepository
import com.wenking.samoyedmusic.feature.account.write.AccountWriteSong
import com.wenking.samoyedmusic.feature.account.write.AccountWriteTargetResult
import com.wenking.samoyedmusic.feature.account.write.CreatePlaylistCommand
import com.wenking.samoyedmusic.feature.account.write.CollectAlbumCommand
import com.wenking.samoyedmusic.feature.account.write.LitePlaylistSourceIdentity
import com.wenking.samoyedmusic.feature.account.write.RenameOwnedPlaylistCommand
import com.wenking.samoyedmusic.feature.account.write.SavePlaylistCommand
import com.wenking.samoyedmusic.feature.account.write.matchesSavedPlaylistSource
import com.wenking.samoyedmusic.feature.account.write.verifiedLitePlaylistSourceIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal class KugouAccountWriteRepository(
    private val readRepository: AccountReadRepository = KugouAccountReadRepository(),
    private val requestFactory: KugouAccountWriteRequestFactory = KugouAccountWriteRequestFactory(),
    private val responseParser: KugouAccountWriteResponseParser = KugouAccountWriteResponseParser(),
    private val liteCreateRequestFactory: KugouLiteAccountV4CreateRequestFactory = KugouLiteAccountV4CreateRequestFactory(),
    private val liteRequestFactory: KugouLiteAccountCollectionWriteRequestFactory = KugouLiteAccountCollectionWriteRequestFactory(),
    private val liteResponseParser: KugouLiteAccountCollectionWriteResponseParser = KugouLiteAccountCollectionWriteResponseParser(),
    private val liteProviderGate: LiteAccountCollectionWriteProviderGate = LiteAccountCollectionWriteProviderGate.PRODUCTION,
) : AccountWriteRepository {
    override suspend fun favoriteSong(
        context: AuthenticatedRequestContext,
        song: AccountWriteSong,
    ): AccountWriteOutcome = favoriteSong(context, song, MutationAdmission.Always)

    override suspend fun favoriteSong(
        context: AuthenticatedRequestContext,
        song: AccountWriteSong,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (context.isLiteSession()) return favoriteSongLite(context, song, mutationAdmission)
        val libraryRead = readLibrary(context)
        val library = libraryRead.value ?: return AccountWriteOutcome.Failed(requireNotNull(libraryRead.failure))
        val favorites = library.favorites ?: return AccountWriteOutcome.Failed(AccountWriteFailure.FavoritesUnavailable)
        val providerType = favorites.providerType?.takeIf { it in 0..1 }
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val pre = readMembership(context, favorites.providerListId, providerType)
        val preSnapshot = pre.value ?: return AccountWriteOutcome.Failed(pre.failure!!)
        if (preSnapshot.contains(song.canonicalSong)) return AccountWriteOutcome.NoOpAlreadySatisfied
        val destination = destinationContext(favorites)
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        if (!song.hasRequiredProviderAddMetadata()) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val allocated = allocate(
            destination = preSnapshot.toDestinationOrderTruth(),
            originalInputCount = 1,
            eligibleOriginalInputIndices = listOf(0),
        ) ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val request = try {
            requestFactory.addSong(destination, song, allocated.getValue(0))
        } catch (_: IllegalArgumentException) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val write = execute(context, request, false, mutationAdmission = mutationAdmission)
        val post = readMembership(context, favorites.providerListId, providerType)
        val postSnapshot = post.value ?: return AccountWriteOutcome.Ambiguous
        return when {
            postSnapshot.contains(song.canonicalSong) -> AccountWriteOutcome.Succeeded()
            !postSnapshot.hasCompleteCanonicalMembershipTruth() -> AccountWriteOutcome.Ambiguous
            else -> AccountWriteOutcome.Failed(write.failureWhenNotReconciled())
        }
    }

    override suspend fun unfavoriteSong(
        context: AuthenticatedRequestContext,
        song: RemoteCatalogRef,
    ): AccountWriteOutcome = unfavoriteSong(context, song, MutationAdmission.Always)

    override suspend fun unfavoriteSong(
        context: AuthenticatedRequestContext,
        song: RemoteCatalogRef,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        requireSong(song)
        if (context.isLiteSession()) return unfavoriteSongLite(context, song, mutationAdmission)
        val libraryRead = readLibrary(context)
        val library = libraryRead.value ?: return AccountWriteOutcome.Failed(libraryRead.failure!!)
        val favorites = library.favorites ?: return AccountWriteOutcome.NoOpAlreadySatisfied
        val providerType = favorites.providerType?.takeIf { it in 0..1 }
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val pre = readMembership(context, favorites.providerListId, providerType)
        val snapshot = pre.value ?: return AccountWriteOutcome.Failed(pre.failure!!)
        val matches = snapshot.items.filter { it.canonicalSong == song }
        if (matches.isEmpty()) {
            // Absence is authoritative only when every raw membership row has a
            // canonical song identity. An unresolved row may still be this song.
            return if (snapshot.hasCompleteCanonicalMembershipTruth()) {
                AccountWriteOutcome.NoOpAlreadySatisfied
            } else {
                AccountWriteOutcome.Ambiguous
            }
        }
        if (matches.size != 1) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val fileId = matches.single().providerFileId?.takeIf(String::isNotBlank)
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.MissingMembershipFileId)
        val destination = destinationContext(favorites)
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val request = try {
            requestFactory.deleteSongs(destination, listOf(fileId))
        } catch (_: IllegalArgumentException) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val write = execute(context, request, false, mutationAdmission = mutationAdmission)
        val post = readMembership(context, favorites.providerListId, providerType)
        val postSnapshot = post.value ?: return AccountWriteOutcome.Ambiguous
        return when {
            postSnapshot.contains(song) -> AccountWriteOutcome.Failed(write.failureWhenNotReconciled())
            postSnapshot.hasCompleteCanonicalMembershipTruth() -> AccountWriteOutcome.Succeeded()
            else -> AccountWriteOutcome.Ambiguous
        }
    }

    override suspend fun collectAlbum(
        context: AuthenticatedRequestContext,
        command: CollectAlbumCommand,
    ): AccountWriteOutcome = collectAlbum(context, command, MutationAdmission.Always)

    override suspend fun collectAlbum(
        context: AuthenticatedRequestContext,
        command: CollectAlbumCommand,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        // The repository itself enforces Standard authority plus pre/post relationship
        // truth. Build type is not a Provider admission requirement.
        if (context.sessionNamespace != KugouSessionNamespace.STANDARD ||
            context.sessionGeneration.namespace != context.sessionNamespace
        ) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)

        val pre = readLibrary(context)
        val root = pre.value ?: return AccountWriteOutcome.Failed(requireNotNull(pre.failure))
        val preTruth = validateAlbumRelationshipTruth(root.playlists)
        val source2 = (preTruth as? AlbumRelationshipTruthValidation.Complete)?.albums
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val before = source2.filter { it.catalogAlbum == command.canonicalAlbum }
        if (before.size > 1) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        if (before.size == 1) return AccountWriteOutcome.NoOpAlreadySatisfied

        if (!mutationAdmission.tryClaim {
                context.sessionNamespace == KugouSessionNamespace.STANDARD &&
                    context.sessionGeneration.namespace == context.sessionNamespace
            }
        ) return AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession)

        // V5 Album body differs from saved Playlist source=1; never reuse it.
        val write = execute(context, requestFactory.collectAlbum(command), requireProviderListId = true)
        val post = readLibrary(context)
        val afterRoot = post.value ?: return AccountWriteOutcome.Ambiguous
        if (afterRoot.totalVersion < root.totalVersion) return AccountWriteOutcome.Ambiguous
        val postTruth = validateAlbumRelationshipTruth(afterRoot.playlists)
        val afterSource2 = (postTruth as? AlbumRelationshipTruthValidation.Complete)?.albums
            ?: return AccountWriteOutcome.Ambiguous
        val after = afterSource2.filter { it.catalogAlbum == command.canonicalAlbum }
        if (after.size > 1) return AccountWriteOutcome.Ambiguous
        if (after.size == 1) {
            val assigned = (write as? WriteAttempt.Accepted)?.providerListId
            return if (assigned == null || assigned == after.single().membership.providerListId)
                AccountWriteOutcome.Succeeded(providerListId = after.single().membership.providerListId)
                else AccountWriteOutcome.Ambiguous
        }
        return when (write) {
            // A malformed/undecodable ACK after V5 dispatch does not prove
            // that the non-idempotent Album collection failed.
            is WriteAttempt.Rejected ->
                if (write.failure == AccountWriteFailure.InvalidResponse)
                    AccountWriteOutcome.Ambiguous
                else AccountWriteOutcome.Failed(write.failure)
            else -> AccountWriteOutcome.Ambiguous
        }
    }

    /**
     * Standard Album uncollect candidate: remove only a uniquely verified
     * source=2 saved membership. NEVER pass the catalog album id as listid.
     * The operation remains bound to exact membership identity, Provider ACK and Root read-back.
     */
    override suspend fun uncollectAlbum(
        context: AuthenticatedRequestContext,
        canonicalAlbum: RemoteCatalogRef,
        membershipListId: String,
    ): AccountWriteOutcome =
        uncollectAlbum(context, canonicalAlbum, membershipListId, MutationAdmission.Always)

    override suspend fun uncollectAlbum(
        context: AuthenticatedRequestContext,
        canonicalAlbum: RemoteCatalogRef,
        membershipListId: String,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (context.isLiteSession()) {
            return uncollectLiteAlbum(context, canonicalAlbum, membershipListId, mutationAdmission)
        }
        if (context.sessionNamespace != KugouSessionNamespace.STANDARD ||
            context.sessionGeneration.namespace != context.sessionNamespace ||
            canonicalAlbum.provider != RemoteCatalogProvider.Kugou ||
            canonicalAlbum.entityKind != RemoteCatalogEntityKind.Album ||
            membershipListId.toLongOrNull()?.let { it > 0L } != true
        ) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val beforeRead = readLibrary(context)
        val root = beforeRead.value ?: return AccountWriteOutcome.Failed(requireNotNull(beforeRead.failure))
        val before = (validateAlbumRelationshipTruth(root.playlists) as? AlbumRelationshipTruthValidation.Complete)
            ?.albums ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val relations = before.filter { it.catalogAlbum == canonicalAlbum }
        if (relations.isEmpty()) return AccountWriteOutcome.NoOpAlreadySatisfied
        if (relations.size != 1 || relations.single().membership.providerListId != membershipListId) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val target = relations.single().membership
        if (target.relationship != AccountPlaylistRelationship.Saved || target.providerSource != 2) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        if (!mutationAdmission.tryClaim {
                context.sessionNamespace == KugouSessionNamespace.STANDARD &&
                    context.sessionGeneration.namespace == context.sessionNamespace
            }
        ) return AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession)

        val request = requestFactory.unsavePlaylist(
            AccountWriteDeleteContext(
                providerListId = membershipListId.toLong(),
                totalVersion = root.totalVersion,
                providerType = target.providerType
                    ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState),
            ),
        )
        val write = execute(context, request, requireProviderListId = false)
        val afterRead = readLibrary(context)
        val post = afterRead.value ?: return AccountWriteOutcome.Ambiguous
        val postRelations = (validateAlbumRelationshipTruth(post.playlists) as? AlbumRelationshipTruthValidation.Complete)
            ?.albums ?: return AccountWriteOutcome.Ambiguous
        val absent = postRelations.none {
            it.catalogAlbum == canonicalAlbum || it.membership.providerListId == membershipListId
        }
        return when {
            write is WriteAttempt.Accepted && absent && post.totalVersion > root.totalVersion ->
                AccountWriteOutcome.Succeeded()
            write is WriteAttempt.Rejected && !absent -> AccountWriteOutcome.Failed(write.failure)
            else -> AccountWriteOutcome.Ambiguous
        }
    }

    /** Lite V4 Album: no prior Album anchor and no hard-coded source=2 row limit. */
    override suspend fun collectLiteAlbum(
        context: AuthenticatedRequestContext,
        candidate: LiteAlbumSource2Candidate,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (!liteAuthorityAccepted(context, LITE_V4_COLLECT_ALBUM_CONTRACT)) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val rootRead = readLibrary(context)
        val root = rootRead.value ?: return AccountWriteOutcome.Failed(requireNotNull(rootRead.failure))
        val preTruth = validateAlbumRelationshipTruth(root.playlists) as? AlbumRelationshipTruthValidation.Complete
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val matching = preTruth.albums.filter { it.catalogAlbum.nativeId == candidate.nativeAlbumId.toString() }
        if (matching.size > 1) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        if (matching.size == 1) return AccountWriteOutcome.NoOpAlreadySatisfied
        val request = try {
            liteRequestFactory.collectAlbum(candidate, root.totalVersion)
        } catch (_: IllegalArgumentException) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        if (!mutationAdmission.tryClaim {
                context.sessionNamespace == KugouSessionNamespace.LITE &&
                    context.sessionGeneration.namespace == context.sessionNamespace
            }
        ) return AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession)
        val write = execute(
            context, request, requireProviderListId = true,
            responseParserOverride = liteResponseParser::parseAddList,
        )
        // Read back once even for an undecodable ACK; never replay a write.
        val postRead = readLibrary(context)
        val post = postRead.value ?: return AccountWriteOutcome.Ambiguous
        val postTruth = validateAlbumRelationshipTruth(post.playlists) as? AlbumRelationshipTruthValidation.Complete
            ?: return AccountWriteOutcome.Ambiguous
        val rows = postTruth.albums.filter { it.catalogAlbum.nativeId == candidate.nativeAlbumId.toString() }
        val row = rows.singleOrNull()?.membership
        // Root may omit the singer id; an explicit mismatch is not accepted.
        val observedSinger = row?.creator?.providerUserId
        if (observedSinger != null && observedSinger.toLongOrNull() != candidate.creatorAuthorId) {
            return AccountWriteOutcome.Ambiguous
        }
        return when {
            write is WriteAttempt.Accepted &&
                post.totalVersion > root.totalVersion && row != null &&
                write.providerListId == row.providerListId &&
                row.relationship == AccountPlaylistRelationship.Saved &&
                row.providerSource == 2 && row.providerType == 1 ->
                AccountWriteOutcome.Succeeded(providerListId = row.providerListId)
            write is WriteAttempt.Rejected && rows.isEmpty() ->
                AccountWriteOutcome.Failed(write.failure)
            else -> AccountWriteOutcome.Ambiguous
        }
    }

    private suspend fun uncollectLiteAlbum(
        context: AuthenticatedRequestContext,
        canonicalAlbum: RemoteCatalogRef,
        membershipListId: String,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (!liteAuthorityAccepted(context, LITE_V3_UNCOLLECT_ALBUM_CONTRACT) ||
            canonicalAlbum.provider != RemoteCatalogProvider.Kugou ||
            canonicalAlbum.entityKind != RemoteCatalogEntityKind.Album ||
            canonicalAlbum.nativeId.toLongOrNull()?.let { it > 0L } != true ||
            membershipListId.toIntOrNull()?.let { it > 0 } != true
        ) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val rootRead = readLibrary(context)
        val root = rootRead.value ?: return AccountWriteOutcome.Failed(requireNotNull(rootRead.failure))
        val pre = validateAlbumRelationshipTruth(root.playlists) as? AlbumRelationshipTruthValidation.Complete
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val matches = pre.albums.filter { it.catalogAlbum == canonicalAlbum }
        if (matches.isEmpty()) return AccountWriteOutcome.NoOpAlreadySatisfied
        val target = matches.singleOrNull()?.membership
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        if (target.providerListId != membershipListId ||
            target.relationship != AccountPlaylistRelationship.Saved ||
            target.providerType != 1 || target.providerSource != 2
        ) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val request = liteRequestFactory.deleteList(
            LiteV3DeleteListCommand(membershipListId, root.totalVersion, 1, LITE_V3_UNCOLLECT_ALBUM_CONTRACT),
        )
        if (!mutationAdmission.tryClaim {
                context.sessionNamespace == KugouSessionNamespace.LITE &&
                    context.sessionGeneration.namespace == context.sessionNamespace
            }
        ) return AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession)
        val write = execute(
            context, request, requireProviderListId = false,
            responseParserOverride = liteResponseParser::parseDeleteList,
        )
        val postRead = readLibrary(context)
        val post = postRead.value ?: return AccountWriteOutcome.Ambiguous
        val after = validateAlbumRelationshipTruth(post.playlists) as? AlbumRelationshipTruthValidation.Complete
            ?: return AccountWriteOutcome.Ambiguous
        val removed = after.albums.none {
            it.catalogAlbum == canonicalAlbum || it.membership.providerListId == membershipListId
        } && post.playlists.none { it.providerListId == membershipListId }
        return when {
            write is WriteAttempt.Accepted && removed && post.totalVersion > root.totalVersion ->
                AccountWriteOutcome.Succeeded()
            write is WriteAttempt.Rejected && !removed ->
                AccountWriteOutcome.Failed(write.failure)
            else -> AccountWriteOutcome.Ambiguous
        }
    }

    override suspend fun createPlaylist(
        context: AuthenticatedRequestContext,
        command: CreatePlaylistCommand,
    ): AccountWriteOutcome = createPlaylist(context, command, MutationAdmission.Always)

    override suspend fun createPlaylist(
        context: AuthenticatedRequestContext,
        command: CreatePlaylistCommand,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (context.isLiteSession()) return createLitePlaylist(context, command, mutationAdmission)
        // Obtain current authoritative root before writing. A repeated create cannot be
        // reconciled by title alone; provider listid is still required for success.
        val pre = readLibrary(context)
        if (pre.value == null) return AccountWriteOutcome.Failed(requireNotNull(pre.failure))
        // Historical Standard V5 add_list uses total_ver=0 for Create. Do not replace
        // it with root totalVersion without an operation-specific live contract.
        val write = execute(
            context,
            requestFactory.createPlaylist(command),
            requireProviderListId = true,
            responseParserOverride = responseParser::parseCreate,
            mutationAdmission = mutationAdmission,
        )
        when (write) {
            WriteAttempt.TransportAmbiguous, WriteAttempt.UnknownAcknowledgement ->
                return AccountWriteOutcome.AmbiguousCreateOutcome
            is WriteAttempt.Rejected -> return AccountWriteOutcome.Failed(write.failure)
            is WriteAttempt.Accepted -> Unit
        }
        val assigned = (write as WriteAttempt.Accepted).providerListId
            ?: return AccountWriteOutcome.AmbiguousCreateOutcome
        val post = readLibrary(context)
        val snapshot = post.value ?: return AccountWriteOutcome.AmbiguousCreateOutcome
        val exact = snapshot.playlists.singleOrNull { it.providerListId == assigned }
        return if (exact?.relationship == AccountPlaylistRelationship.Owned) {
            AccountWriteOutcome.Succeeded(providerListId = assigned)
        } else {
            AccountWriteOutcome.AmbiguousCreateOutcome
        }
    }

    override suspend fun renameOwnedPlaylist(
        context: AuthenticatedRequestContext,
        command: RenameOwnedPlaylistCommand,
    ): AccountWriteOutcome =
        renameOwnedPlaylist(context, command, MutationAdmission.Always)

    override suspend fun renameOwnedPlaylist(
        context: AuthenticatedRequestContext,
        command: RenameOwnedPlaylistCommand,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (
            context.sessionNamespace != KugouSessionNamespace.STANDARD ||
            context.sessionGeneration.namespace != context.sessionNamespace
        ) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val providerListId = command.providerListId.toIntOrNull()?.takeIf { it > 0 }
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.TargetMissing)
        val preRead = readRenameSnapshot(context)
        val pre = preRead.value ?: return AccountWriteOutcome.Failed(requireNotNull(preRead.failure))
        val preRows = pre.library.playlists.filter { it.providerListId == command.providerListId }
        if (preRows.isEmpty()) return AccountWriteOutcome.Failed(AccountWriteFailure.TargetMissing)
        if (preRows.size != 1) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val preRow = preRows.single()
        if (preRow.relationship != AccountPlaylistRelationship.Owned) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.TargetNotOwned)
        }
        if (preRow.systemKind != AccountPlaylistSystemKind.Regular || preRow.providerType != 0) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val preMetadata = pre.metadataByProviderListId[command.providerListId]
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        if (preMetadata.providerType != 0 || preMetadata.providerListId != command.providerListId) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        if (preMetadata.currentName == command.newName) return AccountWriteOutcome.NoOpAlreadySatisfied

        if (!mutationAdmission.tryClaim {
                context.sessionNamespace == KugouSessionNamespace.STANDARD &&
                    context.sessionGeneration.namespace == context.sessionNamespace
            }
        ) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession)
        }

        val request = try {
            requestFactory.renamePlaylist(
                AccountWriteRenameContext(
                    providerListId = providerListId,
                    totalVersion = pre.library.totalVersion,
                    providerType = preMetadata.providerType,
                    newName = command.newName,
                    sort = preMetadata.sort,
                    tags = preMetadata.tags,
                    intro = preMetadata.intro,
                    isPrivate = preMetadata.isPrivate,
                    isMutual = preMetadata.isMutual,
                ),
            )
        } catch (_: IllegalArgumentException) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val write = execute(context, request, false)

        val postRead = readRenameSnapshot(context)
        val post = postRead.value ?: return AccountWriteOutcome.Ambiguous
        if (post.library.totalVersion < pre.library.totalVersion) return AccountWriteOutcome.Ambiguous
        val postRows = post.library.playlists.filter { it.providerListId == command.providerListId }
        if (postRows.size != 1) return AccountWriteOutcome.Ambiguous
        val postRow = postRows.single()
        if (
            postRow.relationship != AccountPlaylistRelationship.Owned ||
            postRow.systemKind != AccountPlaylistSystemKind.Regular ||
            postRow.providerType != 0
        ) {
            return AccountWriteOutcome.Ambiguous
        }
        val postMetadata = post.metadataByProviderListId[command.providerListId]
            ?: return AccountWriteOutcome.Ambiguous
        if (
            postMetadata.providerType != preMetadata.providerType ||
            postMetadata.preservationFingerprint != preMetadata.preservationFingerprint
        ) {
            return AccountWriteOutcome.Ambiguous
        }
        return when {
            postMetadata.currentName == command.newName ->
                AccountWriteOutcome.Succeeded(providerListId = command.providerListId)
            postMetadata.currentName == preMetadata.currentName && write is WriteAttempt.Rejected ->
                AccountWriteOutcome.Failed(write.failure)
            else -> AccountWriteOutcome.Ambiguous
        }
    }

    override suspend fun deletePlaylist(
        context: AuthenticatedRequestContext,
        providerListId: String,
    ): AccountWriteOutcome = deletePlaylist(context, providerListId, MutationAdmission.Always)

    override suspend fun deletePlaylist(
        context: AuthenticatedRequestContext,
        providerListId: String,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (context.isLiteSession()) return deleteLiteOwnedPlaylist(context, providerListId, mutationAdmission)
        if (providerListId.isBlank()) return AccountWriteOutcome.Failed(AccountWriteFailure.TargetMissing)
        val pre = readLibrary(context)
        val snapshot = pre.value ?: return AccountWriteOutcome.Failed(pre.failure!!)
        val matches = snapshot.playlists.filter { it.providerListId == providerListId }
        if (matches.isEmpty()) return AccountWriteOutcome.NoOpAlreadySatisfied
        if (matches.size != 1) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        if (matches.single().relationship != AccountPlaylistRelationship.Owned) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.TargetNotOwned)
        }
        val target = deleteContext(snapshot, matches.single())
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)

        val write = execute(
            context, requestFactory.deletePlaylist(target), false,
            mutationAdmission = mutationAdmission,
        )
        val post = readLibrary(context)
        val postSnapshot = post.value ?: return AccountWriteOutcome.Ambiguous
        return if (postSnapshot.playlists.none { it.providerListId == providerListId }) {
            AccountWriteOutcome.Succeeded()
        } else {
            AccountWriteOutcome.Failed(write.failureWhenNotReconciled())
        }
    }

    override suspend fun savePlaylist(
        context: AuthenticatedRequestContext,
        command: SavePlaylistCommand,
    ): AccountWriteOutcome = savePlaylist(context, command, MutationAdmission.Always)

    override suspend fun savePlaylist(
        context: AuthenticatedRequestContext,
        command: SavePlaylistCommand,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (context.isLiteSession()) return saveLitePlaylist(context, command, mutationAdmission)
        val pre = readLibrary(context)
        val snapshot = pre.value ?: return AccountWriteOutcome.Failed(pre.failure!!)
        val existing = snapshot.savedRows(command.canonicalPlaylist)
        if (existing.size > 1) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        if (existing.size == 1) return AccountWriteOutcome.NoOpAlreadySatisfied

        val write = execute(
            context, requestFactory.savePlaylist(command), requireProviderListId = true,
            responseParserOverride = responseParser::parsePlaylistSave,
            mutationAdmission = mutationAdmission,
        )
        FavoriteLatencyLog.emit { "playlist_save_ack_result backend=standard class=${write.javaClass.simpleName}" }
        val post = readLibrary(context)
        val rows = post.value?.savedRows(command.canonicalPlaylist) ?: return AccountWriteOutcome.Ambiguous
        val assignedId = (write as? WriteAttempt.Accepted)?.providerListId
        val assignedRows = post.value.playlists.filter { row ->
            assignedId != null &&
                row.providerListId == assignedId &&
                row.relationship == AccountPlaylistRelationship.Saved &&
                row.providerType == 1 &&
                row.providerSource == 1 &&
                row.savedResourceKind == AccountSavedResourceKind.Playlist
        }
        tracePlaylistSaveReadback("standard", "post", post.value, rows, assignedId)
        return when {
            rows.size > 1 -> AccountWriteOutcome.Ambiguous
            rows.size == 1 -> {
                val reconciled = rows.single()
                if (assignedId != null && assignedId != reconciled.providerListId) {
                    AccountWriteOutcome.Ambiguous
                } else {
                    AccountWriteOutcome.Succeeded(providerListId = reconciled.providerListId)
                }
            }
            assignedRows.size == 1 -> AccountWriteOutcome.Succeeded(providerListId = assignedRows.single().providerListId)
            assignedRows.size > 1 -> AccountWriteOutcome.Ambiguous
            // The root can lag the write. Without a confirmed rejection, a single
            // missing post-read relationship is not proof that Save failed.
            else -> when (write) {
                is WriteAttempt.Rejected -> AccountWriteOutcome.Failed(write.failure)
                else -> AccountWriteOutcome.Ambiguous
            }
        }
    }

    override suspend fun unsavePlaylist(
        context: AuthenticatedRequestContext,
        canonicalPlaylist: RemoteCatalogRef,
    ): AccountWriteOutcome = unsavePlaylist(context, canonicalPlaylist, MutationAdmission.Always)

    override suspend fun unsavePlaylist(
        context: AuthenticatedRequestContext,
        canonicalPlaylist: RemoteCatalogRef,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        requirePlaylist(canonicalPlaylist)
        if (context.isLiteSession()) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val pre = readLibrary(context)
        val snapshot = pre.value ?: return AccountWriteOutcome.Failed(pre.failure!!)
        val existing = snapshot.savedRows(canonicalPlaylist)
        if (existing.isEmpty()) return AccountWriteOutcome.NoOpAlreadySatisfied
        if (existing.size != 1) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val target = existing.single()
        val deleteTarget = deleteContext(snapshot, target)
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)

        val write = execute(
            context, requestFactory.unsavePlaylist(deleteTarget), false,
            mutationAdmission = mutationAdmission,
        )
        val post = readLibrary(context)
        val postSnapshot = post.value ?: return AccountWriteOutcome.Ambiguous
        return if (
            postSnapshot.playlists.none { it.providerListId == target.providerListId } &&
            postSnapshot.savedRows(canonicalPlaylist).isEmpty()
        ) {
            AccountWriteOutcome.Succeeded()
        } else {
            AccountWriteOutcome.Failed(write.failureWhenNotReconciled())
        }
    }

    override suspend fun unsavePlaylist(
        context: AuthenticatedRequestContext,
        canonicalPlaylist: RemoteCatalogRef,
        liteSourceIdentity: LitePlaylistSourceIdentity,
    ): AccountWriteOutcome = unsavePlaylist(
        context, canonicalPlaylist, liteSourceIdentity, MutationAdmission.Always,
    )

    override suspend fun unsavePlaylist(
        context: AuthenticatedRequestContext,
        canonicalPlaylist: RemoteCatalogRef,
        liteSourceIdentity: LitePlaylistSourceIdentity,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        requirePlaylist(canonicalPlaylist)
        return if (context.isLiteSession()) {
            unsaveLitePlaylistInternal(context, liteSourceIdentity, mutationAdmission)
        } else {
            unsavePlaylist(context, canonicalPlaylist, mutationAdmission)
        }
    }

    override suspend fun unsaveLitePlaylist(
        context: AuthenticatedRequestContext,
        liteSourceIdentity: LitePlaylistSourceIdentity,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (!context.isLiteSession()) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        return unsaveLitePlaylistInternal(context, liteSourceIdentity, mutationAdmission)
    }

    override suspend fun addTracksToOwnedPlaylists(
        context: AuthenticatedRequestContext,
        destinationProviderListIds: List<String>,
        songs: List<AccountWriteSong>,
    ): AccountWriteMultiTargetResult = addTracksToOwnedPlaylists(
        context, destinationProviderListIds, songs, { MutationAdmission.Always },
    )

    override suspend fun addTracksToOwnedPlaylists(
        context: AuthenticatedRequestContext,
        destinationProviderListIds: List<String>,
        songs: List<AccountWriteSong>,
        mutationAdmissionFactory: () -> MutationAdmission,
    ): AccountWriteMultiTargetResult {
        val destinations = destinationProviderListIds.distinct()
        if (songs.map { it.canonicalSong }.distinct().size != songs.size) {
            return AccountWriteMultiTargetResult(destinations.map { providerListId ->
                AccountWriteTargetResult(
                    providerListId,
                    AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState),
                )
            })
        }
        val originalInputCount = songs.size
        val requestedSongs = songs.mapIndexed { index, song -> IndexedWriteSong(index, song) }
        val results = mutableListOf<AccountWriteTargetResult>()
        for (providerListId in destinations) {
            val outcome = addTracksToOwnedPlaylist(
                context, providerListId, requestedSongs, originalInputCount, mutationAdmissionFactory(),
            )
            results += AccountWriteTargetResult(providerListId, outcome)
            if (outcome == AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession)) break
        }
        return AccountWriteMultiTargetResult(results)
    }

    override suspend fun removeTracksFromOwnedPlaylists(
        context: AuthenticatedRequestContext,
        destinationProviderListIds: List<String>,
        songs: List<RemoteCatalogRef>,
    ): AccountWriteMultiTargetResult = removeTracksFromOwnedPlaylists(
        context, destinationProviderListIds, songs, { MutationAdmission.Always },
    )

    override suspend fun removeTracksFromOwnedPlaylists(
        context: AuthenticatedRequestContext,
        destinationProviderListIds: List<String>,
        songs: List<RemoteCatalogRef>,
        mutationAdmissionFactory: () -> MutationAdmission,
    ): AccountWriteMultiTargetResult {
        val requestedSongs = songs.onEach(::requireSong).distinct()
        val destinations = destinationProviderListIds.distinct()
        val results = mutableListOf<AccountWriteTargetResult>()
        for (providerListId in destinations) {
            val outcome = removeTracksFromOwnedPlaylist(
                context, providerListId, requestedSongs, mutationAdmissionFactory(),
            )
            results += AccountWriteTargetResult(providerListId, outcome)
            if (outcome == AccountWriteOutcome.Failed(AccountWriteFailure.StaleSession)) break
        }
        return AccountWriteMultiTargetResult(results)
    }

    private suspend fun addTracksToOwnedPlaylist(
        context: AuthenticatedRequestContext,
        providerListId: String,
        songs: List<IndexedWriteSong>,
        originalInputCount: Int,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (context.isLiteSession()) return addTracksToOwnedLitePlaylist(
            context, providerListId, songs, mutationAdmission = mutationAdmission,
        )
        if (songs.isEmpty()) return AccountWriteOutcome.NoOpAlreadySatisfied
        val targetRead = readOwnedTarget(context, providerListId)
        val target = targetRead.value ?: return AccountWriteOutcome.Failed(requireNotNull(targetRead.failure))
        val providerType = target.providerType?.takeIf { it in 0..1 }
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val pre = readMembership(context, providerListId, providerType)
        val preSnapshot = pre.value ?: return AccountWriteOutcome.Failed(pre.failure!!)
        val requested = songs.map { it.song.canonicalSong }.toSet()
        val preSatisfied = requested.filterTo(linkedSetOf()) { preSnapshot.contains(it) }
        val missing = songs.filter { it.song.canonicalSong !in preSatisfied }
        if (missing.isEmpty()) return AccountWriteOutcome.NoOpAlreadySatisfied
        val destination = destinationContext(target)
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        if (missing.any { !it.song.hasRequiredProviderAddMetadata() }) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        if (missing.map { deriveAccountAddScene(it.song.provenance) }.distinct().size != 1) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val allocated = allocate(
            destination = preSnapshot.toDestinationOrderTruth(),
            originalInputCount = originalInputCount,
            eligibleOriginalInputIndices = missing.map { it.originalIndex },
        ) ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val occurrences = missing.map { indexed ->
            AccountWriteAddOccurrence(indexed.song, allocated.getValue(indexed.originalIndex))
        }
        val request = try {
            requestFactory.addSongs(destination, occurrences)
        } catch (_: IllegalArgumentException) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val write = execute(context, request, false, mutationAdmission = mutationAdmission)

        val post = readMembership(context, providerListId, providerType)
        val postSnapshot = post.value ?: return AccountWriteOutcome.Ambiguous
        val present = postSnapshot.items.mapTo(linkedSetOf()) { it.canonicalSong }
        if (requested.all { it in present }) return AccountWriteOutcome.Succeeded()
        if (!postSnapshot.hasCompleteCanonicalMembershipTruth()) return AccountWriteOutcome.Ambiguous
        return deriveAddOutcome(requested, preSatisfied, present, write)
    }

    private suspend fun removeTracksFromOwnedPlaylist(
        context: AuthenticatedRequestContext,
        providerListId: String,
        songs: List<RemoteCatalogRef>,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (context.isLiteSession()) return removeTracksFromOwnedLitePlaylist(
            context, providerListId, songs, mutationAdmission = mutationAdmission,
        )
        if (songs.isEmpty()) return AccountWriteOutcome.NoOpAlreadySatisfied
        val targetRead = readOwnedTarget(context, providerListId)
        val target = targetRead.value ?: return AccountWriteOutcome.Failed(requireNotNull(targetRead.failure))
        val providerType = target.providerType?.takeIf { it in 0..1 }
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val destination = destinationContext(target)
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val requested = songs.toSet()
        val preSatisfied = linkedSetOf<RemoteCatalogRef>()
        val previouslyUnsatisfied = linkedSetOf<RemoteCatalogRef>()
        var identityFailure: AccountWriteFailure? = null
        val providerFileIds = mutableListOf<String>()
        val pre = readMembership(context, providerListId, providerType)
        val preSnapshot = pre.value ?: return AccountWriteOutcome.Failed(requireNotNull(pre.failure))
        requested.forEach { song ->
            val matches = preSnapshot.items.filter { it.canonicalSong == song }
            when {
                matches.isEmpty() -> preSatisfied += song
                matches.size != 1 -> {
                    previouslyUnsatisfied += song
                    identityFailure = AccountWriteFailure.InvalidAuthoritativeState
                }
                matches.single().providerFileId.isNullOrBlank() -> {
                    previouslyUnsatisfied += song
                    identityFailure = AccountWriteFailure.MissingMembershipFileId
                }
                else -> {
                    previouslyUnsatisfied += song
                    providerFileIds += requireNotNull(matches.single().providerFileId)
                }
            }
        }
        if (preSatisfied.size == requested.size) return AccountWriteOutcome.NoOpAlreadySatisfied
        if (identityFailure != null) return AccountWriteOutcome.Failed(identityFailure!!)
        val request = try {
            requestFactory.deleteSongs(destination, providerFileIds)
        } catch (_: IllegalArgumentException) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val write = execute(context, request, false, mutationAdmission = mutationAdmission)

        val post = readMembership(context, providerListId, providerType)
        val postSnapshot = post.value ?: return AccountWriteOutcome.Ambiguous
        val present = postSnapshot.items.mapTo(linkedSetOf()) { it.canonicalSong }
        val satisfied = requested - present
        val unsatisfied = requested - satisfied
        val newlySatisfied = previouslyUnsatisfied.intersect(satisfied)
        return when {
            unsatisfied.isEmpty() -> AccountWriteOutcome.Succeeded()
            newlySatisfied.isNotEmpty() -> AccountWriteOutcome.Partial(satisfied, unsatisfied)
            else -> AccountWriteOutcome.Failed(write.failureWhenNotReconciled())
        }
    }

    private suspend fun favoriteSongLite(
        context: AuthenticatedRequestContext,
        song: AccountWriteSong,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        val rootRead = readLibrary(context)
        val root = rootRead.value ?: return AccountWriteOutcome.Failed(requireNotNull(rootRead.failure))
        val favorites = root.favorites
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.FavoritesUnavailable)
        if (
            favorites.systemKind != AccountPlaylistSystemKind.Favorites ||
            favorites.relationship != AccountPlaylistRelationship.Owned ||
            favorites.providerType != 0
        ) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        return addTracksToOwnedLitePlaylist(
            context,
            favorites.providerListId,
            listOf(IndexedWriteSong(0, song)),
            prevalidatedOwnedTarget = favorites,
            mutationAdmission = mutationAdmission,
        )
    }

    private suspend fun unfavoriteSongLite(
        context: AuthenticatedRequestContext,
        song: RemoteCatalogRef,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        val rootRead = readLibrary(context)
        val root = rootRead.value ?: return AccountWriteOutcome.Failed(requireNotNull(rootRead.failure))
        val favorites = root.favorites ?: return AccountWriteOutcome.NoOpAlreadySatisfied
        if (
            favorites.systemKind != AccountPlaylistSystemKind.Favorites ||
            favorites.relationship != AccountPlaylistRelationship.Owned ||
            favorites.providerType != 0
        ) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        return removeTracksFromOwnedLitePlaylist(
            context, favorites.providerListId, listOf(song),
            prevalidatedOwnedTarget = favorites,
            mutationAdmission = mutationAdmission,
        )
    }

    private suspend fun createLitePlaylist(
        context: AuthenticatedRequestContext,
        command: CreatePlaylistCommand,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (command.providerPrivateFlag != 0 || !liteAuthorityAccepted(context, LITE_V4_CREATE_OWNED_CONTRACT)) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val preRead = readLibrary(context)
        val pre = preRead.value ?: return AccountWriteOutcome.Failed(requireNotNull(preRead.failure))
        val request = runCatching {
            liteCreateRequestFactory.createOwned(LiteV4CreateOwnedCommand(command.name, pre.totalVersion))
        }.getOrElse {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val write = execute(
            context,
            request,
            requireProviderListId = true,
            responseParserOverride = liteResponseParser::parseAddList,
            mutationAdmission = mutationAdmission,
        )
        if (write !is WriteAttempt.Accepted) {
            return when (write) {
                is WriteAttempt.Rejected -> AccountWriteOutcome.Failed(write.failure)
                else -> AccountWriteOutcome.AmbiguousCreateOutcome
            }
        }
        val assigned = write.providerListId ?: return AccountWriteOutcome.AmbiguousCreateOutcome
        val postRead = readLibrary(context)
        val post = postRead.value ?: return AccountWriteOutcome.AmbiguousCreateOutcome
        if (post.totalVersion <= pre.totalVersion) return AccountWriteOutcome.AmbiguousCreateOutcome
        val rows = post.playlists.filter { it.providerListId == assigned }
        if (rows.size != 1) return AccountWriteOutcome.AmbiguousCreateOutcome
        val row = rows.single()
        return if (
            row.relationship == AccountPlaylistRelationship.Owned &&
            row.providerType == 0 &&
            row.providerSource == 1
        ) {
            AccountWriteOutcome.Succeeded(providerListId = assigned)
        } else {
            AccountWriteOutcome.AmbiguousCreateOutcome
        }
    }

    /** Debug-only, credential-free V4 Save classification. Never log identities or bodies. */
    private fun traceLiteSave(stage: String, classification: String) {
        if (com.wenking.samoyedmusic.BuildConfig.DEBUG) {
            runCatching {
                android.util.Log.i("CODE4_LITE_SAVE", "stage=$stage class=$classification")
            }
        }
    }

    private suspend fun saveLitePlaylist(
        context: AuthenticatedRequestContext,
        command: SavePlaylistCommand,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        val source = command.liteSourceIdentity
        if (source == null) {
            traceLiteSave("admission", "missing_verified_source")
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        if (command.providerPrivateFlag != 0 || !liteAuthorityAccepted(context, LITE_V4_SAVE_PLAYLIST_CONTRACT)) {
            traceLiteSave("admission", "provider_gate_denied")
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val preRead = readLibrary(context)
        val pre = preRead.value
        if (pre == null) {
            traceLiteSave("pre_root", "unavailable")
            return AccountWriteOutcome.Failed(requireNotNull(preRead.failure))
        }
        val before = pre.savedRows(source)
        if (before.size > 1) {
            traceLiteSave("pre_membership", "duplicate_conflict")
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        if (before.size == 1) {
            traceLiteSave("pre_membership", "already_saved_no_write")
            return AccountWriteOutcome.NoOpAlreadySatisfied
        }
        val request = runCatching {
            liteRequestFactory.savePlaylist(
                LiteV4SavePlaylistCommand(
                    name = command.name,
                    totalVersion = pre.totalVersion,
                    source = source,
                ),
            )
        }.getOrElse {
            traceLiteSave("request", "semantic_rejected")
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val write = execute(
            context,
            request,
            requireProviderListId = true,
            responseParserOverride = liteResponseParser::parseAddList,
            mutationAdmission = mutationAdmission,
        )
        traceLiteSave("ack", when (write) {
            is WriteAttempt.Accepted -> "accepted"
            is WriteAttempt.Rejected -> write.failure.javaClass.simpleName
            else -> "unconfirmed"
        })
        val postRead = readLibrary(context)
        val post = postRead.value
        if (post == null) {
            traceLiteSave("post_root", "unavailable_reconcile_bounded")
        } else {
            val after = post.savedRows(source)
            tracePlaylistSaveReadback("lite", "post", post, after, (write as? WriteAttempt.Accepted)?.providerListId)
            traceLiteSave("post_relation", when {
                after.size > 1 -> "duplicate_conflict"
                after.size == 1 && post.totalVersion > pre.totalVersion -> "present_version_increased"
                after.size == 1 -> "present_version_unchanged"
                post.totalVersion > pre.totalVersion -> "absent_version_increased"
                else -> "absent_version_unchanged"
            })
            if (
                write is WriteAttempt.Accepted &&
                after.size == 1 &&
                write.providerListId != null &&
                after.single().providerListId == write.providerListId
            ) {
                traceLiteSave("final", "verified_success")
                return AccountWriteOutcome.Succeeded(providerListId = write.providerListId)
            }
            if (write is WriteAttempt.Rejected && after.isEmpty()) {
                traceLiteSave("final", "rejected_absent")
                return AccountWriteOutcome.Failed(write.failure)
            }
        }

        // The Save mutation is non-idempotent. Never replay it to resolve an uncertain response.
        // Instead, perform a small bounded authoritative Root readback window for eventual
        // consistency. A later confirmed relationship may promote the original write to success.
        val acceptedProviderListId = (write as? WriteAttempt.Accepted)?.providerListId
        for (delayMs in listOf(75L, 200L)) {
            delay(delayMs)
            val retry = readLibrary(context).value ?: continue
            val retryRows = retry.savedRows(source)
            tracePlaylistSaveReadback("lite", "retry", retry, retryRows, acceptedProviderListId)
            traceLiteSave(
                "readback_recovery",
                when {
                    retryRows.size > 1 -> "duplicate_conflict"
                    retryRows.size == 1 && retry.totalVersion > pre.totalVersion ->
                        "present_version_increased"
                    retryRows.size == 1 -> "present_version_unchanged"
                    retry.totalVersion > pre.totalVersion -> "absent_version_increased"
                    else -> "absent_version_unchanged"
                },
            )
            if (
                acceptedProviderListId != null &&
                retryRows.size == 1 &&
                retryRows.single().providerListId == acceptedProviderListId
            ) {
                traceLiteSave("final", "verified_success_readback_recovery")
                return AccountWriteOutcome.Succeeded(providerListId = acceptedProviderListId)
            }
            if (write is WriteAttempt.Rejected && retryRows.isEmpty()) {
                traceLiteSave("final", "rejected_absent_readback_recovery")
                return AccountWriteOutcome.Failed(write.failure)
            }
        }
        traceLiteSave("final", "ambiguous_after_bounded_readback")
        return AccountWriteOutcome.Ambiguous
    }

    private suspend fun deleteLiteOwnedPlaylist(
        context: AuthenticatedRequestContext,
        providerListId: String,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (providerListId.isBlank() || !liteAuthorityAccepted(context, LITE_V3_DELETE_OWNED_CONTRACT)) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val preRead = readLibrary(context)
        val pre = preRead.value ?: return AccountWriteOutcome.Failed(requireNotNull(preRead.failure))
        val rows = pre.playlists.filter { it.providerListId == providerListId }
        if (rows.isEmpty()) return AccountWriteOutcome.NoOpAlreadySatisfied
        if (rows.size != 1) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val target = rows.single()
        if (target.relationship != AccountPlaylistRelationship.Owned) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.TargetNotOwned)
        }
        if (target.systemKind != AccountPlaylistSystemKind.Regular || target.providerType != 0) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val request = runCatching {
            liteRequestFactory.deleteList(
                LiteV3DeleteListCommand(
                    providerListId = target.providerListId,
                    totalVersion = pre.totalVersion,
                    providerType = 0,
                    contract = LITE_V3_DELETE_OWNED_CONTRACT,
                ),
            )
        }.getOrElse {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val write = execute(
            context,
            request,
            requireProviderListId = false,
            responseParserOverride = liteResponseParser::parseDeleteList,
            mutationAdmission = mutationAdmission,
        )
        val postRead = readLibrary(context)
        val post = postRead.value ?: return AccountWriteOutcome.Ambiguous
        val absent = post.playlists.none { it.providerListId == providerListId }
        return when {
            write is WriteAttempt.Accepted && absent && post.totalVersion > pre.totalVersion ->
                AccountWriteOutcome.Succeeded()
            write is WriteAttempt.Rejected && !absent -> AccountWriteOutcome.Failed(write.failure)
            else -> AccountWriteOutcome.Ambiguous
        }
    }

    private suspend fun unsaveLitePlaylistInternal(
        context: AuthenticatedRequestContext,
        source: LitePlaylistSourceIdentity,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (!liteAuthorityAccepted(context, LITE_V3_UNSAVE_PLAYLIST_CONTRACT)) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val preRead = readLibrary(context)
        val pre = preRead.value ?: return AccountWriteOutcome.Failed(requireNotNull(preRead.failure))
        val rows = pre.savedRows(source)
        if (rows.size != 1) return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val target = rows.single()
        if (target.providerType != 1 || target.relationship != AccountPlaylistRelationship.Saved) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val request = runCatching {
            liteRequestFactory.deleteList(
                LiteV3DeleteListCommand(
                    providerListId = target.providerListId,
                    totalVersion = pre.totalVersion,
                    providerType = 1,
                    contract = LITE_V3_UNSAVE_PLAYLIST_CONTRACT,
                ),
            )
        }.getOrElse {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val write = execute(
            context,
            request,
            requireProviderListId = false,
            responseParserOverride = liteResponseParser::parseDeleteList,
            mutationAdmission = mutationAdmission,
        )
        val postRead = readLibrary(context)
        val post = postRead.value ?: return AccountWriteOutcome.Ambiguous
        val targetAbsent = post.playlists.none { it.providerListId == target.providerListId }
        val relationAbsent = post.savedRows(source).isEmpty()
        return when {
            write is WriteAttempt.Accepted &&
                targetAbsent && relationAbsent && post.totalVersion > pre.totalVersion ->
                AccountWriteOutcome.Succeeded()
            write is WriteAttempt.Rejected && !targetAbsent -> AccountWriteOutcome.Failed(write.failure)
            else -> AccountWriteOutcome.Ambiguous
        }
    }

    private suspend fun addTracksToOwnedLitePlaylist(
        context: AuthenticatedRequestContext,
        providerListId: String,
        songs: List<IndexedWriteSong>,
        prevalidatedOwnedTarget: AccountPlaylistMembership? = null,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (songs.isEmpty()) return AccountWriteOutcome.NoOpAlreadySatisfied
        if (!liteAuthorityAccepted(context, LITE_V4_ADD_SONGS_CONTRACT)) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        // Favorites' authoritative identity/session-bound Root was just read.
        // Reuse that Owned Favorites target; other callers retain their own Root.
        val target = if (prevalidatedOwnedTarget != null) {
            prevalidatedOwnedTarget.takeIf {
                it.providerListId == providerListId &&
                    it.relationship == AccountPlaylistRelationship.Owned &&
                    it.providerType == 0 &&
                    it.systemKind == AccountPlaylistSystemKind.Favorites
            } ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        } else {
            val read = readOwnedTarget(context, providerListId)
            read.value ?: return AccountWriteOutcome.Failed(requireNotNull(read.failure))
        }
        val providerType = target.providerType?.takeIf { it == 0 }
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val preRead = readMembership(context, providerListId, providerType)
        val pre = preRead.value ?: return AccountWriteOutcome.Failed(requireNotNull(preRead.failure))
        if (!pre.hasCompleteCanonicalMembershipTruth()) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val listVersion = pre.providerListVersion
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val requested = songs.mapTo(linkedSetOf()) { it.song.canonicalSong }
        val preSatisfied = requested.filterTo(linkedSetOf()) { pre.contains(it) }
        val missing = songs.filter { it.song.canonicalSong !in preSatisfied }
        if (missing.isEmpty()) return AccountWriteOutcome.NoOpAlreadySatisfied
        val destination = runCatching {
            LiteV4SongDestination(providerListId, listVersion, providerType)
        }.getOrElse {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val occurrences = runCatching {
            missing.mapIndexed { index, item ->
                LiteV4AddSongOccurrence(
                    song = item.song,
                    sort = pre.items.size + index + 1,
                )
            }
        }.getOrElse {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val request = runCatching { liteRequestFactory.addSongs(destination, occurrences) }.getOrElse {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val write = execute(
            context,
            request,
            requireProviderListId = false,
            responseParserOverride = liteResponseParser::parseAddSongs,
            mutationAdmission = mutationAdmission,
        )
        val postRead = readMembership(context, providerListId, providerType)
        val post = postRead.value ?: return AccountWriteOutcome.Ambiguous
        if (!post.hasCompleteCanonicalMembershipTruth()) return AccountWriteOutcome.Ambiguous
        val present = post.items.mapTo(linkedSetOf()) { it.canonicalSong }
        val satisfied = requested.intersect(present)
        val unsatisfied = requested - satisfied
        val newlySatisfied = (requested - preSatisfied).intersect(satisfied)
        return when {
            write is WriteAttempt.Accepted && unsatisfied.isEmpty() -> AccountWriteOutcome.Succeeded()
            write is WriteAttempt.Accepted && newlySatisfied.isNotEmpty() ->
                AccountWriteOutcome.Partial(satisfied, unsatisfied)
            write is WriteAttempt.Rejected && newlySatisfied.isEmpty() ->
                AccountWriteOutcome.Failed(write.failure)
            else -> AccountWriteOutcome.Ambiguous
        }
    }

    private suspend fun removeTracksFromOwnedLitePlaylist(
        context: AuthenticatedRequestContext,
        providerListId: String,
        songs: List<RemoteCatalogRef>,
        prevalidatedOwnedTarget: AccountPlaylistMembership? = null,
        mutationAdmission: MutationAdmission,
    ): AccountWriteOutcome {
        if (songs.isEmpty()) return AccountWriteOutcome.NoOpAlreadySatisfied
        if (!liteAuthorityAccepted(context, LITE_V4_DELETE_SONGS_CONTRACT)) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        // Favorites' authoritative identity/session-bound Root was just read.
        // Reuse that Owned Favorites target; other callers retain their own Root.
        val target = if (prevalidatedOwnedTarget != null) {
            prevalidatedOwnedTarget.takeIf {
                it.providerListId == providerListId &&
                    it.relationship == AccountPlaylistRelationship.Owned &&
                    it.providerType == 0 &&
                    it.systemKind == AccountPlaylistSystemKind.Favorites
            } ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        } else {
            val read = readOwnedTarget(context, providerListId)
            read.value ?: return AccountWriteOutcome.Failed(requireNotNull(read.failure))
        }
        val providerType = target.providerType?.takeIf { it == 0 }
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val preRead = readMembership(context, providerListId, providerType)
        val pre = preRead.value ?: return AccountWriteOutcome.Failed(requireNotNull(preRead.failure))
        if (!pre.hasCompleteCanonicalMembershipTruth()) {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val listVersion = pre.providerListVersion
            ?: return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        val requested = songs.toSet()
        val preSatisfied = linkedSetOf<RemoteCatalogRef>()
        val members = mutableListOf<LiteV4DeleteSongMember>()
        requested.forEach { song ->
            val matches = pre.items.filter { it.canonicalSong == song }
            when {
                matches.isEmpty() -> preSatisfied += song
                matches.size != 1 -> return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
                else -> {
                    val fileId = matches.single().providerFileId
                        ?: return AccountWriteOutcome.Failed(AccountWriteFailure.MissingMembershipFileId)
                    val member = runCatching { LiteV4DeleteSongMember(fileId) }.getOrElse {
                        return AccountWriteOutcome.Failed(AccountWriteFailure.MissingMembershipFileId)
                    }
                    members += member
                }
            }
        }
        if (preSatisfied.size == requested.size) return AccountWriteOutcome.NoOpAlreadySatisfied
        val destination = runCatching {
            LiteV4SongDestination(providerListId, listVersion, providerType)
        }.getOrElse {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val request = runCatching { liteRequestFactory.deleteSongs(destination, members) }.getOrElse {
            return AccountWriteOutcome.Failed(AccountWriteFailure.InvalidAuthoritativeState)
        }
        val write = execute(
            context,
            request,
            requireProviderListId = false,
            responseParserOverride = liteResponseParser::parseDeleteSongs,
            mutationAdmission = mutationAdmission,
        )
        val postRead = readMembership(context, providerListId, providerType)
        val post = postRead.value ?: return AccountWriteOutcome.Ambiguous
        if (!post.hasCompleteCanonicalMembershipTruth()) return AccountWriteOutcome.Ambiguous
        val present = post.items.mapTo(linkedSetOf()) { it.canonicalSong }
        val satisfied = requested - present
        val unsatisfied = requested - satisfied
        val newlySatisfied = (requested - preSatisfied).intersect(satisfied)
        return when {
            write is WriteAttempt.Accepted && unsatisfied.isEmpty() -> AccountWriteOutcome.Succeeded()
            write is WriteAttempt.Accepted && newlySatisfied.isNotEmpty() ->
                AccountWriteOutcome.Partial(satisfied, unsatisfied)
            write is WriteAttempt.Rejected && newlySatisfied.isEmpty() ->
                AccountWriteOutcome.Failed(write.failure)
            else -> AccountWriteOutcome.Ambiguous
        }
    }

    private fun AuthenticatedRequestContext.isLiteSession(): Boolean =
        sessionNamespace == KugouSessionNamespace.LITE &&
            sessionGeneration.namespace == KugouSessionNamespace.LITE

    private fun liteAuthorityAccepted(
        context: AuthenticatedRequestContext,
        contract: LiteAccountCollectionWriteContract,
    ): Boolean =
        accountLiteCollectionWriteAuthorityOrNull(
            selectedBackend = KugouBackend.LITE,
            selectedAuthority = context,
            admission = LiteAccountCollectionWriteAdmission(
                accountIdentity = context.accountIdentity,
                sessionGeneration = context.sessionGeneration,
                contract = contract,
            ),
            providerGate = liteProviderGate,
        ) != null

    /** Debug evidence only: distinguish absent ACK ID from source/classification mismatch. */
    private fun tracePlaylistSaveReadback(
        backend: String,
        stage: String,
        snapshot: AccountLibrarySnapshot?,
        sourceMatches: List<AccountPlaylistMembership>,
        assignedId: String?,
    ) = FavoriteLatencyLog.emit {
        val assignedRows = snapshot?.playlists.orEmpty().filter { assignedId != null && it.providerListId == assignedId }
        "playlist_save_root backend=$backend stage=$stage version=${snapshot?.totalVersion} " +
            "sourceMatches=${sourceMatches.size} ackIdPresent=${assignedId != null} ackRows=${assignedRows.size} " +
            "ackSourceMatch=${sourceMatches.any { it.providerListId == assignedId }} " +
            "ackSaved=${assignedRows.count { it.relationship == AccountPlaylistRelationship.Saved }} " +
            "ackPlaylist=${assignedRows.count { it.providerSource == 1 && it.savedResourceKind == AccountSavedResourceKind.Playlist }}"
    }

    private fun AccountLibrarySnapshot.savedRows(source: LitePlaylistSourceIdentity): List<AccountPlaylistMembership> =
        playlists.filter { row ->
            val normalized = verifiedLitePlaylistSourceIdentity(
                creatorUserId = row.creator?.providerUserId,
                explicitSourceListId = row.creator?.providerListId,
                sourceGlobalId = row.creator?.providerGid,
            )
            row.relationship == AccountPlaylistRelationship.Saved &&
                row.providerType == 1 &&
                row.providerSource == 1 &&
                row.savedResourceKind == AccountSavedResourceKind.Playlist &&
                normalized?.creatorUserId == source.creatorUserId &&
                normalized.sourceListId == source.sourceListId &&
                (source.sourceGlobalId == null || normalized.sourceGlobalId == source.sourceGlobalId)
        }

    private suspend fun readOwnedTarget(
        context: AuthenticatedRequestContext,
        providerListId: String,
    ): ReadValue<AccountPlaylistMembership> {
        if (providerListId.isBlank()) return ReadValue(failure = AccountWriteFailure.TargetMissing)
        val read = readLibrary(context)
        val snapshot = read.value ?: return ReadValue(failure = read.failure)
        val matches = snapshot.playlists.filter { it.providerListId == providerListId }
        return when {
            matches.isEmpty() -> ReadValue(failure = AccountWriteFailure.TargetMissing)
            matches.size != 1 -> ReadValue(failure = AccountWriteFailure.InvalidAuthoritativeState)
            matches.single().relationship != AccountPlaylistRelationship.Owned -> ReadValue(failure = AccountWriteFailure.TargetNotOwned)
            else -> ReadValue(value = matches.single())
        }
    }

    private fun destinationContext(playlist: AccountPlaylistMembership): AccountWriteDestinationContext? {
        val version = playlist.providerListVersion ?: return null
        val type = playlist.providerType ?: return null
        return AccountWriteDestinationContext(playlist.providerListId, version, type)
    }

    private fun deleteContext(
        snapshot: AccountLibrarySnapshot,
        playlist: AccountPlaylistMembership,
    ): AccountWriteDeleteContext? {
        val providerListId = playlist.providerListId.toLongOrNull()?.takeIf { it > 0L } ?: return null
        val type = playlist.providerType ?: return null
        if (type < 0) return null
        return AccountWriteDeleteContext(
            providerListId = providerListId,
            totalVersion = snapshot.totalVersion,
            providerType = type,
        )
    }

    private fun AccountWriteSong.hasRequiredProviderAddMetadata(): Boolean =
        timelenMs != null && sizeBytes != null && providerBitrate != null

    private suspend fun readLibrary(context: AuthenticatedRequestContext): ReadValue<AccountLibrarySnapshot> {
        val startedMs = FavoriteLatencyLog.nowMs()
        FavoriteLatencyLog.emit { "root_read_start backend=${context.sessionNamespace}" }
        return try {
        when (val result = readRepository.readPlaylists(context)) {
            is AccountReadResult.Failure -> ReadValue(failure = mapReadFailure(result.failure))
            is AccountReadResult.Success -> {
                val value = result.value
                if (value.accountIdentity != context.accountIdentity || value.sessionGeneration != context.sessionGeneration) {
                    ReadValue(failure = AccountWriteFailure.InvalidAuthoritativeState)
                } else {
                    ReadValue(value = value)
                }
            }
        }
        } finally {
            FavoriteLatencyLog.emit {
                "root_read backend=${context.sessionNamespace} elapsedMs=${FavoriteLatencyLog.nowMs() - startedMs}"
            }
        }
    }

    private suspend fun readRenameSnapshot(
        context: AuthenticatedRequestContext,
    ): ReadValue<KugouAccountPlaylistRenameSnapshot> {
        val renameReadRepository = readRepository as? KugouPlaylistRenameReadRepository
            ?: return ReadValue(failure = AccountWriteFailure.InvalidAuthoritativeState)
        return when (val result = renameReadRepository.readPlaylistsForRename(context)) {
            is AccountReadResult.Failure -> ReadValue(failure = mapReadFailure(result.failure))
            is AccountReadResult.Success -> {
                val value = result.value
                if (
                    value.accountIdentity != context.accountIdentity ||
                    value.sessionGeneration != context.sessionGeneration ||
                    value.sessionNamespace != KugouSessionNamespace.STANDARD ||
                    value.backend != KugouBackend.STANDARD ||
                    value.library.accountIdentity != context.accountIdentity ||
                    value.library.sessionGeneration != context.sessionGeneration
                ) {
                    ReadValue(failure = AccountWriteFailure.InvalidAuthoritativeState)
                } else {
                    ReadValue(value = value)
                }
            }
        }
    }

    private suspend fun readMembership(
        context: AuthenticatedRequestContext,
        providerListId: String,
        providerType: Int,
    ): ReadValue<AccountPlaylistTrackSnapshot> {
        val startedMs = FavoriteLatencyLog.nowMs()
        FavoriteLatencyLog.emit { "membership_read_start backend=${context.sessionNamespace}" }
        return try {
        when (val result = readRepository.readPlaylistMembership(context, providerListId, providerType)) {
        is AccountReadResult.Failure -> ReadValue(failure = mapReadFailure(result.failure))
        is AccountReadResult.Success -> if (result.value.providerListId == providerListId) {
            ReadValue(value = result.value)
        } else {
            ReadValue(failure = AccountWriteFailure.InvalidAuthoritativeState)
        }
        }
        } finally {
            FavoriteLatencyLog.emit {
                "membership_read backend=${context.sessionNamespace} elapsedMs=${FavoriteLatencyLog.nowMs() - startedMs}"
            }
        }
    }

    private suspend fun execute(
        context: AuthenticatedRequestContext,
        request: AuthenticatedRequest,
        requireProviderListId: Boolean,
        responseParserOverride: ((com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse) -> KugouWriteResponseResult)? = null,
        mutationAdmission: MutationAdmission = MutationAdmission.Always,
    ): WriteAttempt {
        if (!mutationAdmission.tryClaim {
                context.sessionGeneration.namespace == context.sessionNamespace
            }
        ) return WriteAttempt.Rejected(AccountWriteFailure.StaleSession)
        val startedMs = FavoriteLatencyLog.nowMs()
        FavoriteLatencyLog.emit { "T2 dispatch backend=${context.sessionNamespace}" }
        return try {
        val response = context.executor.execute(request)
        if (response.statusCode == 599) {
            WriteAttempt.TransportAmbiguous
        } else {
            val parsed = responseParserOverride?.invoke(response) ?: when (request.endpoint) {
                ACCOUNT_WRITE_ADD_SONGS_ENDPOINT -> responseParser.parseAddSongV7(response)
                ACCOUNT_WRITE_DELETE_SONGS_ENDPOINT -> responseParser.parseDeleteSongsV5(response)
                ACCOUNT_WRITE_RENAME_PLAYLIST_ENDPOINT -> responseParser.parseRenameV4(response)
                else -> responseParser.parse(response, requireProviderListId)
            }
            when (parsed) {
                is KugouWriteResponseResult.Accepted -> WriteAttempt.Accepted(parsed.providerListId)
                is KugouWriteResponseResult.Rejected -> WriteAttempt.Rejected(parsed.failure)
                KugouWriteResponseResult.UnknownAcknowledgement -> WriteAttempt.UnknownAcknowledgement
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        WriteAttempt.TransportAmbiguous
    } finally {
        FavoriteLatencyLog.emit {
            "T3 provider_ack_or_transport backend=${context.sessionNamespace} elapsedMs=${FavoriteLatencyLog.nowMs() - startedMs}"
        }
    }
    }

    private fun mapReadFailure(failure: AccountReadFailure): AccountWriteFailure = when (failure) {
        AccountReadFailure.StaleSession -> AccountWriteFailure.StaleSession
        else -> AccountWriteFailure.ReadFailure(failure)
    }

    private fun deriveAddOutcome(
        requested: Set<RemoteCatalogRef>,
        preSatisfied: Set<RemoteCatalogRef>,
        presentAfter: Set<RemoteCatalogRef>,
        write: WriteAttempt,
    ): AccountWriteOutcome {
        val satisfied = requested.intersect(presentAfter)
        val unsatisfied = requested - satisfied
        val previouslyUnsatisfied = requested - preSatisfied
        val newlySatisfied = previouslyUnsatisfied.intersect(satisfied)
        return when {
            unsatisfied.isEmpty() -> AccountWriteOutcome.Succeeded()
            newlySatisfied.isNotEmpty() -> AccountWriteOutcome.Partial(satisfied, unsatisfied)
            else -> AccountWriteOutcome.Failed(write.failureWhenNotReconciled())
        }
    }

    private fun AccountPlaylistTrackSnapshot.contains(song: RemoteCatalogRef): Boolean = items.any { it.canonicalSong == song }

    private fun AccountPlaylistTrackSnapshot.hasCompleteCanonicalMembershipTruth(): Boolean =
        providerTotalCount == rawRowCount && unresolvedRowCount == 0 && items.size == rawRowCount

    private fun AccountLibrarySnapshot.savedRows(canonicalPlaylist: RemoteCatalogRef): List<AccountPlaylistMembership> =
        playlists.filter { it.matchesSavedPlaylistSource(canonicalPlaylist) }

    private fun requireSong(song: RemoteCatalogRef) {
        require(song.provider == RemoteCatalogProvider.Kugou)
        require(song.entityKind == RemoteCatalogEntityKind.Song)
    }

    private fun requirePlaylist(playlist: RemoteCatalogRef) {
        require(playlist.provider == RemoteCatalogProvider.Kugou)
        require(playlist.entityKind == RemoteCatalogEntityKind.Playlist)
    }

    private data class ReadValue<T>(
        val value: T? = null,
        val failure: AccountWriteFailure? = null,
    )

    private data class IndexedWriteSong(
        val originalIndex: Int,
        val song: AccountWriteSong,
    )

    private sealed interface WriteAttempt {
        data class Accepted(val providerListId: String?) : WriteAttempt
        data class Rejected(val failure: AccountWriteFailure) : WriteAttempt
        data object UnknownAcknowledgement : WriteAttempt
        data object TransportAmbiguous : WriteAttempt
    }

    private fun WriteAttempt.failureWhenNotReconciled(): AccountWriteFailure = when (this) {
        is WriteAttempt.Accepted -> AccountWriteFailure.GenericProviderFailure
        is WriteAttempt.Rejected -> failure
        WriteAttempt.UnknownAcknowledgement -> AccountWriteFailure.TransportNotConfirmed
        WriteAttempt.TransportAmbiguous -> AccountWriteFailure.TransportNotConfirmed
    }
}
