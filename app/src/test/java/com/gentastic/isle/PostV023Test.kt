package com.gentastic.isle

import com.gentastic.isle.data.ForegroundArbiter
import com.gentastic.isle.data.IslandGeom
import com.gentastic.isle.data.IslandState
import com.gentastic.isle.data.IslandStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Post-v0.23 batch: fit bounds, asymmetric touch window,
 * ringing focus guard, foreground settle. */
class PostV023Test {

    @Test fun fitHugsRoundHoleNotStatusStrip() {
        // S24-shaped report: 19.3 x 34.3 strip, round lens.
        val (w, h) = IslandGeom.idleSizeDp(
            "camera", 19.3f, 34.3f, 1f, 1f, "circle", false)
        assertEquals(21.3f, w, 0.01f)
        assertEquals(21.3f, h, 0.01f)
        // Pill height follows the lens, not the strip.
        assertEquals(36.7f, IslandGeom.pillHeightDp(19.3f, 1f), 0.01f)
    }

    @Test fun windowIsSymmetricCentrePinned() {
        val extra = IslandGeom.rightExtraDp(36.7f, false)
        val win = IslandGeom.windowWidthDp(170f, extra)
        // Symmetric: shell centre == window centre at every tier,
        // so a window resize can never shift the shell sideways.
        assertEquals(170f + 2f * extra + 12f, win, 0.01f)
        assertEquals(0f, IslandGeom.shellCentreOffsetDp(extra), 0.01f)
    }

    @Test fun expandedAndCompactDimensions() {
        assertEquals(336f, IslandGeom.expandedWidthDp(360f), 0.01f)
        assertTrue(IslandGeom.compactWidthDp(19f, 1f, 360f) < 190f)
        assertEquals(242.64f, IslandGeom.systemPillWidthDp("silent", 360f), 0.1f)
        assertEquals(168f, IslandGeom.mapsCompactWidthDp(21f), 0.01f)
    }

    @Test fun ringingNeverCollapsesOnOutsideTap() {
        IslandStore.setActivity(IslandState.Ringing("Timer"))
        assertTrue(IslandStore.state.value is IslandState.Ringing)
        assertTrue(IslandStore.expanded.value)
        assertFalse(IslandStore.collapseExpanded())
        assertTrue(IslandStore.expanded.value)
        IslandStore.removeActivity("ringing")
    }

    @Test fun foregroundSettlesAreShort() {
        val d = ForegroundArbiter.decide(
            ForegroundArbiter.Source.ACCESSIBILITY,
            "com.example.maps", "com.example.launcher",
            true, 1000L, 1100L, setOf("com.example.maps"))
        assertTrue(d.accept)
        assertTrue(d.settleMs <= 60L)
        val show = ForegroundArbiter.decide(
            ForegroundArbiter.Source.ACCESSIBILITY,
            "com.example.launcher", "com.example.maps",
            true, 1000L, 1100L, setOf("com.example.maps"))
        assertTrue(show.settleMs <= 240L)
    }
}
