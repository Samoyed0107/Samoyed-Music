package com.wenking.samoyedmusic.feature.account.library.remote

import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.account.library.AccountReadResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouAccountRenameReadSidecarTest {
    @Test
    fun renameRead_preservesRawStrings_projectsMissingMutualToFalse_andBindsSameRevision() = runBlocking {
        val requests = mutableListOf<AuthenticatedRequest>()
        val response = rootResponse(
            totalVersion = 3149,
            row = validRow(name = "Name A", mutualFragment = ""),
        )
        val result = KugouAccountReadRepository(pageSize = 30, maxPages = 2)
            .readPlaylistsForRename(context(ArrayDeque(listOf(response)), requests))
            as AccountReadResult.Success<KugouAccountPlaylistRenameSnapshot>

        assertEquals(1, requests.size)
        assertEquals(3149L, result.value.library.totalVersion)
        assertEquals(result.value.library.accountIdentity, result.value.accountIdentity)
        assertEquals(result.value.library.sessionGeneration, result.value.sessionGeneration)
        val metadata = requireNotNull(result.value.metadataByProviderListId["3003"])
        assertEquals("3003", metadata.providerListId)
        assertEquals("Name A", metadata.currentName)
        assertEquals(7, metadata.sort)
        assertEquals("经典,流行", metadata.tags)
        assertEquals("  keep whitespace  ", metadata.intro)
        assertTrue(metadata.isPrivate)
        assertFalse(metadata.isMutual)
    }

    @Test
    fun renameRead_acceptsExplicitMutualZeroAndOne_butUnsupportedRawShapeDoesNotGainSidecar() = runBlocking {
        suspend fun metadata(mutualFragment: String, tagsFragment: String = "\"经典\""): KugouPlaylistModifyMetadata? {
            val response = rootResponse(
                totalVersion = 7,
                row = validRow(
                    name = "Name A",
                    mutualFragment = mutualFragment,
                    tagsFragment = tagsFragment,
                ),
            )
            val result = KugouAccountReadRepository(pageSize = 30, maxPages = 2)
                .readPlaylistsForRename(context(ArrayDeque(listOf(response))))
                as AccountReadResult.Success<KugouAccountPlaylistRenameSnapshot>
            return result.value.metadataByProviderListId["3003"]
        }

        assertFalse(requireNotNull(metadata(""","is_mutual":0""")).isMutual)
        assertTrue(requireNotNull(metadata(""","is_mutual":1""")).isMutual)
        assertNull(metadata(""","is_mutual":true"""))
        assertNull(metadata("", tagsFragment = """["经典"]"""))
    }

    @Test
    fun renameRead_invalidCriticalRawFields_failRenameAdmissionWithoutInventingDefaults() = runBlocking {
        suspend fun sidecar(row: String): KugouPlaylistModifyMetadata? {
            val result = KugouAccountReadRepository()
                .readPlaylistsForRename(context(ArrayDeque(listOf(rootResponse(9, row)))))
                as AccountReadResult.Success<KugouAccountPlaylistRenameSnapshot>
            return result.value.metadataByProviderListId["3003"]
        }

        val valid = validRow("Name A", "")
        assertNull(sidecar(valid.replace(""""intro":"  keep whitespace  ",""", "")))
        assertNull(sidecar(valid.replace(""""sort":7""", """"sort":"7"""")))
        assertNull(sidecar(valid.replace(""""is_pri":1""", """"is_pri":true""")))

        val missingListId = valid.replace(""""listid":"3003",""", "")
        assertTrue(
            KugouAccountReadRepository()
                .readPlaylistsForRename(context(ArrayDeque(listOf(rootResponse(9, missingListId)))))
                is AccountReadResult.Failure,
        )
    }

    @Test
    fun renameRead_rawIsDefAdmission_isFailClosedExceptKnownRegularZero() = runBlocking {
        suspend fun sidecar(isDefValue: String?): KugouPlaylistModifyMetadata? {
            val base = validRow("Name A", "")
            val row = if (isDefValue == null) {
                base.replace("\"is_def\":0,", "")
            } else {
                base.replace("\"is_def\":0", "\"is_def\":$isDefValue")
            }
            val result = KugouAccountReadRepository()
                .readPlaylistsForRename(context(ArrayDeque(listOf(rootResponse(9, row)))))
                as AccountReadResult.Success<KugouAccountPlaylistRenameSnapshot>
            return result.value.metadataByProviderListId["3003"]
        }

        assertTrue(sidecar("0") != null)
        assertNull(sidecar(null))
        assertNull(sidecar("null"))
        assertNull(sidecar("3"))
        assertNull(sidecar("true"))
        assertNull(sidecar("1"))
        assertNull(sidecar("2"))
    }

    @Test
    fun preservationFingerprint_ignoresNameAndRootRevision_butTracksNonTargetMetadata() = runBlocking {
        suspend fun read(totalVersion: Long, name: String, sort: Int): KugouPlaylistModifyMetadata {
            val response = rootResponse(totalVersion, validRow(name = name, mutualFragment = "", sort = sort))
            val result = KugouAccountReadRepository()
                .readPlaylistsForRename(context(ArrayDeque(listOf(response))))
                as AccountReadResult.Success<KugouAccountPlaylistRenameSnapshot>
            return requireNotNull(result.value.metadataByProviderListId["3003"])
        }

        val a = read(3149, "Name A", 7)
        val b = read(3150, "Name B", 7)
        val changed = read(3150, "Name B", 8)
        assertEquals(a.preservationFingerprint, b.preservationFingerprint)
        assertTrue(a.preservationFingerprint != changed.preservationFingerprint)
    }

    @Test
    fun preservationFingerprint_structurallyDistinguishesMissingNullAndAllRawValueShapes() = runBlocking {
        suspend fun fingerprint(row: String): String {
            val result = KugouAccountReadRepository()
                .readPlaylistsForRename(context(ArrayDeque(listOf(rootResponse(12, row)))))
                as AccountReadResult.Success<KugouAccountPlaylistRenameSnapshot>
            return requireNotNull(result.value.metadataByProviderListId["3003"]).preservationFingerprint
        }

        val base = validRow("Name A", "")
        val marker = "\"pic\":\"https://example.invalid/cover.jpg\""
        val variants = listOf(
            base.replace("$marker,", ""),
            base.replace(marker, "\"pic\":null"),
            base.replace(marker, "\"pic\":\"\""),
            base.replace(marker, "\"pic\":\"<MISSING>\""),
            base.replace(marker, "\"pic\":\"https://example.invalid/other.jpg\""),
            base.replace(marker, "\"pic\":123"),
            base.replace(marker, "\"pic\":true"),
            base.replace(marker, "\"pic\":[\"x\"]"),
            base.replace(marker, "\"pic\":{\"x\":1}"),
        )
        val fingerprints = variants.map { fingerprint(it) }
        assertEquals(variants.size, fingerprints.toSet().size)
        assertEquals(fingerprints[3], fingerprint(variants[3]))
    }

    @Test
    fun renameRead_allowsOmittedProviderUserid_butRejectsContradictingProviderUserid() = runBlocking {
        val row = validRow("Name A", "")
        val canonical = rootResponse(12, row)
        val omitted = canonical.copy(body = canonical.body.replace(""""userid":"42",""", ""))
        assertTrue(
            KugouAccountReadRepository().readPlaylistsForRename(
                context(ArrayDeque(listOf(omitted))),
            ) is AccountReadResult.Success,
        )

        val mismatched = canonical.copy(body = canonical.body.replace(""""userid":"42"""", """"userid":"99""""))
        assertTrue(
            KugouAccountReadRepository().readPlaylistsForRename(
                context(ArrayDeque(listOf(mismatched))),
            ) is AccountReadResult.Failure,
        )
    }

    private fun context(
        responses: ArrayDeque<AuthenticatedResponse>,
        requests: MutableList<AuthenticatedRequest> = mutableListOf(),
    ) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        sessionGeneration = SessionGeneration(7),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { request ->
            requests += request
            responses.removeFirst()
        },
    )

    private fun rootResponse(totalVersion: Long, row: String) = AuthenticatedResponse(
        200,
        """{"status":1,"error_code":0,"data":{"userid":"42","list_count":1,"collect_count":0,"album_count":0,"total_ver":$totalVersion,"phone_flag":0,"provider_playlist_array":[$row]}}""",
    )

    private fun validRow(
        name: String,
        mutualFragment: String,
        tagsFragment: String = "\"经典,流行\"",
        sort: Int = 7,
    ) =
        """{"listid":"3003","global_collection_id":"global-3003","name":"$name","intro":"  keep whitespace  ","pic":"https://example.invalid/cover.jpg","count":5,"type":0,"list_create_userid":"42","list_create_username":"Owner","list_create_listid":"3003","list_create_gid":"creator-gid","list_ver":4,"is_pri":1,"is_publish":0,"is_def":0,"tags":$tagsFragment,"create_time":123,"update_time":456,"sort":$sort,"source":1$mutualFragment}"""
}
