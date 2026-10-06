package com.wenking.samoyedmusic.core.remote

import android.content.Context
import android.content.SharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class KugouBackendPreferenceStoreCorruptionTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        preferences().edit().clear().commit()
    }

    @After
    fun tearDown() {
        preferences().edit().clear().commit()
    }

    @Test
    fun malformedRawStorageTypesAndValuesFailClosedToStandardRevisionZero() {
        assertFallback {
            putString(KugouBackendPreferenceStore.KEY_SCHEMA_VERSION, "1")
            putString(KugouBackendPreferenceStore.KEY_BACKEND, KugouBackendPreferenceStore.STORAGE_LITE)
            putLong(KugouBackendPreferenceStore.KEY_REVISION, 9L)
        }
        assertFallback {
            putInt(KugouBackendPreferenceStore.KEY_SCHEMA_VERSION, KugouBackendPreferenceStore.SCHEMA_VERSION)
            putInt(KugouBackendPreferenceStore.KEY_BACKEND, 1)
            putLong(KugouBackendPreferenceStore.KEY_REVISION, 9L)
        }
        assertFallback {
            putInt(KugouBackendPreferenceStore.KEY_SCHEMA_VERSION, KugouBackendPreferenceStore.SCHEMA_VERSION)
            putLong(KugouBackendPreferenceStore.KEY_BACKEND, 1L)
            putLong(KugouBackendPreferenceStore.KEY_REVISION, 9L)
        }
        assertFallback {
            putInt(KugouBackendPreferenceStore.KEY_SCHEMA_VERSION, KugouBackendPreferenceStore.SCHEMA_VERSION)
            putBoolean(KugouBackendPreferenceStore.KEY_BACKEND, true)
            putLong(KugouBackendPreferenceStore.KEY_REVISION, 9L)
        }
        assertFallback {
            putInt(KugouBackendPreferenceStore.KEY_SCHEMA_VERSION, KugouBackendPreferenceStore.SCHEMA_VERSION)
            putString(KugouBackendPreferenceStore.KEY_BACKEND, KugouBackendPreferenceStore.STORAGE_LITE)
            putString(KugouBackendPreferenceStore.KEY_REVISION, "9")
        }
        assertFallback {
            putInt(KugouBackendPreferenceStore.KEY_SCHEMA_VERSION, KugouBackendPreferenceStore.SCHEMA_VERSION)
            putString(KugouBackendPreferenceStore.KEY_BACKEND, KugouBackendPreferenceStore.STORAGE_LITE)
            putInt(KugouBackendPreferenceStore.KEY_REVISION, 9)
        }
        assertFallback {
            putInt(KugouBackendPreferenceStore.KEY_SCHEMA_VERSION, KugouBackendPreferenceStore.SCHEMA_VERSION)
            putString(KugouBackendPreferenceStore.KEY_BACKEND, KugouBackendPreferenceStore.STORAGE_LITE)
        }
        assertFallback {
            putInt(KugouBackendPreferenceStore.KEY_SCHEMA_VERSION, 99)
            putString(KugouBackendPreferenceStore.KEY_BACKEND, KugouBackendPreferenceStore.STORAGE_LITE)
            putLong(KugouBackendPreferenceStore.KEY_REVISION, 9L)
        }
        assertFallback {
            putInt(KugouBackendPreferenceStore.KEY_SCHEMA_VERSION, KugouBackendPreferenceStore.SCHEMA_VERSION)
            putString(KugouBackendPreferenceStore.KEY_BACKEND, "unknown")
            putLong(KugouBackendPreferenceStore.KEY_REVISION, 9L)
        }
        assertFallback {
            putInt(KugouBackendPreferenceStore.KEY_SCHEMA_VERSION, KugouBackendPreferenceStore.SCHEMA_VERSION)
            putString(KugouBackendPreferenceStore.KEY_BACKEND, KugouBackendPreferenceStore.STORAGE_LITE)
            putLong(KugouBackendPreferenceStore.KEY_REVISION, -1L)
        }
    }

    private fun assertFallback(write: SharedPreferences.Editor.() -> Unit) {
        preferences().edit().clear().apply(write).commit()
        assertEquals(
            KugouBackendPreferenceState(KugouBackend.STANDARD, 0L),
            KugouBackendPreferenceStore(context).read(),
        )
    }

    private fun preferences() = context.getSharedPreferences(
        KugouBackendPreferenceStore.PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )
}
