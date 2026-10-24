package com.wenking.samoyedmusic.data.remote.kugou.liteaudio

import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.core.remote.KugouBackendProvenance
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentity
import com.wenking.samoyedmusic.core.remote.KugouNativeIdentityRole
import com.wenking.samoyedmusic.core.remote.KugouRemoteBinding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLiteAudioSourceContractTest {
    private val mid = "123456789012345678901234567890123456789"
    private val dfid = "SYNTHETICDFID0123456789ABC"
    private val fileHash = "abcdef0123456789abcdef0123456789"

    @Test
    fun frozenDefaultRequestMatchesAcceptedOfflineVector() {
        val request = KugouLiteAudioSourceRequestFactory(
            namespace = OwnKugouLiteAudioNamespaceBinding(mid = mid, dfid = dfid),
            clockSeconds = { 1_760_000_000L },
        ).create(
            KugouLiteAudioSourceIdentity(
                fileHashBinding = liteBinding(KugouNativeIdentityRole.HASH, fileHash.uppercase()),
            ),
        )

        assertEquals("GET", request.method)
        assertEquals("https", request.url.scheme)
        assertEquals("gateway.kugou.com", request.url.host)
        assertEquals("/v5/url", request.url.encodedPath)
        assertEquals(
            listOf(
                "dfid", "mid", "uuid", "appid", "clientver", "clienttime", "album_id", "area_code",
                "hash", "ssa_flag", "version", "need_ogg", "page_id", "quality", "album_audio_id", "behavior",
                "pid", "cmd", "pidversion", "IsFreePart", "ppage_id", "cdnBackup", "module", "key",
                "signature",
            ),
            request.url.queryParameterNames.toList(),
        )
        assertEquals(dfid, request.url.queryParameter("dfid"))
        assertEquals(mid, request.url.queryParameter("mid"))
        assertEquals("-", request.url.queryParameter("uuid"))
        assertEquals("3116", request.url.queryParameter("appid"))
        assertEquals("11430", request.url.queryParameter("clientver"))
        assertEquals("1760000000", request.url.queryParameter("clienttime"))
        assertEquals("0", request.url.queryParameter("album_id"))
        assertEquals("1", request.url.queryParameter("area_code"))
        assertEquals(fileHash, request.url.queryParameter("hash"))
        assertEquals("is_fromtrack", request.url.queryParameter("ssa_flag"))
        assertEquals("11430", request.url.queryParameter("version"))
        assertEquals("1", request.url.queryParameter("need_ogg"))
        assertEquals("967177915", request.url.queryParameter("page_id"))
        assertEquals("128", request.url.queryParameter("quality"))
        assertEquals("0", request.url.queryParameter("album_audio_id"))
        assertEquals("play", request.url.queryParameter("behavior"))
        assertEquals("411", request.url.queryParameter("pid"))
        assertEquals("26", request.url.queryParameter("cmd"))
        assertEquals("3001", request.url.queryParameter("pidversion"))
        assertEquals("0", request.url.queryParameter("IsFreePart"))
        assertEquals("356753938,823673182,967485191", request.url.queryParameter("ppage_id"))
        assertEquals("1", request.url.queryParameter("cdnBackup"))
        assertEquals("", request.url.queryParameter("module"))
        assertEquals("b8946c1e907f48072444c070f8488298", request.url.queryParameter("key"))
        assertEquals("1d105bdeb6df7512a72e90ba6ce33c24", request.url.queryParameter("signature"))

        assertEquals("trackercdn.kugou.com", request.header("x-router"))
        assertEquals("Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi", request.header("User-Agent"))
        assertEquals(dfid, request.header("dfid"))
        assertEquals("1760000000", request.header("clienttime"))
        assertEquals(mid, request.header("mid"))
        assertEquals("1", request.header("kg-rc"))
        assertEquals("5d816a0", request.header("kg-thash"))
        assertEquals("1", request.header("kg-rec"))
        assertEquals("B9EDA08A64250DEFFBCADDEE00F8F25F", request.header("kg-rf"))
        assertFalse(request.url.queryParameterNames.contains("userid"))
        assertFalse(request.url.queryParameterNames.contains("token"))
        assertEquals(null, request.header("Authorization"))
        assertEquals(null, request.header("Cookie"))
    }

    @Test
    fun backendAndProviderNativeRoleGuardsFailClosed() {
        val standardHash = KugouRemoteBinding(
            provenance = KugouBackendProvenance.Known(KugouBackend.STANDARD),
            nativeIdentity = KugouNativeIdentity(KugouNativeIdentityRole.HASH, fileHash),
        )
        assertThrows(IllegalArgumentException::class.java) {
            KugouLiteAudioSourceIdentity(fileHashBinding = standardHash)
        }
        assertThrows(IllegalArgumentException::class.java) {
            KugouLiteAudioSourceIdentity(
                fileHashBinding = standardHash.copy(provenance = KugouBackendProvenance.UnknownLegacy),
            )
        }
        for (role in listOf(KugouNativeIdentityRole.ALBUM_AUDIO_ID, KugouNativeIdentityRole.AUDIO_ID, KugouNativeIdentityRole.ALBUM_ID)) {
            assertThrows(IllegalArgumentException::class.java) {
                KugouLiteAudioSourceIdentity(fileHashBinding = liteBinding(role, fileHash))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            KugouLiteAudioSourceIdentity(
                fileHashBinding = liteBinding(KugouNativeIdentityRole.MIX_SONG_ID, fileHash),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            KugouLiteAudioSourceIdentity(
                fileHashBinding = liteBinding(KugouNativeIdentityRole.HASH, "not-a-file-hash"),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            KugouLiteAudioSourceIdentity(
                fileHashBinding = liteBinding(KugouNativeIdentityRole.HASH, fileHash),
                albumAudioBinding = liteBinding(KugouNativeIdentityRole.AUDIO_ID, "77"),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            KugouLiteAudioSourceIdentity(
                fileHashBinding = liteBinding(KugouNativeIdentityRole.HASH, fileHash),
                albumAudioBinding = liteBinding(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "0"),
            )
        }
    }

    @Test
    fun optionalFrozenFieldsRemainClosedAndRoleBound() {
        val identity = KugouLiteAudioSourceIdentity(
            fileHashBinding = liteBinding(KugouNativeIdentityRole.HASH, fileHash),
            rendition = KugouLiteAudioRendition.MAGIC_PIANO,
            albumId = 42L,
            albumAudioBinding = liteBinding(KugouNativeIdentityRole.ALBUM_AUDIO_ID, "77"),
            isFreePart = true,
        )
        val request = KugouLiteAudioSourceRequestFactory(
            namespace = OwnKugouLiteAudioNamespaceBinding(mid, "REGISTERED_PLACEHOLDER"),
            clockSeconds = { 1_760_000_000L },
        ).create(identity)

        assertEquals("magic_piano", request.url.queryParameter("quality"))
        assertEquals("42", request.url.queryParameter("album_id"))
        assertEquals("77", request.url.queryParameter("album_audio_id"))
        assertEquals("1", request.url.queryParameter("IsFreePart"))
        assertEquals("12bbb4e39eff267107e60f250564bfaf", request.url.queryParameter("signature"))
    }

    @Test
    fun namespaceBindingCannotSwitchToStandardOrUsePlaceholderDfid() {
        assertThrows(IllegalArgumentException::class.java) {
            OwnKugouLiteAudioNamespaceBinding(mid, "-")
        }
        val wrongNamespace = object : KugouLiteAudioNamespaceBinding {
            override val backend = KugouBackend.STANDARD
            override val mid = this@KugouLiteAudioSourceContractTest.mid
            override val dfid = this@KugouLiteAudioSourceContractTest.dfid
        }
        assertThrows(IllegalArgumentException::class.java) {
            KugouLiteAudioSourceRequestFactory(wrongNamespace)
        }
        assertTrue(OwnKugouLiteAudioNamespaceBinding(mid, dfid).backend == KugouBackend.LITE)
        for (badMid in listOf("", "123", "a".repeat(32), "1".repeat(43))) {
            assertThrows(IllegalArgumentException::class.java) {
                OwnKugouLiteAudioNamespaceBinding(badMid, dfid)
            }
        }
        for (badDfid in listOf("", " ", "-", "dfid\n")) {
            assertThrows(IllegalArgumentException::class.java) {
                OwnKugouLiteAudioNamespaceBinding(mid, badDfid)
            }
        }

        val mutableNamespace = object : KugouLiteAudioNamespaceBinding {
            override var backend = KugouBackend.LITE
            override var mid = this@KugouLiteAudioSourceContractTest.mid
            override var dfid = this@KugouLiteAudioSourceContractTest.dfid
        }
        val factory = KugouLiteAudioSourceRequestFactory(mutableNamespace) { 1_760_000_000L }
        mutableNamespace.backend = KugouBackend.STANDARD
        mutableNamespace.mid = "malformed-standard-context"
        mutableNamespace.dfid = "-"
        val request = factory.create(
            KugouLiteAudioSourceIdentity(liteBinding(KugouNativeIdentityRole.HASH, fileHash)),
        )
        assertEquals(mid, request.url.queryParameter("mid"))
        assertEquals(dfid, request.url.queryParameter("dfid"))
        assertEquals(mid, request.header("mid"))
        assertEquals(dfid, request.header("dfid"))
        assertEquals("b8946c1e907f48072444c070f8488298", request.url.queryParameter("key"))
        assertEquals("1d105bdeb6df7512a72e90ba6ce33c24", request.url.queryParameter("signature"))
    }

    private fun liteBinding(role: KugouNativeIdentityRole, value: String) = KugouRemoteBinding(
        provenance = KugouBackendProvenance.Known(KugouBackend.LITE),
        nativeIdentity = KugouNativeIdentity(role, value),
    )
}
