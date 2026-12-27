package com.gentastic.isle

import com.gentastic.isle.data.IslandState
import com.gentastic.isle.data.IslandStore
import com.gentastic.isle.data.PriorityOrder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gen: music not playing, no timer, nothing for ~10s -> the
 * island goes EMPTY, exactly like iPhone. The 10s timing lives
 * in IslandPill; these cover the store retirement it triggers. */
class IslandStoreTest {
    @After fun clean() {
        IslandStore.setPriorityOrder(PriorityOrder.DEFAULT)
        IslandStore.dismissTransient()
        IslandStore.removeActivity("media")
        IslandStore.removeActivity("timer")
        IslandStore.removeActivity("live:test")
        IslandStore.expanded.value = false
        IslandStore.minimal.value = false
    }

    @Test fun pausedMediaRetiresToEmptyAndResumeWakes() {
        IslandStore.setActivity(IslandState.Media("Song", "Artist", playing = false))
        assertTrue(IslandStore.state.value is IslandState.Media)
        IslandStore.retireDormant()
        assertEquals(IslandState.Idle, IslandStore.state.value)
        assertNull(IslandStore.secondary.value)
        assertNull(IslandStore.primary.value)
        // Paused refresh (seek) stays empty; resume wakes instantly.
        IslandStore.setActivity(IslandState.Media("Song", "Artist", playing = false, positionMs = 5000))
        assertEquals(IslandState.Idle, IslandStore.state.value)
        IslandStore.setActivity(IslandState.Media("Song", "Artist", playing = true, positionMs = 5000))
        assertTrue(IslandStore.state.value is IslandState.Media)
    }

    @Test fun newTrackWhilePausedWakes() {
        IslandStore.setActivity(IslandState.Media("Song", "Artist", playing = false))
        IslandStore.retireDormant()
        assertEquals(IslandState.Idle, IslandStore.state.value)
        IslandStore.setActivity(IslandState.Media("Next", "Artist", playing = false))
        assertTrue(IslandStore.state.value is IslandState.Media)
    }

    @Test fun playingMediaAndRunningTimerNeverRetire() {
        IslandStore.setActivity(IslandState.Media("Song", "Artist", playing = true))
        IslandStore.setActivity(IslandState.Timer(System.currentTimeMillis() + 60_000))
        IslandStore.retireDormant()
        assertTrue(IslandStore.state.value is IslandState.Timer)
        assertTrue(IslandStore.secondary.value is IslandState.Media)
    }

    @Test fun dormantSecondaryRetiresWithoutTouchingPrimary() {
        IslandStore.setActivity(IslandState.Media("Song", "Artist", playing = false))
        IslandStore.setActivity(IslandState.Timer(System.currentTimeMillis() + 60_000))
        IslandStore.expanded.value = true
        IslandStore.retireDormant()
        assertTrue(IslandStore.state.value is IslandState.Timer)
        assertNull(IslandStore.secondary.value)
        assertTrue(IslandStore.expanded.value)
    }

    @Test fun pausedTimerAndFinishedLiveRetire() {
        IslandStore.setActivity(IslandState.Timer(0L, paused = true, remainingMs = 60_000))
        IslandStore.retireDormant()
        assertEquals(IslandState.Idle, IslandStore.state.value)
        IslandStore.setActivity(IslandState.Live("Download", "Done", progress = 100, key = "live:test"))
        IslandStore.retireDormant()
        assertEquals(IslandState.Idle, IslandStore.state.value)
    }

    @Test fun peekOverRetiredReturnsToEmpty() {
        IslandStore.setActivity(IslandState.Media("Song", "Artist", playing = false))
        IslandStore.retireDormant()
        val peek = IslandState.Peek("App", "hi")
        IslandStore.showTransient(peek)
        assertEquals(peek, IslandStore.state.value)
        IslandStore.dismissTransient(peek)
        assertEquals(IslandState.Idle, IslandStore.state.value)
    }

    @Test fun priorityOrderRanksAndSwipeCyclesInOrder() {
        IslandStore.setActivity(IslandState.Media("Song", "Artist", playing = true))
        IslandStore.setActivity(IslandState.Timer(System.currentTimeMillis() + 60_000))
        // Default: timer over media.
        assertTrue(IslandStore.state.value is IslandState.Timer)
        // Swipe cycles to media and back, pinned either way.
        IslandStore.focusNext(1)
        assertTrue(IslandStore.state.value is IslandState.Media)
        IslandStore.focusNext(1)
        assertTrue(IslandStore.state.value is IslandState.Timer)
        IslandStore.clearFocus()
        // Custom order: media first wins without any swipe.
        IslandStore.setPriorityOrder(
            listOf("media", "timer", "call", "recording", "flashlight", "live"))
        assertTrue(IslandStore.state.value is IslandState.Media)
        assertEquals("media", IslandStore.primary.value?.category)
    }

    @Test fun genericMediaPostNeverOverwritesGoodMetadata() {
        IslandStore.setActivity(IslandState.Media(
            "Real Title", "Real Artist", playing = true,
            pkg = "com.example.player", durationMs = 200_000))
        IslandStore.setActivity(IslandState.Media(
            "", "", playing = true, pkg = "com.example.player"))
        val m = IslandStore.state.value as IslandState.Media
        assertEquals("Real Title", m.title)
        assertEquals("Real Artist", m.artist)
        assertEquals(200_000L, m.durationMs)
    }

    @Test fun peekQueuesBehindBannerAndPromotes() {
        val banner = IslandState.Alert("Do Not Disturb", "On", kind = "dnd")
        val peek = IslandState.Peek("App", "hi", key = "peek:1")
        IslandStore.showTransient(banner)
        IslandStore.showTransient(peek)
        assertEquals(banner, IslandStore.state.value)
        assertTrue(IslandStore.isQueuedTransient("peek:1"))
        IslandStore.dismissTransient(banner)
        assertEquals(peek, IslandStore.state.value)
        IslandStore.dismissTransient(peek)
    }

    @Test fun endedActivityStaysEndedAcrossReposts() {
        val live = IslandState.Live("Delivery", "Arriving",
            pkg = "com.example.food", key = "live:test")
        IslandStore.setActivity(live)
        IslandStore.endActivity("live:test")
        assertEquals(IslandState.Idle, IslandStore.state.value)
        // Identical re-post (rescan) stays ended.
        IslandStore.setActivity(live)
        assertEquals(IslandState.Idle, IslandStore.state.value)
        // Source removal clears suppression; a new one shows.
        IslandStore.removeActivity("live:test")
        IslandStore.setActivity(live)
        assertTrue(IslandStore.state.value is IslandState.Live)
    }

    @Test fun recordingElapsedSurvivesReposts() {
        val start = System.currentTimeMillis() - 42_000
        IslandStore.setActivity(IslandState.Recording(0, startedAtMs = start))
        IslandStore.setActivity(IslandState.Recording(0,
            startedAtMs = System.currentTimeMillis()))
        val r = IslandStore.state.value as IslandState.Recording
        assertEquals(start, r.startedAtMs)
        IslandStore.removeActivity("recording")
    }

    @Test fun priorityOrderParseIsLossless() {
        assertEquals(PriorityOrder.DEFAULT, PriorityOrder.parse(null))
        assertEquals(PriorityOrder.DEFAULT, PriorityOrder.parse("junk,,call"))
        val custom = listOf("live", "media", "timer", "call", "recording", "flashlight")
        assertEquals(custom, PriorityOrder.parse(PriorityOrder.serialize(custom)))
    }
}
