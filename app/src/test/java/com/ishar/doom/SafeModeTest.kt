package com.ishar.doom

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeModeTest {

    @Test
    fun threeCrashesInWindowEnterSafeMode() {
        val now = 1_000_000L
        val times = listOf(now - 10_000L, now - 20_000L, now - 30_000L)
        assertTrue(CrashCounter.shouldEnterSafeMode(times, now))
    }

    @Test
    fun twoCrashesDoNotEnterSafeMode() {
        val now = 1_000_000L
        assertFalse(CrashCounter.shouldEnterSafeMode(listOf(now - 10_000L, now - 20_000L), now))
        assertFalse(CrashCounter.shouldEnterSafeMode(emptyList(), now))
    }

    @Test
    fun oldCrashesDoNotCount() {
        val now = 1_000_000L
        // Two recent crashes plus one from 61 s ago: still only two in the window.
        val times = listOf(now - 10_000L, now - 20_000L, now - 61_000L)
        assertFalse(CrashCounter.shouldEnterSafeMode(times, now))
    }

    @Test
    fun prunedTimesDropsOldCrashes() {
        val now = 1_000_000L
        val times = listOf(now - 10_000L, now - 61_000L, now - 120_000L)
        assertEquals(listOf(now - 10_000L), CrashCounter.prunedTimes(times, now))
    }
}
