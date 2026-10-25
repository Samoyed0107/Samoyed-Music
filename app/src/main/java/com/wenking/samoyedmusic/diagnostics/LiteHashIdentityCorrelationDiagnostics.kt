package com.wenking.samoyedmusic.diagnostics

import com.wenking.samoyedmusic.BuildConfig
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

internal data class LiteHashIdentitySnapshot(
    val favoriteTopLevelHash: String? = null,
    val favoriteLevel2Hash: String? = null,
    val favoriteSelectedHash: String? = null,
    val searchFileHash: String? = null,
)

internal enum class LiteHashIdentityRelation {
    FAVORITE_PRESENT,
    FAVORITE_TOP_PRESENT,
    FAVORITE_LEVEL2_PRESENT,
    FAVORITE_SELECTED_EQ_TOP,
    FAVORITE_SELECTED_EQ_LEVEL2,
    FAVORITE_TOP_EQ_LEVEL2,
    SEARCH_PRESENT,
    SEARCH_EQ_FAVORITE_TOP,
    SEARCH_EQ_FAVORITE_LEVEL2,
    REQUEST_EQ_FAVORITE_TOP,
    REQUEST_EQ_FAVORITE_LEVEL2,
    REQUEST_EQ_SEARCH,
    RETURNED_HASH_EQ_REQUEST,
    RETURNED_STD_HASH_EQ_REQUEST,
    RETURNED_HASH_EQ_STD_HASH,
    RETURNED_HASH_EQ_FAVORITE_TOP,
    RETURNED_HASH_EQ_FAVORITE_LEVEL2,
    RETURNED_HASH_EQ_SEARCH,
    RETURNED_STD_HASH_EQ_FAVORITE_TOP,
    RETURNED_STD_HASH_EQ_FAVORITE_LEVEL2,
    RETURNED_STD_HASH_EQ_SEARCH,
}

/**
 * Debug-only equality correlator for provider hashes.
 *
 * Raw hashes and MixSongIDs never leave this process through diagnostics. Public output consists
 * only of the closed [LiteHashIdentityRelation] vocabulary.
 */
internal object LiteHashIdentityCorrelationDiagnostics {
    private const val MAX_ENTRIES = 256
    private val entries = ConcurrentHashMap<String, LiteHashIdentitySnapshot>()
    private val lastFavoritePlaybackMixSongId = AtomicReference<String?>(null)
    private val hashRegex = Regex("(?i)[0-9a-f]{32}")
    private val mixRegex = Regex("[1-9][0-9]*")

    fun registerFavorite(
        mixSongId: String,
        topLevelHash: String?,
        level2Hash: String?,
        selectedHash: String?,
    ) {
        if (!BuildConfig.DEBUG) return
        val key = mixSongId.takeIf(mixRegex::matches) ?: return
        ensureCapacity()
        entries.compute(key) { _, previous ->
            (previous ?: LiteHashIdentitySnapshot()).copy(
                favoriteTopLevelHash = normalizedHash(topLevelHash),
                favoriteLevel2Hash = normalizedHash(level2Hash),
                favoriteSelectedHash = normalizedHash(selectedHash),
            )
        }
    }

    fun registerSearch(mixSongId: String, fileHash: String?) {
        if (!BuildConfig.DEBUG) return
        val key = mixSongId.takeIf(mixRegex::matches) ?: return
        ensureCapacity()
        entries.compute(key) { _, previous ->
            (previous ?: LiteHashIdentitySnapshot()).copy(searchFileHash = normalizedHash(fileHash))
        }
    }

    fun hasFavoriteIdentity(mixSongId: String): Boolean {
        if (!BuildConfig.DEBUG || !mixRegex.matches(mixSongId)) return false
        val snapshot = entries[mixSongId] ?: return false
        return snapshot.favoriteTopLevelHash != null ||
            snapshot.favoriteLevel2Hash != null ||
            snapshot.favoriteSelectedHash != null
    }

    fun lastFavoritePlaybackMixSongIdForDebug(): String? =
        if (BuildConfig.DEBUG) lastFavoritePlaybackMixSongId.get() else null

    fun relations(
        mixSongId: String,
        requestHash: String?,
        returnedHash: String?,
        returnedStandardHash: String?,
    ): Set<LiteHashIdentityRelation> {
        if (!BuildConfig.DEBUG || !mixRegex.matches(mixSongId)) return emptySet()
        val snapshot = entries[mixSongId] ?: return emptySet()
        val request = normalizedHash(requestHash)
        val returned = normalizedHash(returnedHash)
        val returnedStd = normalizedHash(returnedStandardHash)
        val top = snapshot.favoriteTopLevelHash
        val level2 = snapshot.favoriteLevel2Hash
        val selected = snapshot.favoriteSelectedHash
        val search = snapshot.searchFileHash
        if (request != null && (top != null || level2 != null || selected != null)) {
            lastFavoritePlaybackMixSongId.set(mixSongId)
        }
        return buildSet {
            if (top != null || level2 != null || selected != null) add(LiteHashIdentityRelation.FAVORITE_PRESENT)
            if (top != null) add(LiteHashIdentityRelation.FAVORITE_TOP_PRESENT)
            if (level2 != null) add(LiteHashIdentityRelation.FAVORITE_LEVEL2_PRESENT)
            if (selected != null && selected == top) add(LiteHashIdentityRelation.FAVORITE_SELECTED_EQ_TOP)
            if (selected != null && selected == level2) add(LiteHashIdentityRelation.FAVORITE_SELECTED_EQ_LEVEL2)
            if (top != null && top == level2) add(LiteHashIdentityRelation.FAVORITE_TOP_EQ_LEVEL2)
            if (search != null) add(LiteHashIdentityRelation.SEARCH_PRESENT)
            if (search != null && search == top) add(LiteHashIdentityRelation.SEARCH_EQ_FAVORITE_TOP)
            if (search != null && search == level2) add(LiteHashIdentityRelation.SEARCH_EQ_FAVORITE_LEVEL2)
            if (request != null && request == top) add(LiteHashIdentityRelation.REQUEST_EQ_FAVORITE_TOP)
            if (request != null && request == level2) add(LiteHashIdentityRelation.REQUEST_EQ_FAVORITE_LEVEL2)
            if (request != null && request == search) add(LiteHashIdentityRelation.REQUEST_EQ_SEARCH)
            if (returned != null && returned == request) add(LiteHashIdentityRelation.RETURNED_HASH_EQ_REQUEST)
            if (returnedStd != null && returnedStd == request) add(LiteHashIdentityRelation.RETURNED_STD_HASH_EQ_REQUEST)
            if (returned != null && returned == returnedStd) add(LiteHashIdentityRelation.RETURNED_HASH_EQ_STD_HASH)
            if (returned != null && returned == top) add(LiteHashIdentityRelation.RETURNED_HASH_EQ_FAVORITE_TOP)
            if (returned != null && returned == level2) add(LiteHashIdentityRelation.RETURNED_HASH_EQ_FAVORITE_LEVEL2)
            if (returned != null && returned == search) add(LiteHashIdentityRelation.RETURNED_HASH_EQ_SEARCH)
            if (returnedStd != null && returnedStd == top) add(LiteHashIdentityRelation.RETURNED_STD_HASH_EQ_FAVORITE_TOP)
            if (returnedStd != null && returnedStd == level2) add(LiteHashIdentityRelation.RETURNED_STD_HASH_EQ_FAVORITE_LEVEL2)
            if (returnedStd != null && returnedStd == search) add(LiteHashIdentityRelation.RETURNED_STD_HASH_EQ_SEARCH)
        }
    }

    internal fun snapshotForTesting(mixSongId: String): LiteHashIdentitySnapshot? = entries[mixSongId]

    internal fun clearForTesting() {
        entries.clear()
        lastFavoritePlaybackMixSongId.set(null)
    }

    private fun ensureCapacity() {
        if (entries.size >= MAX_ENTRIES) entries.clear()
    }

    private fun normalizedHash(value: String?): String? =
        value?.trim()?.takeIf(hashRegex::matches)?.lowercase()
}
