package com.gentastic.isle

import com.gentastic.isle.data.IslandState
import com.gentastic.isle.data.IslandStore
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
}
