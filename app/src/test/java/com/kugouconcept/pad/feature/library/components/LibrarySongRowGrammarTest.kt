package com.kugouconcept.pad.feature.library.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LibrarySongRowGrammarTest {
    @Test
    fun rowBodyIsPrimaryPlaybackTarget() {
        val counts = mutableMapOf("play" to 0, "mv" to 0, "more" to 0)
        val callbacks = callbacks(counts)

        dispatchLibrarySongRowTarget(LibrarySongRowTarget.Body, false, callbacks)

        assertEquals(1, counts["play"])
        assertEquals(0, counts["mv"])
        assertEquals(0, counts["more"])
    }

    @Test
    fun mvAndOverflowTargetsAreIndependent() {
        val counts = mutableMapOf("play" to 0, "mv" to 0, "more" to 0)
        val callbacks = callbacks(counts)

        dispatchLibrarySongRowTarget(LibrarySongRowTarget.Mv, false, callbacks)
        dispatchLibrarySongRowTarget(LibrarySongRowTarget.Overflow, false, callbacks)

        assertEquals(0, counts["play"])
        assertEquals(1, counts["mv"])
        assertEquals(1, counts["more"])
    }

    @Test
    fun selectionModeSuppressesPlaybackMvAndOverflow() {
        val counts = mutableMapOf("play" to 0, "select" to 0, "mv" to 0, "more" to 0)
        val callbacks = callbacks(counts)

        LibrarySongRowTarget.entries.forEach {
            dispatchLibrarySongRowTarget(it, true, callbacks)
        }

        assertEquals(0, counts["play"])
        assertEquals(1, counts["select"])
        assertEquals(0, counts["mv"])
        assertEquals(0, counts["more"])
    }

    @Test
    fun currentTitleNeverUsesAccentBlueAsItsPlayingSignal() {
        assertFalse(librarySongTitleUsesAccent(isCurrentSong = true))
        assertFalse(librarySongTitleUsesAccent(isCurrentSong = false))
    }

    private fun callbacks(counts: MutableMap<String, Int>) = LibrarySongRowCallbacks(
        onPlayback = { counts["play"] = counts.getOrDefault("play", 0) + 1 },
        onSelectionToggle = { counts["select"] = counts.getOrDefault("select", 0) + 1 },
        onMv = { counts["mv"] = counts.getOrDefault("mv", 0) + 1 },
        onOverflow = { counts["more"] = counts.getOrDefault("more", 0) + 1 },
    )
}
