package com.wenking.samoyedmusic.data.remote.kugou

import com.wenking.samoyedmusic.core.remote.RemoteDataResult
import org.junit.Assert.assertTrue
import org.junit.Test

/** Identical sanitized Pad A/C positive expectations also tested against the old HEAD. */
class KugouAudioIdentityPadCounterexampleTest {
    private val parser = KugouAudioIdentityResponseParser()
    private val lookup = KugouAudioIdentityLookup(
        mixSongId = "111",
        expectedStandardHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        knownAlbumId = "444",
    )

    @Test fun padAUnusedMalformedSqMustNotKillStandard() {
        assertTrue(parser.parse(
            """{"status":1,"data":[{"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","hash_320":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","hash_flac":"invalid"}}]}""",
            lookup,
        ) is RemoteDataResult.Success)
    }

    @Test fun padCUnusedMalformedHiResMustNotKillHq() {
        assertTrue(parser.parse(
            """{"status":1,"data":[{"base":{"album_audio_id":222,"album_id":444},"audio_info":{"hash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","hash_320":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","hash_flac":"cccccccccccccccccccccccccccccccc","hash_high":"invalid"}}]}""",
            lookup,
        ) is RemoteDataResult.Success)
    }
}
