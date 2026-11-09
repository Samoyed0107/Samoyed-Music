package com.wenking.samoyedmusic.feature.profile.provider

import com.wenking.samoyedmusic.data.remote.kugou.profile.KugouProfileRepository
import com.wenking.samoyedmusic.feature.account.auth.AccountIdentity
import com.wenking.samoyedmusic.feature.account.auth.AccountProvider
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedDeviceContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequest
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestContext
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedRequestExecutor
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.auth.SessionGeneration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouProfileRepositoryTest {
    @Test fun logicalRequest_isProfileReadAndContainsNoCredentials() = runBlocking {
        var sent: AuthenticatedRequest? = null
        val result = KugouProfileRepository().load(context { request ->
            sent = request
            AuthenticatedResponse(200, """{"status":1,"data":{"nickname":"N"}}""")
        })
        assertTrue(result is ProfileResult.Success)
        val request = requireNotNull(sent)
        assertEquals("profile-read", request.purpose.value)
        assertEquals("/v3/get_my_info", request.endpoint)
        assertEquals("POST", request.method)
        assertTrue(request.query.isEmpty())
        assertNull(request.body)
        assertFalse(request.toString().contains("secret-token"))
        assertFalse(request.toString().contains("10042"))
        assertFalse(request.toString().contains("mid-secret"))
    }

    @Test fun mapsProfileFieldsAndAliases_withoutVipOrRankState() = runBlocking {
        val snapshot = success("""{"status":1,"data":{"userid":"10042","nickname":"N","pic":"https://a.example/p.png","signature":"Hi","gender":0,"birthday":"2000-01-02","province":"Guangdong","city":"Shenzhen","username":"handle","rtime":"2020-01-01","follows":2,"fans":3,"visitors":4,"vip_type":9,"m_type":8,"y_type":7}}""")
        assertEquals(identity, snapshot.accountIdentity)
        assertEquals("10042", snapshot.providerReturnedUserId)
        assertEquals("N", snapshot.nickname)
        assertEquals("https://a.example/p.png", snapshot.avatarUrl)
        assertEquals("Hi", snapshot.signature)
        assertEquals(ProfileGender.Female, snapshot.gender)
        assertEquals("2000-01-02", snapshot.birthday)
        assertEquals("Guangdong", snapshot.province)
        assertEquals("Shenzhen", snapshot.city)
        assertEquals("handle", snapshot.username)
        assertEquals("2020-01-01", snapshot.registrationTime)
        assertEquals(2L, snapshot.followingCount)
        assertEquals(3L, snapshot.followerCount)
        assertEquals(4L, snapshot.visitorCount)
        assertFalse(snapshot.toString().contains("vip", ignoreCase = true))
        assertFalse(snapshot.toString().contains("rank", ignoreCase = true))
    }

    @Test fun missingAndBlankOptionalFieldsStayAbsent() = runBlocking {
        val snapshot = success("""{"status":1,"data":{"nickname":" ","pic":null,"signature":"","username":"N"}}""")
        assertNull(snapshot.providerReturnedUserId)
        assertNull(snapshot.nickname)
        assertNull(snapshot.avatarUrl)
        assertNull(snapshot.backgroundUrl)
        assertNull(snapshot.staticBackgroundUrl)
        assertNull(snapshot.signature)
        assertNull(snapshot.birthday)
        assertNull(snapshot.province)
        assertNull(snapshot.city)
        assertNull(snapshot.registrationTime)
        assertNull(snapshot.followingCount)
        assertNull(snapshot.followerCount)
        assertNull(snapshot.visitorCount)
        assertEquals("N", snapshot.username)
    }

    @Test fun providerBackgroundFieldsAreOptionalAndDoNotInvalidateOtherProfileFields() = runBlocking {
        val images = success("""{"status":1,"data":{"userid":"10042","nickname":"Current","bg_pic":" https://img.example/background.jpg ","static_pic":"https://img.example/still.png"}}""")
        assertEquals("https://img.example/background.jpg", images.backgroundUrl)
        assertEquals("https://img.example/still.png", images.staticBackgroundUrl)

        val relative = success("""{"status":1,"data":{"nickname":"Relative","bg_pic":"bg/path.webp","static_pic":""}}""")
        assertEquals("bg/path.webp", relative.backgroundUrl)
        assertNull(relative.staticBackgroundUrl)

        val malformed = success("""{"status":1,"data":{"nickname":"Keeps Profile","bg_pic":{"unexpected":"shape"},"static_pic":123}}""")
        assertEquals("Keeps Profile", malformed.nickname)
        assertNull(malformed.backgroundUrl)
        assertNull(malformed.staticBackgroundUrl)
    }

    @Test fun acceptedAliasesAndGenderSemantics() = runBlocking {
        val male = success("""{"status":1,"data":{"sex":1,"reg_time":"2021","fol_num":5,"fan_num":6,"visit_total":7}}""")
        assertEquals(ProfileGender.Male, male.gender)
        assertEquals("2021", male.registrationTime)
        assertEquals(5L, male.followingCount)
        assertEquals(6L, male.followerCount)
        assertEquals(7L, male.visitorCount)
        assertEquals(ProfileGender.Unknown, success("""{"status":1,"data":{"gender":2}}""").gender)
        assertNull(success("""{"status":1,"data":{"gender":99}}""").gender)
        assertNull(success("""{"status":1,"data":{"gender":-1}}""").gender)
        assertNull(success("""{"status":1,"data":{"sex":99}}""").gender)
        assertNull(success("""{"status":1,"data":{"sex":-1}}""").gender)
        assertNull(success("""{"status":1,"data":{"nickname":"N"}}""").gender)
        assertEquals(8L, success("""{"status":1,"data":{"nvisitors":8}}""").visitorCount)
    }

    @Test fun responseUserId_canBeIntegerOrStrictUnsignedDecimalString() = runBlocking {
        assertEquals("10042", success("""{"status":1,"data":{"userid":10042}}""").providerReturnedUserId)
        assertEquals("10042", success("""{"status":1,"data":{"userid":"00010042"}}""").providerReturnedUserId)
        assertEquals(ProfileFailure.AccountIdentityMismatch, failure("""{"status":1,"data":{"userid":"10043"}}"""))
        for (bad in listOf("\"+10042\"", "\"10042.0\"", "\"-1\"", "\"user-42\"", "1.5", "true", "{}")) {
            assertEquals(ProfileFailure.InvalidResponse, failure("""{"status":1,"data":{"userid":$bad}}"""))
        }
    }

    @Test fun malformedSuccessAndImpossibleShapeFailClosed() = runBlocking {
        assertEquals(ProfileFailure.InvalidResponse, failure("not json"))
        assertEquals(ProfileFailure.InvalidResponse, failure("""{"status":1}"""))
        assertEquals(ProfileFailure.InvalidResponse, failure("""{"status":1,"data":[]}"""))
        assertEquals(ProfileFailure.InvalidResponse, failure("""{"status":1,"data":{"nickname":[]}}"""))
        assertEquals(ProfileFailure.InvalidResponse, failure("""{"status":1,"data":{"fans":-1}}"""))
        assertEquals(ProfileFailure.InvalidResponse, failure("""{"status":[],"data":{"nickname":"N"}}"""))
        assertEquals(ProfileFailure.InvalidResponse, failure("""{"errcode":{},"data":{"nickname":"N"}}"""))
        assertEquals(ProfileFailure.InvalidResponse, failure("""{"status":1,"data":{"gender":[]}}"""))
        assertEquals(ProfileFailure.InvalidResponse, failure("""{"status":1,"data":{"gender":"nonsense"}}"""))
    }

    @Test fun blankPrimaryAliasDoesNotHideWellFormedAlternate() = runBlocking {
        val snapshot = success("""{"status":1,"data":{"rtime":"","reg_time":1690000000,"follows":null,"fol_num":5}}""")
        assertEquals("1690000000", snapshot.registrationTime)
        assertEquals(5L, snapshot.followingCount)
    }

    @Test fun businessErrorsHaveConservativeSemantics() = runBlocking {
        assertEquals(ProfileFailure.ProviderFailure(777, "bad"), failure("""{"status":0,"errcode":777,"errmsg":"bad"}"""))
        assertEquals(ProfileFailure.SessionExpired, failure("""{"status":0,"errcode":20017}"""))
        assertEquals(ProfileFailure.ProviderFailure(20028, "risk"), failure("""{"status":0,"errcode":20028,"errmsg":"risk"}"""))
        assertEquals(ProfileFailure.RiskVerificationRequired("event-1"), failure("""{"status":0,"errcode":20028,"ssa_code":"event-1"}"""))
        assertEquals(ProfileFailure.ProviderFailure(34139, "risk"), failure("""{"status":0,"errcode":34139,"errmsg":"risk"}"""))
        assertEquals(ProfileFailure.RiskVerificationRequired("event-2"), failure("""{"status":0,"errcode":34139,"ssa_code":"event-2"}"""))
    }

    @Test fun httpAndExecutorFailuresDoNotCreateProfile() = runBlocking {
        assertEquals(ProfileFailure.RateLimited, failure("", 429))
        assertEquals(ProfileFailure.ProviderFailure(409, "HTTP 409"), failure("", 409))
        assertEquals(ProfileFailure.ProviderFailure(503, "HTTP 503"), failure("", 503))
        val result = KugouProfileRepository().load(context { throw java.net.SocketTimeoutException("timeout") })
        assertEquals(ProfileResult.Failure(ProfileFailure.Timeout), result)
    }

    private suspend fun success(body: String): ProfileProviderSnapshot =
        (KugouProfileRepository().load(context { AuthenticatedResponse(200, body) }) as ProfileResult.Success).snapshot

    private suspend fun failure(body: String, status: Int = 200): ProfileFailure =
        (KugouProfileRepository().load(context { AuthenticatedResponse(status, body) }) as ProfileResult.Failure).error

    companion object {
        val identity = AccountIdentity(AccountProvider.KUGOU, "10042")

        fun context(execute: suspend (AuthenticatedRequest) -> AuthenticatedResponse): AuthenticatedRequestContext =
            AuthenticatedRequestContext(
                accountIdentity = identity,
                sessionGeneration = SessionGeneration(1),
                provider = AccountProvider.KUGOU,
                deviceContext = AuthenticatedDeviceContext("mid-secret", "uuid-secret", null, "android"),
                executor = AuthenticatedRequestExecutor(execute),
            )
    }
}
