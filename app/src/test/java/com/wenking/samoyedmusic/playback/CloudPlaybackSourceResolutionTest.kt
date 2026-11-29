package com.wenking.samoyedmusic.playback

import android.os.Bundle
import com.wenking.samoyedmusic.core.model.*
import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import com.wenking.samoyedmusic.data.remote.kugou.auth.*
import com.wenking.samoyedmusic.feature.account.auth.*
import com.wenking.samoyedmusic.feature.cloud.provider.*
import java.util.Locale
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

internal fun cloudTestEntry(song: Song? = null): PlaybackQueueEntry = requireNotNull(CloudProviderItem(
    CloudMembershipId(AccountIdentity(AccountProvider.KUGOU, "17"), "membership-never-query"),
    song, "AB".repeat(16), null, "501", "601", null, null, "cloud file.mp3",
    providerTitle = "Cloud title", providerArtist = "Cloud artist", providerDurationMs = 1234,
).toCloudPlaybackQueueEntryOrNull())
internal fun cloudTestContext(generation: Long = 1, executor: AuthenticatedRequestExecutor = AuthenticatedRequestExecutor { AuthenticatedResponse(200, "") }) =
    AuthenticatedRequestContext(AccountIdentity(AccountProvider.KUGOU, "17"), SessionGeneration(generation), AccountProvider.KUGOU,
        AuthenticatedDeviceContext("mid", "uuid", "dfid", "device"), executor)

internal fun cloudCanonicalTestEntry(song: Song): PlaybackQueueEntry = cloudTestEntry(song)
    .copy(presentation = PlaybackPresentation.from(song))

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CloudPlaybackSessionTest {
    @Test fun canonicalCloudCannotDecodeDirectUriOrCatalogContext() {
        val entry = cloudTestEntry(FakeMusicData.songs.first())
        for (context in listOf("local", "remote")) {
            val bundle = PlaybackSessionBundleCodec.encodePlayQueue(listOf(PlaybackQueueSeed.from(entry)), 0)
            val seed = bundle.getParcelableArrayList("entries", Bundle::class.java)!!.single()
            seed.putString("context_type", context)
            seed.putString("context_value", "https://media.test/forbidden-durable")
            assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, bundle))
        }
        assertThrows(IllegalArgumentException::class.java) {
            entry.copy(sourceContext = PlaybackSourceContext.LocalMediaLocation("https://media.test/forbidden"))
        }
    }
    @Test fun blankCanonicalTitleRetainsIdentityAndCloudPresentationThroughCodec() {
        val song = FakeMusicData.songs.first().copy(title = "")
        val entry = cloudTestEntry(song)
        val bundle = PlaybackSessionBundleCodec.encodePlayQueue(listOf(PlaybackQueueSeed.from(entry)), 0)
        val command = PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, bundle) as? PlaybackDomainCommandPayload.PlayQueue
        assertNotNull(command)
        assertEquals(song, command!!.entries.single().song)
        assertEquals("Cloud title", command.entries.single().presentation.title)
    }
    @Test fun identitylessRoundTripPreservesAllDurableDomainsAndNoUrlAuthority() {
        val entry = cloudTestEntry()
        val snapshot = PlaybackEngineSnapshot(listOf(entry), 0, playbackMode = PlaybackMode.Sequential, phase = PlaybackPhase.Preparing, error = null)
        val bundle = PlaybackSessionBundleCodec.encodeSnapshot(snapshot)
        val decoded = requireNotNull(PlaybackSessionBundleCodec.decodeSnapshot(bundle))
        assertEquals(entry, decoded.queueEntries.single())
        assertEquals(6, PlaybackSessionContract.SCHEMA_VERSION)
        assertNull(decoded.queueEntries.single().song)
        val command = PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE,
            PlaybackSessionBundleCodec.encodePlayQueue(listOf(PlaybackQueueSeed.from(entry)), 0)) as PlaybackDomainCommandPayload.PlayQueue
        val serviceOccurrence = command.entries.single().newOccurrence()
        assertEquals(entry.sourceContext, serviceOccurrence.sourceContext)
        assertEquals(entry.presentation, serviceOccurrence.presentation)
        assertNotEquals(entry.occurrenceId, serviceOccurrence.occurrenceId)
        fun keys(b: Bundle): Set<String> = b.keySet().flatMap { key ->
            listOf(key) + when (val value = b.get(key)) { is Bundle -> keys(value); is ArrayList<*> -> value.filterIsInstance<Bundle>().flatMap(::keys); else -> emptyList() }
        }.toSet()
        assertTrue(keys(bundle).none { it in setOf("token", "cookie", "signature", "resolved_url", "authorization") })
        assertFalse(bundle.toString().contains("https://"))
    }
    @Test fun liteNamespaceRoundTripsAndUnknownNamespaceFailsClosed() {
        val base = cloudTestEntry()
        val context = base.sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution
        val liteEntry = base.copy(
            sourceContext = context.copy(
                membershipId = context.membershipId.copy(sessionNamespace = KugouSessionNamespace.LITE),
            ),
        )
        val encoded = PlaybackSessionBundleCodec.encodePlayQueue(listOf(PlaybackQueueSeed.from(liteEntry)), 0)
        val decoded = PlaybackSessionBundleCodec.decodeCommand(
            PlaybackSessionContract.PLAY_QUEUE,
            encoded,
        ) as PlaybackDomainCommandPayload.PlayQueue
        val decodedContext = decoded.entries.single().sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution
        assertEquals(KugouSessionNamespace.LITE, decodedContext.membershipId.sessionNamespace)

        encoded.getParcelableArrayList("entries", Bundle::class.java)!!.single()
            .putString("cloud_session_namespace", "future-backend")
        assertNull(PlaybackSessionBundleCodec.decodeCommand(PlaybackSessionContract.PLAY_QUEUE, encoded))
    }

    @Test fun canonicalSongRoundTripsWithoutCatalogAuthority() {
        val song = Song("kugou:song:601", null, "Canonical", "Artist", null, null, 987, AudioQuality.HiRes, PlaybackAccess.VipRequired)
        val entry = cloudTestEntry(song)
        val state = mergePlaybackControllerState(PlaybackStructuralSnapshot(listOf(entry), 0, entry.occurrenceId,
            resolvedPlaybackQuality = AudioQuality.HiRes, favoriteWriteMetadata = RemoteFavoriteWriteMetadata("ff", 1, 1, 1), qualitySwitchAvailable = true,
            playbackMode = PlaybackMode.Sequential, phase = PlaybackPhase.Ready, error = null), PlaybackControllerTiming(connected = true, isPlaying = true), emptyPlaybackControllerState())
        assertEquals(song, state.currentSong)
        assertNull(state.currentFavoriteWriteMetadata)
        assertFalse(state.qualityInfo!!.manualSwitchSupported)
        assertEquals(AudioQuality.Unknown, state.currentPlaybackQuality)
        assertTrue(state.isPlaying)
        assertEquals("Cloud title", state.currentPresentation!!.title)
    }
}

class KugouCloudPlaybackProtocolTest {
    @Test fun frozenRequestAndCloudKeyAreExactAndMembershipIsNotQueryKvId() {
        val context = cloudTestEntry().sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution
        val request = cloudPlaybackRequest(context.sourceRef)
        assertEquals("cloud-source-resolve", request.purpose.value)
        assertEquals("https://gateway.kugou.com/bsstrackercdngz/v2/query_musicclound_url", request.endpoint)
        assertEquals("GET", request.method)
        assertEquals(mapOf("hash" to "ab".repeat(16), "ssa_flag" to "is_fromtrack", "version" to "20102", "ssl" to "1", "album_audio_id" to "601",
            "pid" to "20026", "audio_id" to "501", "kv_id" to "2", "key" to signCloudKey("ab".repeat(16)), "bucket" to "musicclound", "name" to "cloud file.mp3", "with_res_tag" to "0"), request.query)
        val digest = java.security.MessageDigest.getInstance("MD5").digest(("musicclound" + "ab".repeat(16) + "20026" + "ebd1ac3134c880bda6a2194537843caa0162e2e7").toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        assertEquals(digest, request.query["key"])
        val empty = cloudPlaybackRequest(CloudPlaybackSourceRef("AB".repeat(16)))
        assertEquals("0", empty.query["audio_id"]); assertEquals("0", empty.query["album_audio_id"]); assertEquals("", empty.query["name"])
    }
    @Test fun standardPolicyPropagatesFinalDeviceAndSessionAndSignsSeparately() {
        val request = cloudPlaybackRequest((cloudTestEntry().sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution).sourceRef)
        val credential = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "17"), "fixture-token", credentialVersion = 1)
        val device = InstallDeviceIdentity("install", "seed", "final-mid", "final-uuid", "device", "final-dfid")
        val wire = KugouCloudPlaybackAuthenticatedPolicy { 123L }.prepare(request, credential, device).request
        val params = wire.url.queryParameterNames.associateWith { wire.url.queryParameter(it)!! }
        assertEquals(request.query, params.filterKeys { it in request.query })
        assertEquals(KUGOU_APP_ID, params["appid"]); assertEquals(KUGOU_CLIENT_VERSION, params["clientver"])
        assertEquals("123", params["clienttime"]); assertEquals("fixture-token", params["token"]); assertEquals("17", params["userid"])
        assertEquals("final-dfid", params["dfid"]); assertEquals("final-mid", params["mid"]); assertEquals("final-uuid", params["uuid"])
        assertEquals("1", params["ssl"])
        assertEquals(standardAndroidSignature(params - "signature"), params["signature"])
        assertEquals("b2b9e10df73b00e9d88a3e4143859c27", params["signature"])
        assertNotEquals(standardAndroidSignature((params - "signature") + ("ssl" to "0")), params["signature"])
        assertNull(wire.header("Authorization")); assertNull(wire.header("x-router")); assertNull(wire.body)
        assertTrue(productionAuthenticatedRequestPolicies()[request.purpose] is KugouCloudPlaybackAuthenticatedPolicy)
        for (bad in listOf(request.copy(endpoint = "https://evil.test/"), request.copy(query = request.query + ("ssl" to "0")), request.copy(query = request.query + ("kv_id" to "membership")), request.copy(query = request.query + ("token" to "injected")))) {
            assertThrows(UnacceptedAuthProviderWireException::class.java) { KugouCloudPlaybackAuthenticatedPolicy().prepare(bad, credential, device) }
        }
    }
    @Test fun safePrimaryAndBackupUrlShapesDoNotInventQualityOrFavorite() {
        for (body in listOf("""{"status":1,"data":{"url":"https://media.test/p"}}""", """{"status":1,"data":{"url":["http://media.test/p","https://media.test/p"],"backup_url":["https://media.test/b"]}}""",
            """{"status":1,"data":{"url":"http://media.test/unsafe","backupUrl":["https://media.test/p"]}}""")) {
            val result = parseCloudPlaybackResponse(body) as CloudPlaybackSourceResult.Success
            assertEquals("https://media.test/p", result.source.uri)
            assertNull(result.source.resolvedQuality); assertNull(result.source.favoriteWriteMetadata)
        }
    }
    @Test fun httpsBackupAndPublicStandardPortHttpAreAcceptedWithoutSchemeRewriting() {
        val backup = parseCloudPlaybackResponse("""{"status":1,"data":{"backup_url":["https://backup.test/cloud"]}}""") as CloudPlaybackSourceResult.Success
        assertEquals("https://backup.test/cloud", backup.source.uri)
        val publicHttp = parseCloudPlaybackResponse("""{"status":1,"data":{"url":"http://trackercdn.kugou.com/v5/url"}}""") as CloudPlaybackSourceResult.Success
        assertEquals("http://trackercdn.kugou.com/v5/url", publicHttp.source.uri)
    }
    @Test fun malformedInsecureAndMissingResponsesFailTruthfully() {
        for (body in listOf("""{"status":1,"data":{}}""", """{"status":1,"data":{"url":[]}}""", """{"status":1,"data":{"url":["", " ", null]}}"""))
            assertEquals(CloudPlaybackSourceFailure.SourceMissing, (parseCloudPlaybackResponse(body) as CloudPlaybackSourceResult.Failure).failure)
        for (body in listOf(
            "bad",
            "{}",
            """{"status":1,"data":{"url":"http://127.0.0.1/p"}}""",
            """{"status":1,"data":{"url":"http://localhost/p"}}""",
            """{"status":1,"data":{"url":"http://media.test:8080/p"}}""",
            """{"status":1,"data":{"url":"https://user:pass@media.test/p"}}""",
            """{"status":1,"data":{"url":"file:///p"}}""",
        ))
            assertEquals(CloudPlaybackSourceFailure.InvalidResponse, (parseCloudPlaybackResponse(body) as CloudPlaybackSourceResult.Failure).failure)
        assertEquals(CloudPlaybackSourceFailure.ProviderFailure(20010), (parseCloudPlaybackResponse("""{"status":0,"error_code":20010}""") as CloudPlaybackSourceResult.Failure).failure)
    }
    @Test fun publicStandardPortHttpCandidatesAreAcceptedWithoutDomainAllowlistPreservingQueryVerbatim() {
        val signedQuery = "Key=AbCdEf0123%2B%2F%3D&time=1764310000&k=deadbeef01234567&pid=20026&CaseParam=KeepExact_1"
        val publicHosts = listOf(
            "fsandroid.kugou.com",
            "webfs.cloud.kugou.com",
            "fs.youthandroid.kugou.com",
            "legacy-cos.cdn.example",
            "archive-oss.thirdparty.test",
        )
        for (host in publicHosts) {
            val mixedHost = host.mapIndexed { idx, ch ->
                if (idx % 2 == 0) ch.uppercaseChar() else ch
            }.joinToString("")
            for (candidateUrl in listOf(
                "http://$host/20261128/legacy.mp3?$signedQuery",
                "http://$host:80/20261128/legacy.mp3?$signedQuery",
                "http://${host.uppercase(Locale.ROOT)}/20261128/legacy.mp3?$signedQuery",
                "http://$mixedHost:80/20261128/legacy.mp3?$signedQuery",
            )) {
                for (payload in listOf(
                    cloudResponsePayload(url = candidateUrl),
                    cloudResponsePayload(urlList = listOf(candidateUrl)),
                    cloudResponsePayload(url = "", backupUrl = candidateUrl),
                    cloudResponsePayload(urlList = emptyList(), backupUrlList = listOf(candidateUrl)),
                    cloudResponsePayload(
                        urlList = listOf("http://localhost/skip.mp3", candidateUrl),
                        backupUrlList = listOf("http://127.0.0.1/skip.mp3"),
                    ),
                )) {
                    val result = parseCloudPlaybackResponse(payload) as CloudPlaybackSourceResult.Success
                    assertEquals("Exact URI must be preserved for $candidateUrl", candidateUrl, result.source.uri)
                    assertNull(result.source.resolvedQuality)
                    assertNull(result.source.favoriteWriteMetadata)
                }
            }
        }
    }
    @Test fun httpsCandidateTakesPriorityOverPublicHttpAcrossBackupShapes() {
        val publicHttp = "http://webfs.cloud.kugou.com/20261128/primary.mp3?Key=HttpSig%2B1"
        val validHttps = "https://cdn.example.test/20261128/backup.mp3?Key=HttpsSig%2B2"
        for (payload in listOf(
            cloudResponsePayload(url = publicHttp, backupUrl = validHttps),
            cloudResponsePayload(url = publicHttp, backupUrlList = listOf(validHttps)),
            cloudResponsePayload(urlList = listOf(publicHttp), backupUrlList = listOf(validHttps)),
            cloudResponsePayload(url = publicHttp, backupCamelUrl = validHttps),
            cloudResponsePayload(url = publicHttp, backupCamelUrlList = listOf(validHttps)),
            cloudResponsePayload(urlList = listOf(publicHttp, validHttps)),
        )) {
            val result = parseCloudPlaybackResponse(payload) as CloudPlaybackSourceResult.Success
            assertEquals(validHttps, result.source.uri)
            assertNull(result.source.resolvedQuality)
            assertNull(result.source.favoriteWriteMetadata)
        }
        val fallbackToHttp = parseCloudPlaybackResponse(
            cloudResponsePayload(
                url = publicHttp,
                backupUrlList = listOf("https://localhost/bad.mp3", "https://127.0.0.1/bad.mp3", "https://cdn.example.test:80/bad.mp3"),
            ),
        ) as CloudPlaybackSourceResult.Success
        assertEquals(publicHttp, fallbackToHttp.source.uri)
    }
    @Test fun disallowedHostsPortsUserinfoFragmentsAndControlCharsRemainInvalidResponse() {
        val rejectedCandidates = listOf(
            "http://cdn.example.test:8080/a.mp3",
            "http://cdn.example.test:443/a.mp3",
            "https://cdn.example.test:80/a.mp3",
            "https://cdn.example.test:8443/a.mp3",
            "http://localhost/a.mp3",
            "https://localhost/a.mp3",
            "http://localhost./a.mp3",
            "https://localhost./a.mp3",
            "https://sub.localhost/a.mp3",
            "http://sub.localhost./a.mp3",
            "http://127.0.0.1/a.mp3",
            "https://127.0.0.1/a.mp3",
            "http://[::1]/a.mp3",
            "https://[::1]/a.mp3",
            "http://service.local/a.mp3",
            "https://service.local/a.mp3",
            "http://service.internal/a.mp3",
            "http://service.internal./a.mp3",
            "https://service.internal/a.mp3",
            "http://bad.invalid/a.mp3",
            "http://user:pass@cdn.example.test/a.mp3",
            "http://user@cdn.example.test/a.mp3",
            "https://user:pass@cdn.example.test/a.mp3",
            "http://cdn.example.test/a.mp3#frag",
            "http://cdn.example.test/a.mp3#",
            "https://cdn.example.test/a.mp3#frag",
            " http://cdn.example.test/a.mp3",
            "http://cdn.example.test/a.mp3 ",
            "http://cdn.example.test/a\tb.mp3",
            "http://cdn.example.test/a\nb.mp3",
            "http://cdn.example.test/a\u0000b.mp3",
            "file:///sdcard/a.mp3",
            "ftp://cdn.example.test/a.mp3",
        )
        for (badUri in rejectedCandidates) {
            for (payload in listOf(
                cloudResponsePayload(url = badUri),
                cloudResponsePayload(urlList = listOf(badUri)),
                cloudResponsePayload(backupUrlList = listOf(badUri)),
            )) {
                val failure = parseCloudPlaybackResponse(payload) as CloudPlaybackSourceResult.Failure
                assertEquals("Expected InvalidResponse for [$badUri]", CloudPlaybackSourceFailure.InvalidResponse, failure.failure)
            }
        }
    }
    @Test fun standardAndLitePoliciesEnforceSslOne() {
        val ref = (cloudTestEntry().sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution).sourceRef
        val device = InstallDeviceIdentity("install", "seed", "final-mid", "final-uuid", "device", "final-dfid")

        val standardReq = cloudPlaybackRequest(ref)
        val standardCred = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "17"), "fixture-token", credentialVersion = 1)
        assertEquals("1", standardReq.query["ssl"])
        val standardWire = KugouCloudPlaybackAuthenticatedPolicy { 123L }.prepare(standardReq, standardCred, device).request
        assertEquals("1", standardWire.url.queryParameter("ssl"))
        for (bad in listOf(standardReq.copy(query = standardReq.query + ("ssl" to "0")), standardReq.copy(query = standardReq.query - "ssl"))) {
            assertThrows(UnacceptedAuthProviderWireException::class.java) { KugouCloudPlaybackAuthenticatedPolicy().prepare(bad, standardCred, device) }
        }

        val liteReq = liteCloudPlaybackRequest(ref)
        val liteCred = AccountCredentialEnvelope(AccountIdentity(AccountProvider.KUGOU, "17"), "fixture-token", protocolProfile = LITE_CREDENTIAL_PROFILE, credentialVersion = 1)
        assertEquals("1", liteReq.query["ssl"])
        val liteWire = KugouLiteCloudPlaybackAuthenticatedPolicy { 123L }.prepare(liteReq, liteCred, device).request
        assertEquals("1", liteWire.url.queryParameter("ssl"))
        for (bad in listOf(liteReq.copy(query = liteReq.query + ("ssl" to "0")), liteReq.copy(query = liteReq.query - "ssl"))) {
            assertThrows(IllegalArgumentException::class.java) { KugouLiteCloudPlaybackAuthenticatedPolicy().prepare(bad, liteCred, device) }
        }
    }
    private fun cloudResponsePayload(
        url: String? = null,
        urlList: List<String>? = null,
        backupUrl: String? = null,
        backupUrlList: List<String>? = null,
        backupCamelUrl: String? = null,
        backupCamelUrlList: List<String>? = null,
    ): String {
        val gson = com.google.gson.Gson()
        val data = linkedMapOf<String, Any?>()
        if (url != null) data["url"] = url
        if (urlList != null) data["url"] = urlList
        if (backupUrl != null) data["backup_url"] = backupUrl
        if (backupUrlList != null) data["backup_url"] = backupUrlList
        if (backupCamelUrl != null) data["backupUrl"] = backupCamelUrl
        if (backupCamelUrlList != null) data["backupUrl"] = backupCamelUrlList
        return gson.toJson(mapOf("status" to 1, "error_code" to 0, "data" to data))
    }
    @Test fun repositoryRechecksGenerationAndClassifiesHttpWithoutUnrelatedExpiry() = runBlocking {
        val source = cloudTestEntry().sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution
        var current = true
        val context = cloudTestContext(executor = AuthenticatedRequestExecutor { current = false; AuthenticatedResponse(200, """{"status":1,"data":{"url":"https://media.test/p"}}""") })
        assertEquals(CloudPlaybackSourceFailure.StaleSession, (KugouCloudPlaybackSourceRepository { current }.resolve(context, source) as CloudPlaybackSourceResult.Failure).failure)
        current = true
        val staleTransport = cloudTestContext(executor = AuthenticatedRequestExecutor { current = false; throw java.io.IOException("fixture") })
        assertEquals(CloudPlaybackSourceFailure.StaleSession, (KugouCloudPlaybackSourceRepository { current }.resolve(staleTransport, source) as CloudPlaybackSourceResult.Failure).failure)
        for ((response, expected) in listOf(
            AuthenticatedResponse(429, "") to CloudPlaybackSourceFailure.RateLimited,
            AuthenticatedResponse(
                599,
                "",
                failureCategory = AuthFailureDiagnosticCategory.CONNECTION,
                transportFailure = AuthFailure.Network,
            ) to CloudPlaybackSourceFailure.Network,
            AuthenticatedResponse(401, "") to CloudPlaybackSourceFailure.ProviderFailure(401),
        )) {
            val ctx = cloudTestContext(executor = AuthenticatedRequestExecutor { response })
            assertEquals(expected, (KugouCloudPlaybackSourceRepository { true }.resolve(ctx, source) as CloudPlaybackSourceResult.Failure).failure)
        }
    }
}

class CloudPlaybackSourceStateMachineTest {
    @Test fun cloudRoutesSeparatelyAndGenerationInvalidatesResolvedAuthority() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var context: AuthenticatedRequestContext? = cloudTestContext()
        val calls = mutableListOf<CompletableDeferred<CloudPlaybackSourceResult>>()
        val owner = CloudPlaybackSourceStateMachine(scope, CloudPlaybackSourceRepository { _, _ ->
            val pending = CompletableDeferred<CloudPlaybackSourceResult>(); calls += pending
            withContext(NonCancellable) { pending.await() }
        }, { context })
        var catalogCalls = 0
        val catalog = RemotePlaybackSourceStateMachine(scope, RemotePlaybackSourceRepository { catalogCalls++; RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing) })
        val entry = cloudTestEntry()
        assertTrue(entry.requiresDeferredSourceMaterialization()); assertTrue(entry.requiresPrivateMusicCloudResolution()); assertFalse(entry.requiresRemoteCatalogResolution())
        catalog.reconcile(listOf(entry), entry.occurrenceId); owner.reconcile(listOf(entry), entry.occurrenceId)
        assertEquals(0, catalogCalls); assertEquals(1, calls.size)
        val oldAttempt = owner.attemptIdFor(entry.occurrenceId)
        context = cloudTestContext(2); owner.onAuthChanged()
        assertEquals(2, calls.size)
        calls[0].complete(CloudPlaybackSourceResult.Success(RemotePlayableSource("https://media.test/stale", null))); yield()
        assertTrue(owner.stateFor(entry.occurrenceId) is CloudPlaybackSourceState.Resolving)
        calls[1].complete(CloudPlaybackSourceResult.Success(RemotePlayableSource("https://media.test/current", null))); yield()
        assertNotEquals(oldAttempt, owner.attemptIdFor(entry.occurrenceId))
        assertEquals("https://media.test/current", (owner.stateFor(entry.occurrenceId) as CloudPlaybackSourceState.Resolved).source.uri)
        context = null; owner.onAuthChanged()
        assertTrue(owner.stateFor(entry.occurrenceId) is CloudPlaybackSourceState.Failed)
        owner.release(); catalog.release(); scope.cancel()
    }
    @Test fun retiredOccurrenceAndReentryCannotReuseEphemeralUrl() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val calls = mutableListOf<CompletableDeferred<CloudPlaybackSourceResult>>()
        val owner = CloudPlaybackSourceStateMachine(scope, CloudPlaybackSourceRepository { _, _ ->
            CompletableDeferred<CloudPlaybackSourceResult>().also(calls::add).let { withContext(NonCancellable) { it.await() } }
        }, { cloudTestContext() })
        val entry = cloudTestEntry()
        owner.reconcile(listOf(entry), entry.occurrenceId)
        owner.reconcile(emptyList(), null)
        calls[0].complete(CloudPlaybackSourceResult.Success(RemotePlayableSource("https://media.test/stale", null))); yield()
        assertNull(owner.stateFor(entry.occurrenceId))
        owner.reconcile(listOf(entry), entry.occurrenceId)
        assertEquals(2, calls.size)
        calls[1].complete(CloudPlaybackSourceResult.Success(RemotePlayableSource("https://media.test/current", null))); yield()
        owner.reconcile(listOf(entry), null); owner.reconcile(listOf(entry), entry.occurrenceId)
        assertEquals(3, calls.size)
        owner.release(); scope.cancel()
    }
    @Test fun deferredRegistryAcceptsCloudAndFencesOldGenerationWithoutChangingIdentity() {
        val entry = cloudTestEntry()
        val registry = DeferredRemoteMediaSourceRegistry()
        registry.reconcile(listOf(entry))
        val received = mutableListOf<RemotePlayableSource>()
        val handle = object : DeferredRemoteMediaSourceHandle {
            override val occurrenceId = entry.occurrenceId
            override fun materialize(source: RemotePlayableSource): Boolean { received += source; return true }
            override fun invalidate() = Unit
        }
        registry.register(handle)
        val source = RemotePlayableSource("https://media.test/p", null)
        assertTrue(registry.materialize(entry.occurrenceId, source)); assertEquals(listOf(source), received)
        registry.resetGeneration(entry.occurrenceId, 2)
        assertFalse(registry.materialize(entry.occurrenceId, 0, source))
        val descriptor = (Media3PlaybackSourceAdapter().describe(entry) as MediaItemAdaptation.Available).descriptor
        assertEquals(entry.occurrenceId, descriptor.occurrenceId); assertEquals("Cloud title", descriptor.title); assertNull(descriptor.uri)
    }
}

class CloudPlaybackCoordinatorTest {
    @Test fun inactiveCloudUrlIsRetiredAcrossCloudAndCatalogTransitionsAndLogout() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var context: AuthenticatedRequestContext? = cloudTestContext()
        var calls = 0
        val cloud = CloudPlaybackSourceStateMachine(scope, CloudPlaybackSourceRepository { _, _ ->
            calls++
            CloudPlaybackSourceResult.Success(RemotePlayableSource("https://media.test/ephemeral-$calls", null))
        }, { context })
        val registry = DeferredRemoteMediaSourceRegistry()
        val coordinator = ServicePlaybackCoordinator(CloudRecordingEngine(), remoteMaterializationRegistry = registry, cloudSourceStateMachine = cloud)
        val catalog = PlaybackQueueEntry(song = FakeMusicData.songs.first(), source = PlaybackQueueSource.RemoteCatalog)
        coordinator.replaceQueue(listOf(cloudTestEntry(), cloudTestEntry(), catalog), 0, true)
        val ids = coordinator.snapshot.queueEntries.map { it.occurrenceId }
        val oldGeneration = registry.generationFor(ids[0])!!
        assertEquals(1, registry.acceptedDeliveryCount())
        coordinator.playOccurrence(ids[1])
        assertFalse(registry.materialize(ids[0], oldGeneration, RemotePlayableSource("https://media.test/ephemeral-1", null)))
        assertEquals(1, registry.acceptedDeliveryCount())
        val secondGeneration = registry.generationFor(ids[1])!!
        coordinator.playOccurrence(ids[2])
        assertEquals(0, registry.acceptedDeliveryCount())
        context = null; cloud.onAuthChanged()
        val received = mutableListOf<RemotePlayableSource>()
        registry.register(object : DeferredRemoteMediaSourceHandle {
            override val occurrenceId = ids[1]
            override val generation = secondGeneration
            override fun materialize(source: RemotePlayableSource): Boolean { received += source; return true }
            override fun invalidate() = Unit
        })
        assertTrue(received.isEmpty())
        context = cloudTestContext(2); cloud.onAuthChanged()
        coordinator.playOccurrence(ids[0])
        assertEquals(3, calls)
        coordinator.release(); cloud.release(); scope.cancel()
    }
    @Test fun repositoryClassifiesTransportAndAccountMismatchWithoutDispatchingWrongAccount() = runBlocking {
        val source = cloudTestEntry().sourceContext as PlaybackSourceContext.PrivateMusicCloudResolution
        for ((exception, expected) in listOf(java.net.SocketTimeoutException() to CloudPlaybackSourceFailure.Timeout,
            java.io.IOException() to CloudPlaybackSourceFailure.Network)) {
            val context = cloudTestContext(executor = AuthenticatedRequestExecutor { throw exception })
            assertEquals(expected, (KugouCloudPlaybackSourceRepository { true }.resolve(context, source) as CloudPlaybackSourceResult.Failure).failure)
        }
        var dispatched = false
        val other = cloudTestContext(executor = AuthenticatedRequestExecutor { dispatched = true; AuthenticatedResponse(200, "") })
            .copy(accountIdentity = AccountIdentity(AccountProvider.KUGOU, "another-account"))
        assertEquals(CloudPlaybackSourceFailure.AuthRequired, (KugouCloudPlaybackSourceRepository { true }.resolve(other, source) as CloudPlaybackSourceResult.Failure).failure)
        assertFalse(dispatched)
    }
    @Test fun cloudResolvesViaSingleCoordinatorAndGenerationRetiresMediaSource() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var context: AuthenticatedRequestContext? = cloudTestContext()
        val cloudCalls = mutableListOf<CompletableDeferred<CloudPlaybackSourceResult>>()
        var catalogCalls = 0
        val cloud = CloudPlaybackSourceStateMachine(scope, CloudPlaybackSourceRepository { _, _ ->
            CompletableDeferred<CloudPlaybackSourceResult>().also(cloudCalls::add).await()
        }, { context })
        val catalog = RemotePlaybackSourceStateMachine(scope, RemotePlaybackSourceRepository { catalogCalls++; RemotePlaybackSourceResult.Failure(RemotePlaybackSourceFailure.SourceMissing) })
        val engine = CloudRecordingEngine()
        val registry = DeferredRemoteMediaSourceRegistry()
        val coordinator = ServicePlaybackCoordinator(engine, remoteSourceStateMachine = catalog, remoteMaterializationRegistry = registry, cloudSourceStateMachine = cloud)
        assertTrue(coordinator.replaceQueue(listOf(cloudTestEntry()), 0, true))
        val occurrence = coordinator.snapshot.currentOccurrence!!
        val id = occurrence.occurrenceId
        val accepted = mutableListOf<RemotePlayableSource>()
        var retired = false
        val handle = object : DeferredRemoteMediaSourceHandle {
            override val occurrenceId = id
            override val generation = registry.generationFor(id)!!
            override fun materialize(source: RemotePlayableSource): Boolean { accepted += source; return true }
            override fun invalidate() { retired = true }
        }
        registry.register(handle)
        cloudCalls[0].complete(CloudPlaybackSourceResult.Success(RemotePlayableSource("https://media.test/accepted", AudioQuality.HiRes,
            RemoteFavoriteWriteMetadata("not-authority", 1, 1, 1)))); yield()
        assertEquals(1, cloudCalls.size); assertEquals(0, catalogCalls)
        assertEquals(id.value, engine.currentMediaId)
        assertEquals(PlaybackQueueSource.PrivateMusicCloud, coordinator.snapshot.currentOccurrence!!.source)
        assertNull(coordinator.snapshot.favoriteWriteMetadata); assertNull(coordinator.snapshot.resolvedPlaybackQuality)
        assertFalse(coordinator.snapshot.qualitySwitchAvailable); assertFalse(coordinator.requestPlaybackQuality(id, AudioQuality.HiRes))
        assertEquals("https://media.test/accepted", accepted.last().uri); assertNull(accepted.last().favoriteWriteMetadata)
        context = cloudTestContext(2); cloud.onAuthChanged()
        assertTrue(retired); assertEquals(2, cloudCalls.size)
        assertEquals(id.value, engine.currentMediaId)
        assertEquals(PlaybackPhase.Preparing, coordinator.snapshot.phase)
        assertFalse(registry.materialize(id, handle.generation, accepted.last()))
        context = null; cloud.onAuthChanged()
        assertEquals(PlaybackPhase.Error, coordinator.snapshot.phase)
        assertFalse(coordinator.snapshot.isPlaying)
        coordinator.release(); cloud.release(); catalog.release(); scope.cancel()
    }
    @Test fun facadeAndMiniPlayerPresentIdentitylessCloudWithoutCanonicalSong() {
        val entry = cloudTestEntry()
        val state = mergePlaybackControllerState(PlaybackStructuralSnapshot(listOf(entry), 0, entry.occurrenceId,
            playbackMode = PlaybackMode.Sequential, phase = PlaybackPhase.Ready, error = null),
            PlaybackControllerTiming(connected = true, isPlaying = true), emptyPlaybackControllerState())
        assertNull(state.currentSong); assertTrue(state.isPlaying)
        assertEquals(1234L, state.durationMs)
        val presentation = com.wenking.samoyedmusic.feature.player.miniPlayerPresentation(state)
        assertTrue(presentation.hasCurrentSong); assertEquals("Cloud title", presentation.title)
        assertTrue(presentation.controls.playPause)
    }

    @Test fun failedGenericMutationRestoresCloudDeferredGenerationAndKeepsStaleHandlesFenced() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val source = RemotePlayableSource("https://media.test/cloud-rollback", null)
        val cloud = CloudPlaybackSourceStateMachine(
            scope,
            CloudPlaybackSourceRepository { _, _ -> CloudPlaybackSourceResult.Success(source) },
            { cloudTestContext() },
        )
        val registry = DeferredRemoteMediaSourceRegistry()
        val engine = CloudRecordingEngine()
        val coordinator = ServicePlaybackCoordinator(
            engine,
            remoteMaterializationRegistry = registry,
            cloudSourceStateMachine = cloud,
        )

        try {
            assertTrue(coordinator.replaceQueue(listOf(cloudTestEntry()), 0, true))
            yield()
            val occurrence = requireNotNull(coordinator.snapshot.currentOccurrence)
            val id = occurrence.occurrenceId
            val generation = requireNotNull(registry.generationFor(id))
            assertTrue(generation > 0L)
            assertEquals(generation, engine.descriptors.single().deferredGeneration)

            engine.failNextSetQueueAfterMutation = true
            assertFalse(coordinator.replaceQueue(listOf(cloudTestEntry()), 0, true))

            assertEquals(occurrence, coordinator.snapshot.currentOccurrence)
            assertEquals(generation, registry.generationFor(id))
            assertEquals(generation, engine.descriptors.single().deferredGeneration)

            val delivered = mutableListOf<RemotePlayableSource>()
            var currentInvalidated = false
            registry.register(object : DeferredRemoteMediaSourceHandle {
                override val occurrenceId = id
                override val generation = generation
                override fun materialize(source: RemotePlayableSource): Boolean { delivered += source; return true }
                override fun invalidate() { currentInvalidated = true }
            })
            assertFalse(currentInvalidated)
            assertEquals(listOf(source), delivered)

            var staleInvalidated = false
            var staleMaterialized = false
            registry.register(object : DeferredRemoteMediaSourceHandle {
                override val occurrenceId = id
                override val generation = 0L
                override fun materialize(source: RemotePlayableSource): Boolean { staleMaterialized = true; return true }
                override fun invalidate() { staleInvalidated = true }
            })
            assertTrue(staleInvalidated)
            assertFalse(staleMaterialized)
        } finally {
            coordinator.release()
            cloud.release()
            scope.cancel()
        }
    }
}

class CloudPlaybackActionTest {
    @Test fun cloudRowPlayNextPreservesMembershipAndCreatesANewOccurrence() {
        val song = FakeMusicData.songs.first()
        val entry = cloudTestEntry(song)
        val player = FakePlayerController(listOf(song))
        val request = com.wenking.samoyedmusic.feature.cloud.cloudSongActionRequest(song, playbackEntry = entry)
        assertTrue(request.capabilities.canPlayNext)
        com.wenking.samoyedmusic.enqueueSongActionNext(player, request)
        val queued = player.state.queueEntries[1]
        assertEquals(entry.sourceContext, queued.sourceContext)
        assertNotEquals(entry.occurrenceId, queued.occurrenceId)
        assertEquals(PlaybackQueueSource.PrivateMusicCloud, queued.source)
        assertEquals(AudioQuality.Unknown, run { player.playNext(); player.state.currentPlaybackQuality })
    }
    @Test fun playerMoreRetainsCloudIdentityAndMissingIdentityDisablesPlayNext() {
        val song = FakeMusicData.songs.first()
        val player = FakePlayerController(emptyList())
        player.playQueueEntries(listOf(cloudTestEntry(song)), 0)
        val request = requireNotNull(com.wenking.samoyedmusic.resolvePlayerMoreRequest(player.state,
            com.wenking.samoyedmusic.feature.localmusic.Stage1DownloadLibraryState(emptyList()), emptyList(),
            com.wenking.samoyedmusic.feature.songaction.SongOverflowAnchor(0, 0, 1, 1)))
        assertEquals(player.state.currentOccurrence, request.playbackEntry)
        com.wenking.samoyedmusic.enqueueSongActionNext(player, request)
        assertEquals(player.state.currentOccurrence!!.sourceContext, player.state.queueEntries[1].sourceContext)
        val legacy = com.wenking.samoyedmusic.feature.cloud.cloudSongActionRequest(song)
        assertFalse(legacy.capabilities.canPlayNext)
    }
}

private class CloudRecordingEngine : PlaybackEngine {
    private val items = mutableListOf<MediaItemDescriptor>()
    val descriptors: List<MediaItemDescriptor> get() = items.toList()
    var failNextSetQueueAfterMutation = false
    private var index = -1
    private var playing = false
    private var observer: (() -> Unit)? = null
    override val currentMediaItemIndex get() = index
    override val currentMediaId get() = items.getOrNull(index)?.occurrenceId?.value
    override val isPlaying get() = playing
    override val positionMs = 0L
    override val durationMs = 0L
    override val bufferedPositionMs = 0L
    override val phase get() = if (items.isEmpty()) PlaybackPhase.Idle else PlaybackPhase.Ready
    override val error: PlaybackError.EngineFailure? = null
    override fun setObserver(observer: (() -> Unit)?) { this.observer = observer }
    override fun preflightItems(items: List<MediaItemDescriptor>) = Unit
    override fun setQueue(items: List<MediaItemDescriptor>, startIndex: Int) {
        this.items.clear(); this.items.addAll(items); index = startIndex; observer?.invoke()
        if (failNextSetQueueAfterMutation) {
            failNextSetQueueAfterMutation = false
            error("synthetic setQueue failure")
        }
    }
    override fun addItems(index: Int, items: List<MediaItemDescriptor>) { this.items.addAll(index, items); observer?.invoke() }
    override fun removeItem(index: Int) { items.removeAt(index); observer?.invoke() }
    override fun replaceItem(index: Int, item: MediaItemDescriptor) { items[index] = item; observer?.invoke() }
    override fun clearItems() { items.clear(); index = -1; observer?.invoke() }
    override fun applyTimelinePolicy(policy: Media3TimelinePolicy) = Unit
    override fun prepare(playWhenReady: Boolean) { playing = playWhenReady; observer?.invoke() }
    override fun seekToItem(index: Int, playWhenReady: Boolean) { this.index = index; playing = playWhenReady; observer?.invoke() }
}
