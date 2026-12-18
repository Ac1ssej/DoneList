package com.donelist.app.domain.engine

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class StreakEngineTest {
    private val first = LocalDate.parse("2025-12-25")
    private fun day(index: Int) = first.plusDays(index.toLong())
    private fun replay(today: Int, vararg dates: Int) =
        StreakEngine.calculate(dates.map(::day).toSet(), day(today))

    @Test fun activityThresholdAndEmptyHistory() {
        assertFalse(StreakEngine.isActive(0, 899))
        assertTrue(StreakEngine.isActive(0, 900))
        assertTrue(StreakEngine.isActive(1, 0))
        assertEquals(StreakResult(0, 0, 0, emptySet()), replay(0))
    }

    @Test fun earnsOnSeventhActiveDayAndCapsAtThree() {
        assertEquals(1, replay(6, *(0..6).toList().toIntArray()).shields)
        assertEquals(StreakResult(35, 35, 3, emptySet()), replay(34, *(0..35).toList().toIntArray()))
    }

    @Test fun crossYearShieldOnlySpentOnceTodayIsActive() {
        val week = (0..6).toList().toIntArray()
        val pending = StreakResult(7, 7, 1, emptySet())
        assertEquals(pending, replay(7, *week))
        assertEquals(pending, replay(8, *week))
        assertEquals(StreakResult(8, 9, 0, setOf(LocalDate.parse("2026-01-01"))), replay(8, *week, 8))
    }

    @Test fun consecutiveMissesRestartWithoutSpending() {
        val week = (0..6).toList().toIntArray()
        assertEquals(StreakResult(7, 0, 1, emptySet()), replay(9, *week))
        assertEquals(StreakResult(9, 2, 1, emptySet()), replay(10, *week, 9, 10))
    }

    @Test fun cannotBorrowShieldFromNextActiveDay() {
        assertEquals(StreakResult(7, 1, 1, emptySet()), replay(7, 0, 1, 2, 3, 4, 5, 7))
    }
}
