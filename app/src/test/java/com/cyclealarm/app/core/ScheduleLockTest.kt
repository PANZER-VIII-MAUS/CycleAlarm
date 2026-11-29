package com.cyclealarm.app.core

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduleLockTest {

    @Test
    fun `nested acquisition in the same coroutine does not deadlock`() = runBlocking {
        // 0.6.14 死锁回归：VM 持锁 → syncPlans → resyncAll 再次 withLock
        val value = withTimeout(2_000) {
            ScheduleLock.withLock {
                ScheduleLock.withLock { 1 } + 41
            }
        }
        assertEquals(42, value)
    }

    @Test
    fun `sequential acquisitions work`() = runBlocking {
        assertEquals(1, withTimeout(2_000) { ScheduleLock.withLock { 1 } })
        assertEquals(2, withTimeout(2_000) { ScheduleLock.withLock { 2 } })
    }
}
