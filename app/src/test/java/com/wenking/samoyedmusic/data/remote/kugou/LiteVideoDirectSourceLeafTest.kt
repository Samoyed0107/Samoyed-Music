package com.wenking.samoyedmusic.data.remote.kugou

import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LiteVideoDirectSourceLeafTest {
    private val ctx = LiteVideoDeviceContext(
        LiteVideoBackend.LITE, LiteVideoContextKind.SYNTHETIC_OFFLINE_TEST,
        LiteVideoLeafPolicy.OFFLINE_ONLY, "SYNTH_LITE_MID_R3_001", "SYNTH_LITE_DFID_R3_001",
    )
    private val hash = "0123456789ABCDEF0123456789ABCDEF"
    private val leaf = LiteVideoDirectSourceLeaf { 1790000000L }
    private val rendition get() = LiteVideoQualifiedHash.Rendition(
        LiteVideoBackend.LITE, hash, LiteVideoLeafPolicy.OFFLINE_ONLY, LiteVideoLeafPolicy.ROLE_PROOF)
    private val privilegeHash get() = LiteVideoQualifiedHash.Privilege(
        LiteVideoBackend.LITE, hash, LiteVideoLeafPolicy.OFFLINE_ONLY, LiteVideoLeafPolicy.ROLE_PROOF)

    private fun body(request: okhttp3.Request): String = Buffer().also {
        request.body!!.writeTo(it)
    }.readUtf8()

    @Test fun sourceMatchesR3GreenActualAxiosFixture() {
        val artifact = leaf.source(ctx, rendition)
        val req = artifact.request
        assertFalse(artifact.providerDispatchAllowed)
        assertEquals("GET", req.method)
        assertEquals("/v2/interface/index", req.url.encodedPath)
        assertEquals("trackermv.kugou.com", req.header("x-router"))
        assertEquals(ctx.mid, req.header("mid"))
        assertEquals(ctx.dfid, req.header("dfid"))
        assertEquals(ctx.mid, req.url.queryParameter("mid"))
        assertEquals(ctx.dfid, req.url.queryParameter("dfid"))
        assertEquals("d42b4ee07c1db57491caa5579156ab07", req.url.queryParameter("key"))
        assertEquals("a48bf2ae7c6b15b8807280c75e0cf04e", req.url.queryParameter("signature"))
        assertEquals("dfid=SYNTH_LITE_DFID_R3_001&mid=SYNTH_LITE_MID_R3_001&uuid=-&appid=3116&clientver=11440&clienttime=1790000000&backupdomain=1&cmd=123&ext=mp4&ismp3=0&hash=$hash&pid=1&type=1&key=d42b4ee07c1db57491caa5579156ab07&signature=a48bf2ae7c6b15b8807280c75e0cf04e", req.url.encodedQuery)
        assertEquals(null, req.body)
    }

    @Test fun detailMatchesR3GreenBodyAndSignature() {
        val id = LiteSearchMvId.fromNumber(117613, LiteVideoBackend.LITE,
            LiteVideoLeafPolicy.SEARCH_ID_PROOF)
        val artifact = leaf.detail(ctx, id)
        val req = artifact.request
        assertFalse(artifact.providerDispatchAllowed)
        assertEquals("POST", req.method)
        assertEquals("/v1/video", req.url.encodedPath)
        assertEquals("kmr.service.kugou.com", req.header("x-router"))
        assertEquals(setOf("signature"), req.url.queryParameterNames)
        assertEquals("2fa934f40f5927eb38a0cd5c6a55e668", req.url.queryParameter("signature"))
        val body = body(req)
        assertEquals(263, body.toByteArray(Charsets.UTF_8).size)
        assertEquals("""{"appid":3116,"clientver":11440,"clienttime":1790000000,"mid":"SYNTH_LITE_MID_R3_001","uuid":"571bae368de93f8af4c777c4d04a0fb4","dfid":"SYNTH_LITE_DFID_R3_001","token":"","key":"004ed371acc795ba6c79491c5a45b874","show_resolution":1,"data":[{"video_id":"117613"}]}""", body)
        assertEquals(null, req.header("clienttime"))
    }

    @Test fun privilegeMatchesR3GreenBodyAndSignature() {
        val artifact = leaf.privilege(ctx, privilegeHash)
        val req = artifact.request
        assertFalse(artifact.providerDispatchAllowed)
        assertEquals("POST", req.method)
        assertEquals("/v1/get_video_privilege", req.url.encodedPath)
        assertEquals("media.store.kugou.com", req.header("x-router"))
        assertEquals("f2efae750c2d0ce1ff1caac9248745ca", req.url.queryParameter("signature"))
        val body = body(req)
        assertEquals(230, body.toByteArray(Charsets.UTF_8).size)
        assertEquals("""{"appid":3116,"area_code":1,"behavior":"play","clientver":11440,"dfid":"SYNTH_LITE_DFID_R3_001","mid":"SYNTH_LITE_MID_R3_001","resource":[{"hash":"$hash","id":0,"name":""}],"token":"","userid":0,"vip":0}""", body)
    }

    @Test fun wrongBackendAndUnqualifiedInputsRejectBeforeRequest() {
        assertThrows(IllegalArgumentException::class.java) {
            LiteVideoDeviceContext(LiteVideoBackend.STANDARD, LiteVideoContextKind.SYNTHETIC_OFFLINE_TEST,
                LiteVideoLeafPolicy.OFFLINE_ONLY, ctx.mid, ctx.dfid)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LiteVideoDeviceContext(LiteVideoBackend.LITE, LiteVideoContextKind.REGISTERED_UNPROVEN,
                LiteVideoLeafPolicy.OFFLINE_ONLY, ctx.mid, ctx.dfid)
        }
        for (bad in listOf("0", "01", "-1", "1,2", "1.0", "9007199254740992", "", " 117613")) {
            assertThrows(IllegalArgumentException::class.java) {
                LiteSearchMvId(LiteVideoBackend.LITE, LiteVideoLeafPolicy.SEARCH_ID_PROOF, bad)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            LiteVideoQualifiedHash.Rendition(LiteVideoBackend.STANDARD, hash,
                LiteVideoLeafPolicy.OFFLINE_ONLY, LiteVideoLeafPolicy.ROLE_PROOF)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LiteVideoQualifiedHash.Rendition(LiteVideoBackend.LITE, hash,
                "SEARCH_METADATA_ONLY", LiteVideoLeafPolicy.ROLE_PROOF)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LiteVideoQualifiedHash.Privilege(LiteVideoBackend.LITE, "bad hash",
                LiteVideoLeafPolicy.OFFLINE_ONLY, LiteVideoLeafPolicy.ROLE_PROOF)
        }
        assertEquals(hash, LiteSearchMvHash(LiteVideoBackend.LITE, hash).value)
    }

    @Test fun anonymous529ForegroundUsesPhaseSpecificOriginalIdentitySemantics() {
        val anonymous = LiteVideoDeviceContext(
            LiteVideoBackend.LITE,
            LiteVideoContextKind.ANONYMOUS_LITE_529,
            LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            "12345678901234567890123456789012",
            "-",
        )
        val id = LiteSearchMvId.fromNumber(
            117613,
            LiteVideoBackend.LITE,
            LiteVideoLeafPolicy.REAL_SEARCH_ID_PROOF,
        )
        val searchHash = LiteSearchMvHash(
            LiteVideoBackend.LITE,
            "3B1F32C55F9774501794213C09168A18",
        )
        val qualified = LiteVideoQualifiedHash.Rendition(
            LiteVideoBackend.LITE,
            hash,
            LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            LiteVideoHashQualification.PROVIDER_DETAIL_RENDITION,
        )
        val privileged = LiteVideoQualifiedHash.Privilege(
            LiteVideoBackend.LITE,
            hash,
            LiteVideoEndpointProfile.ACCEPTED_LITE_529_FOREGROUND,
            LiteVideoHashQualification.PROVIDER_DETAIL_RENDITION,
        )

        val detail = leaf.detail(anonymous, id, searchHash).request
        assertEquals("http", detail.url.scheme)
        assertEquals("kmr.service.kugou.com", detail.url.host)
        assertEquals("/v1/video", detail.url.encodedPath)
        assertTrue(detail.url.queryParameterNames.isEmpty())
        assertEquals(null, detail.header("x-router"))
        assertEquals(null, detail.header("mid"))
        assertEquals(null, detail.header("dfid"))
        val detailBody = body(detail)
        assertTrue(detailBody.contains("\"mid\":\"${anonymous.mid}\""))
        assertTrue(detailBody.contains("\"dfid\":\"-\""))
        assertTrue(detailBody.contains("\"video_id\":117613"))
        assertTrue(detailBody.contains("\"video_hash\":\"${searchHash.value}\""))
        assertTrue(detailBody.contains("\"filename\":\"\""))
        assertFalse(detailBody.contains("\"uuid\""))
        assertFalse(detailBody.contains("\"token\""))
        assertFalse(detailBody.contains("show_resolution"))

        val privilege = leaf.privilege(anonymous, privileged, id).request
        assertEquals("https", privilege.url.scheme)
        assertEquals("gateway.kugou.com", privilege.url.host)
        assertEquals("/goodsmstore/v1/get_video_privilege", privilege.url.encodedPath)
        assertTrue(privilege.url.queryParameterNames.isEmpty())
        assertEquals(null, privilege.header("x-router"))
        assertEquals("application/x-www-form-urlencoded; charset=UTF-8", privilege.body?.contentType().toString())
        val privilegeBody = body(privilege)
        assertTrue(privilegeBody.contains("\"userid\":0"))
        assertTrue(privilegeBody.contains("\"token\":\"\""))
        assertTrue(privilegeBody.contains("\"vip\":0"))
        assertTrue(privilegeBody.contains("\"need_audio_info\":1"))
        assertTrue(privilegeBody.contains("\"id\":117613"))
        assertFalse(privilegeBody.contains("\"mid\""))
        assertFalse(privilegeBody.contains("\"dfid\""))

        val source = leaf.source(anonymous, qualified).request
        assertEquals("http", source.url.scheme)
        assertEquals("trackermv.kugou.com", source.url.host)
        assertEquals("/interface/index", source.url.encodedPath)
        assertEquals("104", source.url.queryParameter("cmd"))
        assertEquals("2", source.url.queryParameter("pid"))
        assertEquals("0", source.url.queryParameter("jump"))
        assertEquals(hash, source.url.queryParameter("hash"))
        assertEquals(LiteVideoLeafPolicy.md5(hash + "kugoumvcloud"), source.url.queryParameter("key"))
        assertEquals(null, source.url.queryParameter("mid"))
        assertEquals(null, source.url.queryParameter("dfid"))
        assertEquals(null, source.url.queryParameter("userid"))
        assertEquals(null, source.url.queryParameter("token"))
        assertEquals(null, source.url.queryParameter("signature"))
        assertEquals(null, source.header("x-router"))
        assertEquals(null, source.header("mid"))
        assertEquals(null, source.header("dfid"))
    }

    @Test fun twoCallerContextsNeverLeakIntoEachOthersSourceSignatures() {
        val other = ctx.copy(mid = "SYNTH_LITE_MID_R3_002", dfid = "SYNTH_LITE_DFID_R3_002")
        val a = leaf.source(ctx, rendition).request
        val b = leaf.source(other, rendition).request
        assertEquals(ctx.mid, a.url.queryParameter("mid"))
        assertEquals(other.mid, b.url.queryParameter("mid"))
        assertFalse(a.url.queryParameter("key") == b.url.queryParameter("key"))
        assertFalse(a.url.queryParameter("signature") == b.url.queryParameter("signature"))
    }
}
