package com.wenking.samoyedmusic.feature.library.components

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.security.MessageDigest

/**
 * Device-local presentation preference, not Provider membership order.
 * The stored value is an existing, selectable option ID; no song/playlist data is persisted.
 */
internal class CollectionSortPreferenceStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "samoyed_collection_sort_v1",
        Context.MODE_PRIVATE,
    )

    private fun storageKey(scope: String): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(scope.toByteArray(Charsets.UTF_8))
        return "sort_" + hash.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    fun <T> read(scope: String, options: List<CollectionSortOption<T>>): String? =
        scope.takeIf(String::isNotBlank)
            ?.let { preferences.getString(storageKey(it), null) }
            ?.takeIf { stored -> options.any { it.id == stored && it.isSelectable } }

    fun <T> write(
        scope: String,
        selectedId: String,
        options: List<CollectionSortOption<T>>,
    ) {
        if (scope.isBlank() || options.none { it.id == selectedId && it.isSelectable }) return
        preferences.edit().putString(storageKey(scope), selectedId).apply()
    }
}

@Composable
internal fun rememberCollectionSortPreferenceStore(): CollectionSortPreferenceStore {
    val context = LocalContext.current.applicationContext
    return remember(context) { CollectionSortPreferenceStore(context) }
}

/** Stable, unambiguous, hashed-at-rest scope; account and playlist identities never appear in keys. */
internal fun collectionSortPreferenceScope(vararg segments: String): String =
    segments.joinToString(separator = "|") { "${it.length}:$it" }
