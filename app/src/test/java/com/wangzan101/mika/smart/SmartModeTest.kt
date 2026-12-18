package com.wangzan101.mika.smart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartModeTest {

    @Test fun durationParseRoundTripsAndFallsBackToTenMinutes() {
        for (duration in SmartModeDuration.entries) {
            assertEquals(duration, SmartModeDuration.parse(duration.storageValue))
        }
        assertEquals(SmartModeDuration.FIVE, SmartModeDuration.parse(" 5 "))
        assertEquals(SmartModeDuration.DEFAULT, SmartModeDuration.parse(null))
        assertEquals(SmartModeDuration.DEFAULT, SmartModeDuration.parse("forever"))
        assertEquals(10, SmartModeDuration.DEFAULT.minutes ?: -1)
    }

    @Test fun defaultIsOffWithNoDeadline() {
        val state = SmartModeState()
        assertFalse(state.enabled)
        assertNull(state.activeUntil)
        assertFalse(state.expired(1_000L))
        assertNull(state.countdown(1_000L))
    }

    @Test fun startUsesDurationForActiveUntil() {
        val now = 1_000_000L
        val timed = SmartModeState().start(now)
        assertTrue(timed.enabled)
        assertEquals(now + 10 * 60_000L, timed.activeUntil)
        assertEquals("10:00", timed.countdown(now))
        assertEquals("9:01", timed.countdown(now + 59_000L))

        val untilOff = SmartModeState(duration = SmartModeDuration.UNTIL_OFF).start(now)
        assertTrue(untilOff.enabled)
        assertNull(untilOff.activeUntil)
        assertNull(untilOff.countdown(now))
        assertFalse(untilOff.expired(now + 10_000_000_000L))
    }

    @Test fun expiredAtDeadlineAndAfter() {
        val now = 2_000_000L
        val state = SmartModeState(duration = SmartModeDuration.FIVE).start(now)
        val deadline = now + 5 * 60_000L
        assertFalse(state.expired(deadline - 1))
        assertTrue(state.expired(deadline))
        assertTrue(state.expired(deadline + 1))
        assertEquals("0:00", state.countdown(deadline))
    }

    @Test fun changingDurationWhileOnResetsDeadlineAndWhileOffOnlyStoresIt() {
        val now = 3_000_000L
        val on = SmartModeState(duration = SmartModeDuration.TEN).start(now)
        val changed = on.withDuration(SmartModeDuration.THIRTY, now + 10_000L)
        assertTrue(changed.enabled)
        assertEquals(SmartModeDuration.THIRTY, changed.duration)
        assertEquals(now + 10_000L + 30 * 60_000L, changed.activeUntil)

        val untilOff = changed.withDuration(SmartModeDuration.UNTIL_OFF, now)
        assertTrue(untilOff.enabled)
        assertNull(untilOff.activeUntil)

        val off = SmartModeState().withDuration(SmartModeDuration.FIVE, now)
        assertFalse(off.enabled)
        assertNull(off.activeUntil)
        assertEquals(SmartModeDuration.FIVE, off.duration)
    }

    @Test fun stopClearsDeadlineAndKeepsDuration() {
        val now = 4_000_000L
        val stopped = SmartModeState(duration = SmartModeDuration.FIFTEEN).start(now).stop()
        assertFalse(stopped.enabled)
        assertNull(stopped.activeUntil)
        assertEquals(SmartModeDuration.FIFTEEN, stopped.duration)
    }

    @Test fun countdownRoundsUpAndNeverShowsNegative() {
        assertEquals("0:00", formatSmartCountdown(0L))
        assertEquals("0:01", formatSmartCountdown(1L))
        assertEquals("0:01", formatSmartCountdown(1_000L))
        assertEquals("0:02", formatSmartCountdown(1_001L))
        assertEquals("1:00", formatSmartCountdown(59_100L))
        assertEquals("15:00", formatSmartCountdown(15 * 60_000L))
        assertEquals("0:00", formatSmartCountdown(-50L))
    }
}
