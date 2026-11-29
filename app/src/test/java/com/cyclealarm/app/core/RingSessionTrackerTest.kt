package com.cyclealarm.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RingSessionTrackerTest {

    private fun session(id: Int, kind: String = "CYCLE") =
        RingSessionTracker.Session(kind = kind, alarmId = id, ringEventId = id.toLong() * 10)

    @Test
    fun `simultaneous alarms are all tracked`() {
        val tracker = RingSessionTracker()
        assertEquals(1, tracker.add(session(1)))
        assertEquals(2, tracker.add(session(2)))
        assertEquals(2, tracker.size())
        assertEquals(listOf(1, 2), tracker.snapshot().map { it.alarmId })
    }

    @Test
    fun `restarting the same alarm replaces instead of duplicating`() {
        val tracker = RingSessionTracker()
        tracker.add(session(1))
        assertEquals(1, tracker.add(session(1)))
        assertEquals(1, tracker.size())
    }

    @Test
    fun `drain returns every session once and clears`() {
        val tracker = RingSessionTracker()
        tracker.add(session(1))
        tracker.add(session(2))
        val drained = tracker.drain()
        assertEquals(listOf(1, 2), drained.map { it.alarmId })
        assertEquals(0, tracker.size())
        assertTrue(tracker.drain().isEmpty())
    }

    @Test
    fun `different kinds with same id do not collide`() {
        val tracker = RingSessionTracker()
        tracker.add(session(1, "CYCLE"))
        assertEquals(2, tracker.add(session(1, "DATE")))
        assertEquals(2, tracker.size())
    }
}
