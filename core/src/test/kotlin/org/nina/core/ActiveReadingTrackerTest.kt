package org.nina.core

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ActiveReadingTrackerTest {
    private var now = 0L
    private fun tracker() = ActiveReadingTracker("book", "device", 1_000, inactivityTimeoutMillis = 300_000) { now }

    @Test fun `idle timeout retrospectively discards time since last interaction`() {
        val tracker = tracker()
        now = 60_000
        tracker.activity(.2)
        now = 120_000
        assertEquals(120_000, tracker.checkpoint(121_000).activeMillis)
        now = 360_000
        assertEquals(60_000, tracker.checkpoint(361_000).activeMillis)
        tracker.activity(.3)
        now = 370_000
        assertEquals(70_000, tracker.finish(371_000).activeMillis)
    }

    @Test fun `background and screen off time never counts`() {
        val tracker = tracker()
        now = 10_000
        tracker.setScreenOn(false)
        now = 20_000
        tracker.setForeground(false)
        now = 30_000
        tracker.setScreenOn(true)
        now = 40_000
        tracker.setForeground(true)
        now = 45_000
        val session = tracker.finish(46_000)
        assertEquals(15_000, session.activeMillis)
        assertEquals(session, tracker.finish(99_000))
    }

    @Test fun `wall and monotonic rollback do not manufacture duration or change stable session id`() {
        val tracker = tracker()
        now = 5_000
        val first = tracker.checkpoint(6_000)
        now = 2_000
        val second = tracker.checkpoint(500)
        now = 6_000
        val last = tracker.finish(1_000)
        assertEquals(first.id, second.id)
        assertEquals(first.id, last.id)
        assertEquals(6_000, last.activeMillis)
        assertTrue(last.endedAt >= first.endedAt)
    }

    @Test fun `checkpoints are cumulative and do not commit idle interval`() {
        val tracker = tracker()
        now = 100_000
        assertEquals(100_000, tracker.checkpoint(101_000).activeMillis)
        now = 200_000
        assertEquals(200_000, tracker.checkpoint(201_000).activeMillis)
        now = 300_000
        assertEquals(0, tracker.checkpoint(301_000).activeMillis)
    }

    @Test fun `live checkpoints are provisional and finish finalizes the same session identity`() {
        val tracker = tracker()
        now = 10_000
        val live = tracker.checkpoint(11_000)
        assertFalse(live.finalized)
        now = 20_000
        val ended = tracker.finish(21_000)
        assertTrue(ended.finalized)
        assertEquals(live.id, ended.id)
        assertEquals(20_000, ended.activeMillis)
        assertEquals(ended, tracker.checkpoint(99_000))
        assertEquals(ended, tracker.finish(99_000))
        val legacy = Json.decodeFromString<ReadingSession>("""{"id":"legacy","activeMillis":123}""")
        assertTrue(legacy.finalized)
        assertEquals(123L, legacy.activeMillis)
    }
}
