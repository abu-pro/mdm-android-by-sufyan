package com.sufyan.mdm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** Feature Round: the scheduler's next-trigger computation (C3). */
class SchedulerTest {

    private fun at(dayOffset: Int, hour: Int, minute: Int): Long {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, dayOffset)
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    @Test
    fun laterTodayStaysToday() {
        val now = at(0, 1, 0)
        assertEquals(at(0, 2, 30), Scheduler.nextTriggerMillis(2, 30, now))
    }

    @Test
    fun earlierTodayRollsToTomorrow() {
        val now = at(0, 3, 0)
        assertEquals(at(1, 2, 30), Scheduler.nextTriggerMillis(2, 30, now))
    }

    @Test
    fun exactlyNowRollsToTomorrow() {
        val now = at(0, 2, 30)
        val next = Scheduler.nextTriggerMillis(2, 30, now)
        assertTrue(next > now)
        assertEquals(at(1, 2, 30), next)
    }
}
