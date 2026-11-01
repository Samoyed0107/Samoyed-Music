package com.wenking.samoyedmusic.feature.cloud.provider

import com.google.gson.JsonParser
import com.wenking.samoyedmusic.core.remote.KugouBackend
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.KugouSessionNamespace
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import com.wenking.samoyedmusic.feature.cloud.provider.remote.BackendCloudCapacityRepository
import com.wenking.samoyedmusic.feature.cloud.provider.remote.CLOUD_CAPACITY_PURPOSE
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudCapacityProviderTest {
    @Test
    fun standardCapacity_usesGetVersionAndMembershipSelectedTypeSizeBytes() = runBlocking {
        val requests = mutableListOf<AuthenticatedRequest>()
        val context = context(KugouSessionNamespace.STANDARD, requests) {
            response(
                """{"list_ver":8,"list_count":3,"used_size":1073741824,"max_size":10737418240,"availble_size":9663676416,"user_type":2,"type_size":{"type_0":2147483648,"type_1":10737418240,"type_2":53687091200,"type_5":1099511627776}}""",
            )
        }

        val result = BackendCloudCapacityRepository().load(context, providerListVersion = 7)

        val snapshot = (result as CloudCapacityResult.Success).snapshot
        assertEquals(1_073_741_824L, snapshot.usedBytes)
        assertEquals(53_687_091_200L, snapshot.totalBytes)
        assertEquals(52_613_349_376L, snapshot.availableBytes)
        assertEquals(8L, snapshot.providerListVersion)
        val request = requests.single()
        assertEquals(KugouBackend.STANDARD, request.backend)
        assertEquals(CLOUD_CAPACITY_PURPOSE, request.purpose)
        assertEquals("https://mcloudservice.kugou.com/v1/get_version", request.endpoint)
        val body = JsonParser.parseString(requireNotNull(request.body)).asJsonObject
        assertEquals(7, body["list_ver"].asInt)
        assertEquals(2, body["get_vip_type"].asInt)
    }

    @Test
    fun standardCapacity_knownUserTypesMapToExactProviderQuota() = runBlocking {
        val expected = mapOf(
            0 to 2_147_483_648L,
            1 to 10_737_418_240L,
            2 to 53_687_091_200L,
            5 to 1_099_511_627_776L,
        )

        expected.forEach { (userType, totalBytes) ->
            val context = context(KugouSessionNamespace.STANDARD, mutableListOf()) {
                response(
                    """{"used_size":1024,"user_type":$userType,"type_size":{"type_0":2147483648,"type_1":10737418240,"type_2":53687091200,"type_5":1099511627776}}""",
                )
            }

            val snapshot = (BackendCloudCapacityRepository().load(context, 0) as CloudCapacityResult.Success).snapshot
            assertEquals("user_type=$userType", 1024L, snapshot.usedBytes)
            assertEquals("user_type=$userType", totalBytes, snapshot.totalBytes)
        }
    }

    @Test
    fun standardCapacity_unknownMissingOrInvalidUserTypeKeepsOnlyTrustedUsedBytes() = runBlocking {
        val payloads = listOf(
            """{"used_size":1024,"user_type":99,"type_size":{"type_0":2147483648,"type_1":10737418240}}""",
            """{"used_size":1024,"type_size":{"type_0":2147483648}}""",
            """{"used_size":1024,"user_type":-1,"type_size":{"type_0":2147483648}}""",
            """{"used_size":1024,"user_type":2147483648,"type_size":{"type_0":2147483648}}""",
            """{"used_size":1024,"user_type":"0","type_size":{"type_0":2147483648}}""",
        )

        payloads.forEach { payload ->
            val context = context(KugouSessionNamespace.STANDARD, mutableListOf()) {
                response(payload)
            }

            val snapshot = (BackendCloudCapacityRepository().load(context, 0) as CloudCapacityResult.Success).snapshot
            assertEquals(1024L, snapshot.usedBytes)
            assertNull(snapshot.totalBytes)
            assertNull(snapshot.availableBytes)
            assertNull(snapshot.usageFraction)
        }
    }

    @Test
    fun liteCapacity_usesProviderMaxSizeAsByteQuota() = runBlocking {
        val requests = mutableListOf<AuthenticatedRequest>()
        val context = context(KugouSessionNamespace.LITE, requests) {
            response(
                """{"list_ver":4,"used_size":1610612736,"max_size":10737418240,"availble_size":9126805504}""",
            )
        }

        val result = BackendCloudCapacityRepository().load(context, providerListVersion = 3)

        val snapshot = (result as CloudCapacityResult.Success).snapshot
        assertEquals(1_610_612_736L, snapshot.usedBytes)
        assertEquals(10_737_418_240L, snapshot.totalBytes)
        assertEquals(9_126_805_504L, snapshot.availableBytes)
        val request = requests.single()
        assertEquals(KugouBackend.LITE, request.backend)
        assertEquals(CLOUD_CAPACITY_PURPOSE, request.purpose)
        val body = JsonParser.parseString(requireNotNull(request.body)).asJsonObject
        assertEquals(setOf("list_ver"), body.keySet())
        assertEquals(3, body["list_ver"].asInt)
    }

    @Test
    fun usedOnlyResponse_isPartialAndDoesNotInventTotalOrProgress() = runBlocking {
        val context = context(KugouSessionNamespace.LITE, mutableListOf()) {
            response("""{"list_ver":1,"used_size":4096}""")
        }

        val snapshot = (BackendCloudCapacityRepository().load(context, 0) as CloudCapacityResult.Success).snapshot

        assertEquals(4096L, snapshot.usedBytes)
        assertNull(snapshot.totalBytes)
        assertNull(snapshot.availableBytes)
        assertNull(snapshot.usageFraction)
    }

    @Test
    fun missingCapacityFields_isUnavailableWithoutBreakingCloudRead() = runBlocking {
        val context = context(KugouSessionNamespace.LITE, mutableListOf()) {
            response("""{"list_ver":9,"list_count":2}""")
        }

        assertTrue(BackendCloudCapacityRepository().load(context, 9) is CloudCapacityResult.Unavailable)
    }

    @Test
    fun invalidNegativeOrOverflowCapacity_isRejected() = runBlocking {
        val negative = context(KugouSessionNamespace.LITE, mutableListOf()) {
            response("""{"used_size":-2,"max_size":1024}""")
        }
        val overflow = context(KugouSessionNamespace.LITE, mutableListOf()) {
            response("""{"used_size":9223372036854775808,"max_size":1024}""")
        }

        assertEquals(
            CloudCapacityFailure.InvalidResponse,
            (BackendCloudCapacityRepository().load(negative, 0) as CloudCapacityResult.Failure).failure,
        )
        assertEquals(
            CloudCapacityFailure.InvalidResponse,
            (BackendCloudCapacityRepository().load(overflow, 0) as CloudCapacityResult.Failure).failure,
        )
    }

    @Test
    fun staleGenerationResponse_isMappedAsStaleCapacity() = runBlocking {
        val context = AuthenticatedRequestContext(
            accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
            sessionGeneration = SessionGeneration(9, KugouSessionNamespace.LITE),
            provider = AccountProvider.KUGOU,
            deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
            executor = AuthenticatedRequestExecutor { AuthenticatedResponse(409, "stale") },
            sessionNamespace = KugouSessionNamespace.LITE,
        )

        assertEquals(
            CloudCapacityFailure.Stale,
            (BackendCloudCapacityRepository().load(context, 0) as CloudCapacityResult.Failure).failure,
        )
    }

    private fun context(
        namespace: KugouSessionNamespace,
        requests: MutableList<AuthenticatedRequest>,
        response: () -> AuthenticatedResponse,
    ) = AuthenticatedRequestContext(
        accountIdentity = AccountIdentity(AccountProvider.KUGOU, "42"),
        sessionGeneration = SessionGeneration(9, namespace),
        provider = AccountProvider.KUGOU,
        deviceContext = AuthenticatedDeviceContext("mid", "uuid", "dfid", "android"),
        executor = AuthenticatedRequestExecutor { request ->
            requests += request
            response()
        },
        sessionNamespace = namespace,
    )

    private fun response(data: String): AuthenticatedResponse =
        AuthenticatedResponse(200, """{"status":1,"error_code":0,"data":$data}""")
}
