package com.wenking.samoyedmusic.core.remote

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class KugouBackendPreferenceState(
    val backend: KugouBackend = KugouBackend.STANDARD,
    val preferenceRevision: Long = 0L,
) {
    init {
        require(preferenceRevision >= 0L) { "Kugou backend preference revision must be non-negative." }
    }
}

internal fun decodeKugouBackendPreferenceState(
    schemaVersion: Int?,
    backendId: String?,
    preferenceRevision: Long?,
): KugouBackendPreferenceState {
    if (schemaVersion != KugouBackendPreferenceStore.SCHEMA_VERSION) {
        return KugouBackendPreferenceState()
    }
    val backend = when (backendId) {
        KugouBackendPreferenceStore.STORAGE_STANDARD -> KugouBackend.STANDARD
        KugouBackendPreferenceStore.STORAGE_LITE -> KugouBackend.LITE
        else -> return KugouBackendPreferenceState()
    }
    val revision = preferenceRevision?.takeIf { it >= 0L } ?: return KugouBackendPreferenceState()
    return KugouBackendPreferenceState(backend, revision)
}

internal interface KugouBackendPreferencePersistence {
    fun read(): KugouBackendPreferenceState
    fun write(state: KugouBackendPreferenceState): Boolean
}

internal class KugouBackendPreferenceStore(
    context: Context,
) : KugouBackendPreferencePersistence {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    override fun read(): KugouBackendPreferenceState = decodeKugouBackendPreferenceState(
        schemaVersion = preferences.getInt(KEY_SCHEMA_VERSION, MISSING_SCHEMA_VERSION),
        backendId = preferences.getString(KEY_BACKEND, null),
        preferenceRevision = if (preferences.contains(KEY_REVISION)) preferences.getLong(KEY_REVISION, 0L) else null,
    )

    override fun write(state: KugouBackendPreferenceState): Boolean =
        preferences.edit()
            .putInt(KEY_SCHEMA_VERSION, SCHEMA_VERSION)
            .putString(
                KEY_BACKEND,
                when (state.backend) {
                    KugouBackend.STANDARD -> STORAGE_STANDARD
                    KugouBackend.LITE -> STORAGE_LITE
                },
            )
            .putLong(KEY_REVISION, state.preferenceRevision)
            .commit()

    companion object {
        internal const val SCHEMA_VERSION = 1
        internal const val PREFERENCES_NAME = "kugou_backend_preference_v1"
        internal const val KEY_SCHEMA_VERSION = "schema_version"
        internal const val KEY_BACKEND = "backend"
        internal const val KEY_REVISION = "preference_revision"
        internal const val STORAGE_STANDARD = "standard"
        internal const val STORAGE_LITE = "lite"
        private const val MISSING_SCHEMA_VERSION = -1
    }
}

internal class KugouBackendPreferenceOwner(
    private val persistence: KugouBackendPreferencePersistence,
) {
    private val mutableState = MutableStateFlow(persistence.read())
    val state: StateFlow<KugouBackendPreferenceState> = mutableState.asStateFlow()

    val current: KugouBackendPreferenceState
        get() = mutableState.value

    @Synchronized
    fun setBackend(backend: KugouBackend): Boolean {
        val previous = mutableState.value
        if (previous.backend == backend) return false
        val updated = previous.copy(
            backend = backend,
            preferenceRevision = Math.addExact(previous.preferenceRevision, 1L),
        )
        check(persistence.write(updated)) { "Unable to persist Kugou backend preference." }
        mutableState.value = updated
        return true
    }

    companion object {
        @Volatile
        private var productionInstance: KugouBackendPreferenceOwner? = null

        fun production(context: Context): KugouBackendPreferenceOwner =
            productionInstance ?: synchronized(this) {
                productionInstance ?: KugouBackendPreferenceOwner(
                    KugouBackendPreferenceStore(context.applicationContext),
                ).also { productionInstance = it }
            }
    }
}
