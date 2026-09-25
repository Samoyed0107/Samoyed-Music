package com.wenking.samoyedmusic.feature.search

import android.content.Context
import java.io.IOException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SearchHistoryDurableLifecycleTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        searchHistoryStorageFile(context).parentFile?.deleteRecursively()
    }

    @After
    fun tearDown() {
        searchHistoryStorageFile(context).parentFile?.deleteRecursively()
    }

    @Test
    fun freshAtomicRepository_isEmptyAndUsesNoBackupStorage() {
        val repository = AtomicFileSearchHistoryRepository(context)

        assertTrue(repository.load().isEmpty())
        val storageFile = searchHistoryStorageFile(context)
        assertTrue(storageFile.absolutePath.startsWith(context.noBackupFilesDir.absolutePath))
        assertFalse(storageFile.absolutePath.startsWith(context.filesDir.absolutePath + java.io.File.separator))
        assertTrue(storageFile.path.replace('\\', '/').endsWith("search_history/search_history_v1.json"))

        repository.replace(listOf("persisted"))
        assertEquals(listOf("persisted"), AtomicFileSearchHistoryRepository(context).load())
    }

    @Test
    fun repositoryRecreation_preservesExactOrdering() {
        val stateFile = MemorySearchHistoryStateFile()
        val repository = AtomicFileSearchHistoryRepository(stateFile)
        repository.replace(listOf("A"))
        repository.replace(listOf("B", "A"))
        repository.replace(listOf("a", "B", "A"))
        repository.replace(listOf("A", "a", "B"))

        val reopened = AtomicFileSearchHistoryRepository(stateFile)

        assertEquals(listOf("A", "a", "B"), reopened.load())
    }

    @Test
    fun processStyleOwnerRecreation_restoresPersistedHistoryWithExistingSubmissionSemantics() {
        val stateFile = MemorySearchHistoryStateFile()
        val first = SearchHistoryStateOwner(AtomicFileSearchHistoryRepository(stateFile))
        assertTrue(first.recordSubmittedQuery("  A  "))
        assertTrue(first.recordSubmittedQuery("B"))
        assertTrue(first.recordSubmittedQuery("a"))
        assertTrue(first.recordSubmittedQuery(" A "))
        assertFalse(first.recordSubmittedQuery("   \t"))

        val recreated = SearchHistoryStateOwner(AtomicFileSearchHistoryRepository(stateFile))

        assertEquals(listOf("A", "a", "B"), recreated.recentSearches.map(RecentSearch::text))
    }

    @Test
    fun silentReplacementFailure_doesNotPublishMemoryAndRecreationReadsPreviousPayload() {
        val stateFile = MemorySearchHistoryStateFile()
        val repository = AtomicFileSearchHistoryRepository(stateFile)
        repository.replace(listOf("persisted"))
        val owner = SearchHistoryStateOwner(repository)
        stateFile.silentlyIgnoreWrites = true

        val recorded = owner.recordSubmittedQuery("new")

        assertFalse(recorded)
        assertEquals(listOf("persisted"), owner.recentSearches.map(RecentSearch::text))
        val recreated = SearchHistoryStateOwner(AtomicFileSearchHistoryRepository(stateFile))
        assertEquals(listOf("persisted"), recreated.recentSearches.map(RecentSearch::text))
    }

    @Test
    fun silentDeleteFailure_doesNotPublishEmptyMemoryAndRecreationReadsPreviousPayload() {
        val stateFile = MemorySearchHistoryStateFile()
        val repository = AtomicFileSearchHistoryRepository(stateFile)
        repository.replace(listOf("persisted"))
        val owner = SearchHistoryStateOwner(repository)
        stateFile.silentlyIgnoreDeletes = true

        owner.clear()

        assertEquals(listOf("persisted"), owner.recentSearches.map(RecentSearch::text))
        val recreated = SearchHistoryStateOwner(AtomicFileSearchHistoryRepository(stateFile))
        assertEquals(listOf("persisted"), recreated.recentSearches.map(RecentSearch::text))
    }

    @Test
    fun successfulReplacement_publishesOnlyDurablePayloadAndRecreationMatchesExactly() {
        val stateFile = MemorySearchHistoryStateFile()
        val owner = SearchHistoryStateOwner(AtomicFileSearchHistoryRepository(stateFile))

        assertTrue(owner.recordSubmittedQuery("persisted"))
        assertTrue(owner.recordSubmittedQuery("new"))

        assertEquals(listOf("new", "persisted"), owner.recentSearches.map(RecentSearch::text))
        val recreated = SearchHistoryStateOwner(AtomicFileSearchHistoryRepository(stateFile))
        assertEquals(listOf("new", "persisted"), recreated.recentSearches.map(RecentSearch::text))
    }

    @Test
    fun successfulClear_publishesEmptyOnlyAfterDurableAbsenceAndRecreationStaysEmpty() {
        val stateFile = MemorySearchHistoryStateFile()
        val owner = SearchHistoryStateOwner(AtomicFileSearchHistoryRepository(stateFile))
        assertTrue(owner.recordSubmittedQuery("persisted"))

        owner.clear()

        assertTrue(owner.recentSearches.isEmpty())
        val recreated = SearchHistoryStateOwner(AtomicFileSearchHistoryRepository(stateFile))
        assertTrue(recreated.recentSearches.isEmpty())
    }

    @Test
    fun clear_removesMemoryAndDurableStateImmediately() {
        val owner = SearchHistoryStateOwner(AtomicFileSearchHistoryRepository(context))
        owner.recordSubmittedQuery("A")
        assertTrue(searchHistoryStorageFile(context).exists())

        owner.clear()

        assertTrue(owner.recentSearches.isEmpty())
        assertFalse(searchHistoryStorageFile(context).exists())
        val recreated = SearchHistoryStateOwner(AtomicFileSearchHistoryRepository(context))
        assertTrue(recreated.recentSearches.isEmpty())
    }

    @Test
    fun corruptPersistedPayload_failsSafelyToEmptyAndCanBeReplaced() {
        val stateFile = MemorySearchHistoryStateFile("not-json")
        val owner = SearchHistoryStateOwner(AtomicFileSearchHistoryRepository(stateFile))

        assertTrue(owner.recentSearches.isEmpty())
        assertTrue(owner.recordSubmittedQuery("repaired"))
        val reopened = SearchHistoryStateOwner(AtomicFileSearchHistoryRepository(stateFile))
        assertEquals(listOf("repaired"), reopened.recentSearches.map(RecentSearch::text))
    }

    @Test
    fun unreadablePersistedState_failsSafelyToEmpty() {
        val stateFile = MemorySearchHistoryStateFile("ignored").apply { failReads = true }

        val owner = SearchHistoryStateOwner(AtomicFileSearchHistoryRepository(stateFile))

        assertTrue(owner.recentSearches.isEmpty())
    }

    @Test
    fun injectedRepository_requiresNoLoginOrAuthState() {
        val repository = RecordingSearchHistoryRepository(listOf("persisted"))

        val owner = SearchHistoryStateOwner(repository)

        assertEquals(listOf("persisted"), owner.recentSearches.map(RecentSearch::text))
        owner.recordSubmittedQuery("local-only")
        assertEquals(listOf("local-only", "persisted"), repository.loaded)
    }

    private class RecordingSearchHistoryRepository(
        initial: List<String> = emptyList(),
    ) : SearchHistoryRepository {
        var loaded: List<String> = initial
            private set

        override fun load(): List<String> = loaded

        override fun replace(queries: List<String>) {
            loaded = queries
        }

        override fun clear() {
            loaded = emptyList()
        }
    }

    private class MemorySearchHistoryStateFile(
        var committed: String? = null,
    ) : SearchHistoryStateFile {
        var failReads: Boolean = false
        var silentlyIgnoreWrites: Boolean = false
        var silentlyIgnoreDeletes: Boolean = false

        override fun read(): String? {
            if (failReads) throw IOException("unreadable")
            return committed
        }

        override fun write(payload: String) {
            if (silentlyIgnoreWrites) return
            committed = payload
        }

        override fun delete() {
            if (silentlyIgnoreDeletes) return
            committed = null
        }
    }
}
