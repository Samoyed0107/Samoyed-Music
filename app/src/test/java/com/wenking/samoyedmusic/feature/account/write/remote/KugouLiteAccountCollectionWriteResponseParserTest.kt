package com.wenking.samoyedmusic.feature.account.write.remote

import com.wenking.samoyedmusic.feature.account.auth.AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS
import com.wenking.samoyedmusic.feature.account.auth.AuthenticatedResponse
import com.wenking.samoyedmusic.feature.account.write.AccountWriteFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KugouLiteAccountCollectionWriteResponseParserTest {
    private val parser = KugouLiteAccountCollectionWriteResponseParser()

    @Test
    fun addList_requiresStrictInfoCodeAndAssignedListId() {
        assertEquals(
            KugouWriteResponseResult.Accepted("43"),
            parser.parseAddList(
                AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"userid":42,"total_ver":3155,"pre_total_ver":3154,"list_count":1,"info":{"code":1,"listid":43,"list_ver":1}}}""",
                ),
            ),
        )
        assertTrue(
            parser.parseAddList(
                AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"userid":42,"total_ver":3155,"pre_total_ver":3154,"list_count":1,"info":{"code":1}}}""",
                ),
            ) is KugouWriteResponseResult.UnknownAcknowledgement,
        )
        assertTrue(
            parser.parseAddList(
                AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"userid":42,"total_ver":3155,"pre_total_ver":3154,"list_count":1,"info":{"code":0,"listid":43,"list_ver":1}}}""",
                ),
            ) is KugouWriteResponseResult.Rejected,
        )
    }

    @Test
    fun deleteList_doesNotBorrowAddListInfoContract() {
        assertEquals(
            KugouWriteResponseResult.Accepted(),
            parser.parseDeleteList(
                AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"userid":42,"total_ver":9,"pre_total_ver":8,"list_count":3}}""",
                ),
            ),
        )
        assertTrue(
            parser.parseDeleteList(
                AuthenticatedResponse(200, """{"status":1,"data":{"userid":42}}"""),
            ) is KugouWriteResponseResult.UnknownAcknowledgement,
        )
    }

    @Test
    fun addSongs_requiresProviderMemberIdentity_andRejects205() {
        assertEquals(
            KugouWriteResponseResult.Accepted(),
            parser.parseAddSongs(
                AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"userid":42,"listid":43,"count":1,"list_ver":10,"pre_list_ver":9,"info":[{"fileid":9123,"sort":4,"hash":"abcdef0123456789abcdef0123456789","code":1}]}}""",
                ),
            ),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.GenericProviderFailure),
            parser.parseAddSongs(
                AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"userid":42,"listid":43,"count":1,"list_ver":10,"pre_list_ver":9,"info":[{"fileid":9123,"sort":4,"hash":"abcdef0123456789abcdef0123456789","code":205}]}}""",
                ),
            ),
        )
        assertTrue(
            parser.parseAddSongs(
                AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"userid":42,"listid":43,"count":1,"list_ver":10,"pre_list_ver":9,"info":[{"sort":4,"hash":"abcdef0123456789abcdef0123456789"}]}}""",
                ),
            ) is KugouWriteResponseResult.UnknownAcknowledgement,
        )
    }

    @Test
    fun deleteSongs_requiresListVersionCounters_andStaleSessionIsExplicit() {
        assertEquals(
            KugouWriteResponseResult.Accepted(),
            parser.parseDeleteSongs(
                AuthenticatedResponse(
                    200,
                    """{"status":1,"data":{"userid":42,"listid":43,"count":1,"list_ver":11,"pre_list_ver":10}}""",
                ),
            ),
        )
        assertEquals(
            KugouWriteResponseResult.Rejected(AccountWriteFailure.StaleSession),
            parser.parseDeleteSongs(AuthenticatedResponse(AUTHENTICATED_RESPONSE_STALE_SESSION_STATUS, "")),
        )
        assertTrue(
            parser.parseDeleteSongs(
                AuthenticatedResponse(200, """{"status":1,"data":{"userid":42,"listid":43}}"""),
            ) is KugouWriteResponseResult.UnknownAcknowledgement,
        )
    }
}
