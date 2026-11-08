package com.wenking.samoyedmusic.feature.player.apple

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppleArtworkPaletteContractTest {
    @Test fun onlyRealOpaqueImagePixelsProduceDynamicPalette() {
        assertNull(applePaletteFromPixels(intArrayOf()))
        assertNull(applePaletteFromPixels(intArrayOf(0x00224466, 0x10224466)))
        val red = checkNotNull(applePaletteFromPixels(IntArray(80) { 0xFFAA3344.toInt() }))
        val blue = checkNotNull(applePaletteFromPixels(IntArray(80) { 0xFF2244BB.toInt() }))
        assertNotEquals(red, blue)
        assertEquals(4, red.backgroundStops.size)
        assertEquals(listOf(0f, .30f, .65f, 1f), red.backgroundStops.map { it.first })
        assertTrue(red.backgroundStops.last().second.red < .5f)
        assertTrue(blue.backgroundStops.last().second.blue < .5f)
    }
}
