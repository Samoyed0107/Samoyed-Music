package com.wenking.samoyedmusic.feature.account.albumcollect

import com.wenking.samoyedmusic.core.model.RemoteCatalogEntityKind
import com.wenking.samoyedmusic.core.model.RemoteCatalogProvider
import com.wenking.samoyedmusic.core.model.RemoteCatalogRef
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistCreatorIdentity
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistMembership
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistRelationship
import com.wenking.samoyedmusic.feature.account.library.AccountPlaylistSystemKind
import com.wenking.samoyedmusic.feature.account.library.AccountSavedResourceKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumCollectionReadResolverTest {
    private fun ref(id: String) =
        RemoteCatalogRef(RemoteCatalogProvider.Kugou, RemoteCatalogEntityKind.Album, id)

    private fun row(
        member: String,
        sourceAlbum: String?,
        title: String = "CLANNAD Original Soundtrack",
    ) = AccountPlaylistMembership(
        providerListId = member,
        canonicalPlaylist = null,
        relationship = AccountPlaylistRelationship.Saved,
        providerType = 1,
        providerListVersion = 1,
        title = title,
        description = null,
        artworkUrl = null,
        creator = AccountPlaylistCreatorIdentity(null, null, sourceAlbum, null),
        providerPrivateFlag = null,
        providerPublishFlag = null,
        trackCount = 15,
        providerSort = null,
        createdAt = null,
        updatedAt = null,
        systemKind = AccountPlaylistSystemKind.Regular,
        providerDefaultFlag = null,
        tags = emptyList(),
        providerSource = 2,
        savedResourceKind = AccountSavedResourceKind.Album,
    )

    @Test
    fun liteRootRead_canProveExactCollectedAlbumWithoutGrantingMutation() = runBlocking {
        val identity = com.wenking.samoyedmusic.feature.account.auth.AccountIdentity(
            com.wenking.samoyedmusic.feature.account.auth.AccountProvider.KUGOU, "42",
        )
        val generation = com.wenking.samoyedmusic.feature.account.auth.SessionGeneration(
            2, com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace.LITE,
        )
        val context = com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext(
            accountIdentity = identity,
            sessionGeneration = generation,
            provider = com.wenking.samoyedmusic.feature.account.auth.AccountProvider.KUGOU,
            deviceContext = com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext(
                "mid", "uuid", "dfid", "android",
            ),
            executor = com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor {
                error("Offline read test must not reach Provider")
            },
            sessionNamespace = com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace.LITE,
        )
        var readCalls = 0
        var snapshotGeneration = generation
        val reader = object : com.wenking.samoyedmusic.feature.account.library.AccountReadRepository {
            override suspend fun readPlaylists(
                context: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext,
            ): com.wenking.samoyedmusic.feature.account.library.AccountReadResult<
                com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot
            > {
                readCalls++
                return com.wenking.samoyedmusic.feature.account.library.AccountReadResult.Success(
                    com.wenking.samoyedmusic.feature.account.library.AccountLibrarySnapshot(
                        accountIdentity = identity,
                        sessionGeneration = snapshotGeneration,
                        totalVersion = 17,
                        playlists = listOf(row("991", "123")),
                        favorites = null,
                    ),
                )
            }

            override suspend fun readPlaylistMembership(
                context: com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext,
                providerListId: String,
                providerType: Int,
            ): com.wenking.samoyedmusic.feature.account.library.AccountReadResult<
                com.wenking.samoyedmusic.feature.account.library.AccountPlaylistTrackSnapshot
            > = error("Album relation reads Root only")
        }
        val resolver = AlbumCollectionReadResolver(reader)
        assertEquals(AlbumCollectionRelation.Collected("991"), resolver.resolve(context, ref("123")))
        snapshotGeneration = com.wenking.samoyedmusic.feature.account.auth.SessionGeneration(
            3, com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace.LITE,
        )
        assertEquals(
            AlbumCollectionRelation.Unknown(AlbumRelationUnknownReason.AccountAuthorityChanged),
            resolver.resolve(context, ref("123")),
        )
        assertEquals(2, readCalls)
    }

    @Test
    fun independentlyVerifiedExactAlbumIdentityCanReportCollected() = runBlocking {
        val relation = reconcileAlbumSource2Relations(
            listOf(row("991", "123")),
            ref("123"),
            19,
        )
        assertEquals(AlbumCollectionRelation.Collected("991"), relation)
    }

    @Test
    fun completeRootAbsenceNeedsNoUnrelatedAlbumAnchor() = runBlocking {
        val rows = listOf(row("991", "123"))
        val relation = reconcileAlbumSource2Relations(rows, ref("456"), 19)
        assertEquals(AlbumCollectionRelation.NotCollected(19), relation)
        val emptyRoot = reconcileAlbumSource2Relations(emptyList(), ref("456"), 20)
        assertEquals(AlbumCollectionRelation.NotCollected(20), emptyRoot)
    }

    @Test
    fun explicitSourceThreeDoesNotPoisonStandardAlbumPresenceOrAbsence() = runBlocking {
        val unrelated = row("993", "789").copy(
            providerSource = 3,
            savedResourceKind = AccountSavedResourceKind.Unknown,
        )
        assertEquals(
            AlbumCollectionRelation.Collected("991"),
            reconcileAlbumSource2Relations(listOf(row("991", "123"), unrelated), ref("123"), 19),
        )
        assertEquals(
            AlbumCollectionRelation.NotCollected(19),
            reconcileAlbumSource2Relations(listOf(unrelated), ref("456"), 19),
        )
    }

    @Test
    fun invalidOrDuplicatedSourceIdsNeverBecomeCollectedOrNotCollected() = runBlocking {
        val candidate = listOf(row("991", "123"), row("992", "123"))
        val duplicate = reconcileAlbumSource2Relations(candidate, ref("123"), 19)
        assertTrue(duplicate is AlbumCollectionRelation.Unknown)

        val invalid = reconcileAlbumSource2Relations(listOf(row("991", "0")), ref("456"), 19)
        assertEquals(AlbumCollectionRelation.NotCollected(19), invalid)

        val absent = reconcileAlbumSource2Relations(emptyList(), ref("456"), 19)
        assertEquals(AlbumCollectionRelation.NotCollected(19), absent)
    }

    @Test
    fun unrelatedUnclassifiedSavedRowDoesNotBlockTargetAbsence() = runBlocking {
        val verifiedAnchor = row("991", "123")
        val unknownSaved = row("992", "789").copy(
            providerSource = null,
            savedResourceKind = AccountSavedResourceKind.Unknown,
        )
        val relation = reconcileAlbumSource2Relations(
            listOf(verifiedAnchor, unknownSaved),
            ref("456"),
            19,
        )
        assertEquals(AlbumCollectionRelation.NotCollected(19), relation)
    }

    @Test
    fun sameNumericSourcePlaylistIdIsNotAnAlbumConflictButMembershipAliasIs() = runBlocking {
        val playlist = row("992", "123").copy(providerSource = 1,
            savedResourceKind = AccountSavedResourceKind.Playlist)
        assertEquals(AlbumCollectionRelation.NotCollected(19),
            reconcileAlbumSource2Relations(listOf(playlist), ref("123"), 19))
        assertEquals(AlbumCollectionRelation.Collected("991"),
            reconcileAlbumSource2Relations(listOf(playlist, row("991", "123")), ref("123"), 19))
        assertTrue(reconcileAlbumSource2Relations(listOf(row("991", "123"), playlist.copy(providerListId = "991")),
            ref("123"), 19) is AlbumCollectionRelation.Unknown)
    }

    @Test
    fun unrelatedTitleNeverActsAsAlbumAbsenceAnchor() = runBlocking {
        val relation = reconcileAlbumSource2Relations(
            listOf(row("991", "123", "第二天堂")),
            ref("456"),
            19,
        )
        assertEquals(AlbumCollectionRelation.NotCollected(19), relation)
    }
}
