package com.wenking.samoyedmusic.feature.library.components

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CollectionSortPreferenceStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val options = listOf(
        CollectionSortOption<Int>("source_order", "原始", compareBy { it }),
        CollectionSortOption<Int>("song_name", "歌名", compareByDescending { it }),
        CollectionSortOption<Int>(
            "custom", "自定义", compareBy { it },
            availability = CollectionSortAvailability.FutureUnavailable,
        ),
    )

    @Before fun clearBefore() {
        context.getSharedPreferences("samoyed_collection_sort_v1", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun clearAfter() {
        context.getSharedPreferences("samoyed_collection_sort_v1", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun survivesNewStoreInstanceAndApplicationRestartSemantics() {
        val key = collectionSortPreferenceScope("playlist-song", "STANDARD", "Kugou", "accountA", "playlist_97")
        assertNull(CollectionSortPreferenceStore(context).read(key, options))
        CollectionSortPreferenceStore(context).write(key, "song_name", options)
        assertEquals("song_name", CollectionSortPreferenceStore(context).read(key, options))
        assertEquals(
            listOf(3, 2, 1),
            sortCollectionItems(listOf(1, 3, 2), CollectionSortState.create(options,
                CollectionSortPreferenceStore(context).read(key, options)), options),
        )
    }

    @Test fun backendAccountAndPlaylistIdAreIsolated() {
        val a = collectionSortPreferenceScope("playlist-song", "STANDARD", "Kugou", "accountA", "14")
        val b = collectionSortPreferenceScope("playlist-song", "LITE", "Kugou", "accountA", "14")
        val c = collectionSortPreferenceScope("playlist-song", "STANDARD", "Kugou", "accountB", "14")
        val d = collectionSortPreferenceScope("playlist-song", "STANDARD", "Kugou", "accountA", "15")
        val s = CollectionSortPreferenceStore(context)
        s.write(a, "song_name", options)
        assertEquals("song_name", s.read(a, options))
        for (key in listOf(b,c,d)) assertNull(s.read(key, options))
        s.write(b, "source_order", options)
        assertEquals("source_order", s.read(b, options))
        assertEquals("song_name", s.read(a, options))
    }

    @Test fun localAndDownloadsNeverShareOnePreference() {
        val store = CollectionSortPreferenceStore(context)
        store.write("device:local:songs", "song_name", options)
        assertNull(store.read("device:download:songs", options))
        assertNull(store.read(collectionSortPreferenceScope("device-group", "Local", "Album", "7"), options))
    }

    @Test fun invalidUnavailableOrMissingOptionIsNeverAdmitted() {
        val store = CollectionSortPreferenceStore(context)
        val key = "local:playlist:invalid"
        store.write(key, "custom", options)
        assertNull(store.read(key, options))
        store.write(key, "unrecognized", options)
        assertNull(store.read(key, options))
        store.write(key, "song_name", options)
        val reducedOptions = options.filter { it.id == "source_order" }
        assertNull(store.read(key, reducedOptions))
        assertEquals("source_order", CollectionSortState.create(reducedOptions, store.read(key, reducedOptions)).selectedOptionId)
        assertEquals("song_name", store.read(key, options))
    }

    @Test fun opaquePreferenceKeysNeverContainAccountOrPlaylistIdentity() {
        val scope = collectionSortPreferenceScope("playlist-song", "STANDARD", "Kugou", "private-account-9", "secret-playlist-27")
        val store = CollectionSortPreferenceStore(context)
        store.write(scope, "song_name", options)
        val keys = context.getSharedPreferences("samoyed_collection_sort_v1", Context.MODE_PRIVATE).all.keys
        assertEquals(1, keys.size)
        val opaque = keys.single()
        assertTrue(opaque.startsWith("sort_"))
        assertFalse(opaque.contains("private-account-9"))
        assertFalse(opaque.contains("secret-playlist-27"))
    }
}
