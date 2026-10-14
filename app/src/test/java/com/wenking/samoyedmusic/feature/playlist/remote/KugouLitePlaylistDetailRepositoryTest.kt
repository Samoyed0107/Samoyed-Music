package com.wenking.samoyedmusic.feature.playlist.remote

import com.wenking.samoyedmusic.core.remote.*
import com.wenking.samoyedmusic.data.remote.kugou.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class KugouLitePlaylistDetailRepositoryTest {
    private val target = LitePlaylistDetailTarget(6409645)
    private val parser = KugouLitePlaylistDetailResponseParser()
    private val success = """{"status":1,"error_code":0,"data":[{"specialid":6409645,"global_collection_id":"collection_3_2132029040_287_0","name":"离线歌单","count":2,"musiclib_tags":[{"tag_name":"华语"}]}]}"""

    @Test fun sourceBackedMetadataDoesNotInventSongRows() {
        val result = parser.parse(success, target) as RemoteDataResult.Success
        assertEquals("离线歌单", result.value.title)
        assertEquals(2, result.value.detailCount)
        assertEquals(listOf("华语"), result.value.tags)
    }

    @Test fun originalSuccessMayOmitErrorCodeButPresentCodesRemainStrict() {
        assertTrue(parser.parse(success.replace("\"error_code\":0,", ""), target) is RemoteDataResult.Success)
        for (code in listOf("null", "\"0\"", "0.0", "true", "20006"))
            assertTrue(parser.parse(success.replace("\"error_code\":0", "\"error_code\":$code"), target) is RemoteDataResult.Failure)
    }

    @Test fun businessErrorIsNeverSuccessAndMessagesAreNotRetained() {
        assertEquals(RemoteDataResult.Failure(RemoteDataError.ProviderFailure(20006, null)),
            parser.parse("""{"status":0,"error_code":20006,"error_msg":"credential-secret"}""", target))
        assertTrue(parser.parse("""{"status":0,"error_code":0}""", target) is RemoteDataResult.Failure)
    }

    @Test fun malformedAndAmbiguousEnvelopesFailClosed() {
        listOf(
            success.replace("\"status\":1", "\"status\":\"1\""),
            success.replace("\"error_code\":0", "\"error_code\":0.0"),
            success.replace("\"count\":2", "\"count\":-1"),
            success.replace("\"specialid\":6409645", "\"specialid\":6409646"),
            success.replace("\"count\":2", "\"count\":2,\"unknown\":{\"x\":1,\"x\":2}"),
            success.replace("\"count\":2", "\"count\":2,\"unknown\":[{\"x\":NaN}]"),
            success + "{}", success.dropLast(1), success.replace("\"count\":2", "\"count\":2.5"),
        ).forEach { assertEquals(RemoteDataResult.Failure(RemoteDataError.InvalidResponse), parser.parse(it, target)) }
        assertTrue(parser.parse(success, LitePlaylistDetailTarget(6409645, "collection_3_1_1_0")) is RemoteDataResult.Failure)
    }

    @Test fun productionDefaultsRejectMissingRuntimeBeforeAnyDispatch() = runBlocking {
        val result = defaultKugouLitePlaylistDetailRepository().loadPlaylist(target.searchId)
        assertEquals(RemoteDataResult.Failure(RemoteDataError.Unknown("LITE_PLAYLIST_OWNED_RUNTIME_UNAVAILABLE")), result)
    }
}
