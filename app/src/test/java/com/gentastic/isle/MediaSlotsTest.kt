package com.gentastic.isle

import com.gentastic.isle.ui.MediaSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSlotsTest {
    @Test
    fun compactAndExpandedArtSlotsDifferForMovement() {
        assertTrue(MediaSlots.EXPANDED_ART_X > MediaSlots.COMPACT_ART_X)
        assertTrue(MediaSlots.EXPANDED_ART_Y > MediaSlots.COMPACT_ART_Y)
        assertTrue(MediaSlots.EXPANDED_ART_SIZE > MediaSlots.COMPACT_ART_SIZE)
    }

    @Test
    fun waveSlotsAreDeterministic() {
        assertEquals(0f, MediaSlots.compactWaveX(10f + MediaSlots.WAVE_W), 0.001f)
        assertEquals(100f, MediaSlots.expandedWaveX(118f + MediaSlots.WAVE_W), 0.001f)
        assertTrue(MediaSlots.EXPANDED_WAVE_Y > MediaSlots.COMPACT_WAVE_Y)
    }
}
