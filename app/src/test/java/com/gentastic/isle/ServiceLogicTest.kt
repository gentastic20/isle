package com.gentastic.isle

import android.app.usage.UsageEvents
import com.gentastic.isle.data.Foreground
import com.gentastic.isle.data.ForegroundArbiter
import com.gentastic.isle.data.TimerEndPolicy
import com.gentastic.isle.data.TouchGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Service-layer logic: timer end resolution across alternate
 * posts, touch-gate geometry, and the foreground latch. */
class ServiceLogicTest {

    private val now = 1_000_000L
    private val id = TimerEndPolicy.identity("com.clock", "Timer")

    @Test fun identityIgnoresCountdownTextAndCase() {
        assertEquals(
            TimerEndPolicy.identity("Com.Clock", "Pasta 14:56"),
            TimerEndPolicy.identity("com.clock", "pasta"))
    }

    @Test fun snapshotNeverPushesKnownEndLaterFromAnySource() {
        // Alternate post re-parsing frozen text 20s later
        // computes an end 20s later; it must not move.
        val r = TimerEndPolicy.resolve(
            prevEndsAtMs = now + 600_000, prevPaused = false,
            prevRemainingMs = 0, prevIdentity = id,
            identity = id, newEndsAtMs = now + 620_000,
            exact = false, paused = false, freshPost = false,
            nowMs = now)
        assertEquals(now + 600_000, r.endsAtMs)
    }

    @Test fun snapshotMayMoveEndEarlierOrEstablishIt() {
        val earlier = TimerEndPolicy.resolve(
            now + 600_000, false, 0, id, id,
            now + 540_000, exact = false, paused = false,
            freshPost = true, nowMs = now)
        assertEquals(now + 540_000, earlier.endsAtMs)
        val established = TimerEndPolicy.resolve(
            0, false, 0, null, id,
            now + 540_000, exact = false, paused = false,
            freshPost = false, nowMs = now)
        assertEquals(now + 540_000, established.endsAtMs)
    }

    @Test fun exactEndValidatedBeforeMovingKnownEnd() {
        // Same timer, real extension: accepted.
        val extended = TimerEndPolicy.resolve(
            now + 600_000, false, 0, id, id,
            now + 660_000, exact = true, paused = false,
            freshPost = true, nowMs = now)
        assertEquals(now + 660_000, extended.endsAtMs)
        // Within tolerance: snaps to the known end.
        val jitter = TimerEndPolicy.resolve(
            now + 600_000, false, 0, id, id,
            now + 601_000, exact = true, paused = false,
            freshPost = false, nowMs = now)
        assertEquals(now + 600_000, jitter.endsAtMs)
        // Past or absurd exact values never replace knowledge.
        val past = TimerEndPolicy.resolve(
            now + 600_000, false, 0, id, id,
            now - 5_000, exact = true, paused = false,
            freshPost = true, nowMs = now)
        assertEquals(now + 600_000, past.endsAtMs)
        val absurd = TimerEndPolicy.resolve(
            now + 600_000, false, 0, id, id,
            now + 48 * 3600_000L, exact = true, paused = false,
            freshPost = true, nowMs = now)
        assertEquals(now + 600_000, absurd.endsAtMs)
    }

    @Test fun unknownNeverErasesKnownFutureEnd() {
        val r = TimerEndPolicy.resolve(
            now + 600_000, false, 0, id, id,
            0, exact = false, paused = false,
            freshPost = false, nowMs = now)
        assertEquals(now + 600_000, r.endsAtMs)
        // A different timer with no end does not inherit it.
        val other = TimerEndPolicy.resolve(
            now + 600_000, false, 0, id,
            TimerEndPolicy.identity("com.clock", "Eggs"),
            0, exact = false, paused = false,
            freshPost = true, nowMs = now)
        assertEquals(0L, other.endsAtMs)
    }

    @Test fun pausedRemainingNotInflatedByRescan() {
        val rescan = TimerEndPolicy.resolve(
            now + 300_000, true, 300_000, id, id,
            now + 420_000, exact = false, paused = true,
            freshPost = false, nowMs = now)
        assertEquals(300_000L, rescan.remainingMs)
        // A fresh post (minute added while paused) may raise it.
        val fresh = TimerEndPolicy.resolve(
            now + 300_000, true, 300_000, id, id,
            now + 360_000, exact = false, paused = true,
            freshPost = true, nowMs = now)
        assertEquals(360_000L, fresh.remainingMs)
        // Paused with nothing known stays unknown, not 0:00.
        val unknown = TimerEndPolicy.resolve(
            0, false, 0, null, id, 0, exact = false,
            paused = true, freshPost = true, nowMs = now)
        assertEquals(0L, unknown.endsAtMs)
        assertEquals(0L, unknown.remainingMs)
    }

    @Test fun touchGateCentrePinsIdleAndIncludesPrivacy() {
        // Idle shell shorter than the pill band: centre-pinned
        // vertically, not top-pinned.
        val rects = TouchGate.rects(
            frameWidthPx = 400, shellWPx = 60, shellHPx = 60,
            pillHPx = 110, topPx = 66, bubbleWPx = null,
            bubbleGapPx = 18, bubbleHitPadPx = 18,
            privacyOutside = true, privacyCirclePx = 84,
            privacyOffsetPx = 84, padPx = 6)
        assertEquals(200 - 30 - 6, rects.shell.left)
        assertEquals(66 + 25 - 6, rects.shell.top)
        // Privacy circle centre right of the shell edge.
        val privacy = rects.privacy!!
        assertTrue(privacy.contains(200 + 30 + 84, 66 + 55))
        assertTrue(rects.contains(200, 66 + 55))
        assertFalse(rects.contains(10, 66 + 55))
    }

    @Test fun touchGateBubbleSpansTravelAndUnionCoversMorph() {
        val compact = TouchGate.rects(
            600, 400, 110, 110, 66, bubbleWPx = 110,
            bubbleGapPx = 18, bubbleHitPadPx = 18,
            privacyOutside = false, privacyCirclePx = 84,
            privacyOffsetPx = 0, padPx = 6)
        // Bubble travel span starts inside the shell edge.
        assertTrue(compact.bubble!!.left < 300 + 200)
        assertTrue(compact.contains(300 + 200 + 18 + 55, 66 + 55))
        val idle = TouchGate.rects(
            600, 60, 60, 110, 66, bubbleWPx = null,
            bubbleGapPx = 18, bubbleHitPadPx = 18,
            privacyOutside = false, privacyCirclePx = 84,
            privacyOffsetPx = 0, padPx = 6)
        val union = compact.union(idle)
        // Morph union: both the wide shell and the idle shell
        // area are island; far pad is not.
        assertTrue(union.contains(300 - 190, 66 + 55))
        assertTrue(union.contains(300, 66 + 55))
        assertFalse(union.contains(20, 66 + 55))
        assertFalse(idle.contains(300 - 190, 66 + 55))
    }

    @Test fun foregroundLatchClearsOnPauseOfLatchedPackage() {
        val resumed = Foreground.Event(
            UsageEvents.Event.ACTIVITY_RESUMED, "com.clock", now)
        val latched = Foreground.reduce(
            Foreground.Snapshot(null), listOf(resumed), now)
        assertEquals("com.clock", latched.pkg)
        val paused = Foreground.reduce(latched, listOf(
            Foreground.Event(
                UsageEvents.Event.ACTIVITY_PAUSED,
                "com.clock", now + 1000)), now + 1000)
        assertNull(paused.pkg)
        // Another package pausing does not clear the latch.
        val kept = Foreground.reduce(latched, listOf(
            Foreground.Event(
                UsageEvents.Event.ACTIVITY_PAUSED,
                "com.other", now + 1000)), now + 1000)
        assertEquals("com.clock", kept.pkg)
        // Pause then launcher resume in one batch: launcher.
        val home = Foreground.reduce(latched, listOf(
            Foreground.Event(
                UsageEvents.Event.ACTIVITY_PAUSED,
                "com.clock", now + 1000),
            Foreground.Event(
                UsageEvents.Event.ACTIVITY_RESUMED,
                "com.launcher", now + 1100)), now + 1100)
        assertEquals("com.launcher", home.pkg)
    }

    @Test fun foregroundLatchTtlAndScreenOff() {
        val latched = Foreground.Snapshot("com.maps", now, now)
        assertFalse(Foreground.needsReseed(
            latched, now + Foreground.TTL_MS - 1))
        assertTrue(Foreground.needsReseed(
            latched, now + Foreground.TTL_MS + 1))
        // Unknown never needs a reseed and never suppresses.
        assertFalse(Foreground.needsReseed(
            Foreground.Snapshot(null), now + 999_999_999L))
        val off = Foreground.reduce(latched, listOf(
            Foreground.Event(
                UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                "android", now + 1000)), now + 1000)
        assertNull(off.pkg)
    }
}

class ForegroundArbiterTest {
    @org.junit.Test fun usageNeverFightsAccessibility() {
        val d = ForegroundArbiter.decide(
            ForegroundArbiter.Source.USAGE, "com.music", "com.launcher",
            accessibilityConnected = true, lastAccessibilityMs = 1000,
            nowMs = 5000, activityPkgs = setOf("com.music"))
        org.junit.Assert.assertFalse(d.accept)
    }
    @org.junit.Test fun usageHealsAfterLongSilence() {
        val d = ForegroundArbiter.decide(
            ForegroundArbiter.Source.USAGE, "com.music", null,
            accessibilityConnected = true, lastAccessibilityMs = 0,
            nowMs = 120_000, activityPkgs = setOf("com.music"))
        org.junit.Assert.assertTrue(d.accept)
        org.junit.Assert.assertEquals(260L, d.settleMs)
    }
    @org.junit.Test fun transientPackagesSettleLongest() {
        val d = ForegroundArbiter.decide(
            ForegroundArbiter.Source.ACCESSIBILITY,
            "com.android.launcher3", "com.music",
            accessibilityConnected = true, lastAccessibilityMs = 0,
            nowMs = 1000, activityPkgs = setOf("com.music"))
        org.junit.Assert.assertTrue(d.accept)
        org.junit.Assert.assertTrue(d.settleMs >= 200L)
    }
    @org.junit.Test fun emptyReseedNeverClearsLatch() {
        val cur = Foreground.Snapshot("com.music")
        org.junit.Assert.assertEquals(cur,
            ForegroundArbiter.heal(cur, Foreground.Snapshot(null)))
        org.junit.Assert.assertEquals(cur,
            ForegroundArbiter.heal(cur, null))
    }
    @org.junit.Test fun samePackageIsNoOp() {
        val d = ForegroundArbiter.decide(
            ForegroundArbiter.Source.ACCESSIBILITY, "com.music",
            "com.music", accessibilityConnected = true,
            lastAccessibilityMs = 0, nowMs = 1000,
            activityPkgs = emptySet())
        org.junit.Assert.assertFalse(d.accept)
    }
}
