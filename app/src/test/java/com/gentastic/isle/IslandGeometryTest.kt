package com.gentastic.isle

import com.gentastic.isle.data.IslandGeom
import com.gentastic.isle.data.IslandState
import com.gentastic.isle.data.IslandWindowGeometry
import com.gentastic.isle.data.LockPillPolicy
import com.gentastic.isle.data.TimerDisplay
import com.gentastic.isle.data.TimerTapPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Centre anchoring, countdown display and lockscreen policy:
 * the pure arithmetic behind the window frames. */
class IslandGeometryTest {

    @Test fun centreIsExactAtEveryTierWidth() {
        val centre = 540.4f
        for (width in listOf(49, 184, 311, 312, 371, 1079, 1080)) {
            val frame = IslandWindowGeometry.frame(centre, -60, width, 200)
            assertEquals(540, frame.centreX)
            assertEquals(0, frame.width % 2)
            assertEquals(frame.centreX - frame.width / 2, frame.x)
        }
    }

    @Test fun openingAndClosingShareOneCentre() {
        val compact = IslandWindowGeometry.frame(540f, -60, 500, 200)
        val expanded = IslandWindowGeometry.frame(540f, -60, 1076, 560)
        // Growth is immediate and centred on the same point.
        val grown = IslandWindowGeometry.immediate(compact, expanded)
        assertEquals(expanded, grown)
        // Closing keeps the room until the morph settles, still
        // centred, then shrinks to the compact frame.
        val closing = IslandWindowGeometry.immediate(expanded, compact)
        assertEquals(expanded.width, closing.width)
        assertEquals(540, closing.centreX)
        assertTrue(IslandWindowGeometry.needsShrink(closing, compact))
        assertFalse(IslandWindowGeometry.needsShrink(compact, expanded))
    }

    @Test fun nearFullWidthFrameIsNotClampedInsideDisplay() {
        // Anchor near the edge: x may go negative rather than
        // the frame being pushed inside and shifting the shell.
        val frame = IslandWindowGeometry.frame(120f, 0, 1076, 200)
        assertEquals(120, frame.centreX)
        assertTrue(frame.x < 0)
    }

    @Test fun clampedFrameKeepsCentreWhenItFits() {
        val frame = IslandWindowGeometry.clampedFrame(
            540f, 0, 900, 160, displayWidthPx = 1080)
        assertEquals(540, frame.centreX)
        val capped = IslandWindowGeometry.clampedFrame(
            540f, 0, 1400, 160, displayWidthPx = 1080)
        assertEquals(1080, capped.width)
        assertEquals(0, capped.x)
        assertEquals(540, capped.centreX)
    }

    @Test fun countdownFloorsLikeTheChronometer() {
        assertEquals(5L, TimerDisplay.floorSeconds(5_900))
        assertEquals(5L, TimerDisplay.floorSeconds(5_000))
        assertEquals(4L, TimerDisplay.floorSeconds(4_999))
        assertEquals(0L, TimerDisplay.floorSeconds(999))
        assertEquals(0L, TimerDisplay.floorSeconds(0))
        assertEquals("0:05", TimerDisplay.format(5_900))
        assertEquals("1:05", TimerDisplay.format(65_900))
        assertEquals("1:01:05", TimerDisplay.format(3_665_900))
    }

    @Test fun tickLandsOnTheEndTimeSecondBoundary() {
        val endsAt = 100_000L
        // 5.9s remaining: next change when remaining crosses
        // 5.0s, just past the boundary, not a fixed second on.
        assertEquals(901L, TimerDisplay.nextTickDelayMs(endsAt, 94_100))
        assertEquals(1L, TimerDisplay.nextTickDelayMs(endsAt, 95_000))
        assertEquals(1000L, TimerDisplay.nextTickDelayMs(endsAt, 94_001))
        assertEquals(0L, TimerDisplay.nextTickDelayMs(endsAt, 100_000))
        // After each tick the floored display has dropped by one.
        var now = 94_100L
        var shown = TimerDisplay.floorSeconds(endsAt - now)
        repeat(5) {
            now += TimerDisplay.nextTickDelayMs(endsAt, now)
            val next = TimerDisplay.floorSeconds(endsAt - now)
            assertEquals(shown - 1, next)
            shown = next
        }
    }

    @Test fun lockPillPadlockShowsWhileLockedUnlessDismissed() {
        val timer = IslandState.Timer(System.currentTimeMillis() + 60_000)
        assertTrue(LockPillPolicy.shouldShow(true, false, timer))
        assertTrue(LockPillPolicy.shouldShow(true, false, null))
        assertTrue(LockPillPolicy.shouldShow(
            true, false, IslandState.Idle))
        assertFalse(LockPillPolicy.shouldShow(true, true, timer))
        assertFalse(LockPillPolicy.shouldShow(false, false, timer))
    }

    @Test fun compactTimerTapFallbackOnlyWithoutARoute() {
        assertTrue(TimerTapPolicy.shouldOpenClockFallback(
            compact = true, hasOpenIntent = false,
            packageLaunchable = false))
        assertFalse(TimerTapPolicy.shouldOpenClockFallback(
            compact = true, hasOpenIntent = true,
            packageLaunchable = false))
        assertFalse(TimerTapPolicy.shouldOpenClockFallback(
            compact = true, hasOpenIntent = false,
            packageLaunchable = true))
        // Hold expands and minimal restores: no clock fallback.
        assertFalse(TimerTapPolicy.shouldOpenClockFallback(
            compact = false, hasOpenIntent = false,
            packageLaunchable = false))
    }

    @Test fun calibrationExtremesStayOnScreen() {
        assertTrue(IslandGeom.pillHeightDp(19f, 2.2f) <= 56f)
        val (w, h) = IslandGeom.idleSizeDp("camera", 19f, 19f,
            2.2f, 2.2f, "capsule", true)
        assertTrue(w <= 320f); assertTrue(h <= 56f)
        assertTrue(IslandGeom.compactWidthDp(19f, 2.2f, 360f) <= 0.58f * 360f + 1f)
    }
}
