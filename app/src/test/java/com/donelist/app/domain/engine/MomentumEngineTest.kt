package com.donelist.app.domain.engine

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class MomentumEngineTest {
    private val today = LocalDate.parse("2026-01-31")
    private fun day(ago: Int, score: Int, count: Int = 1, seconds: Long = 0) =
        ActivityDay(today.minusDays(ago.toLong()).toString(), score, count, seconds)
    private fun result(rows: List<ActivityDay>) = MomentumEngine.calculate(today, rows)

    @Test fun shortInactiveDaysEarnOnlyTheirScoreAndMissingDaysCountAsZero() {
        val m = result(listOf(day(0, 4, 0, 840), day(6, 1, 0, 60), day(7, 7, 0),
            day(29, 18, 0), day(30, 10, 0), day(-1, 100)))
        assertEquals(4, m.todayScore)
        assertEquals(5 / 7.0, m.weeklyAvg, 0.0)
        assertEquals(1.0, m.monthlyAvg, 0.0)
        assertEquals(40L, m.totalGrowthXp)
        assertEquals(0L, m.bonusXp)
        assertEquals(0L, result(emptyList()).totalGrowthXp)
    }

    @Test fun streakBonusesRoundDailyAndNeverBorrowYesterday() {
        val three = (1..3).map { day(it, 60) }
        val idle = result(three)
        assertEquals(3, idle.displayHighEnergyStreak)
        assertEquals(1.0, idle.todayMultiplier, 0.0)
        assertEquals(236L, idle.totalGrowthXp)
        assertEquals(11L, idle.bonusXp)
        val low = result(three + day(0, 30))
        assertEquals(281L, low.totalGrowthXp)
        assertEquals(1.0, low.todayMultiplier, 0.0)
        assertEquals(1.15, result((0..2).map { day(it, 60) }).todayMultiplier, 0.0)
        assertEquals(1.35, result((0..6).map { day(it, 60) }).todayMultiplier, 0.0)
    }

    @Test fun windowsIncludeTodayAndCapAtOneAndAHalf() {
        fun days(n: Int, score: Int) = result((0 until n).map { day(it, score) })
        assertEquals(1.10, days(7, 55).todayMultiplier, 0.0)
        assertEquals(1.40, days(7, 70).todayMultiplier, 0.0)
        assertEquals(1.10, days(30, 50).todayMultiplier, 0.0)
        assertEquals(1.50, days(30, 100).todayMultiplier, 0.0)
        assertEquals(30, days(30, 100).displayHighEnergyStreak)
    }

    @Test fun displayedBonusesExplainTheActualMultiplierEvenOnEmptyDays() {
        val past = (1..30).map { day(it, 90) }
        with(result(past)) {
            assertEquals(30, displayHighEnergyStreak)
            assertEquals(0, streakBonus + weekBonus + monthBonus)
        }
        with(result(past + day(0, 80))) {
            assertEquals(25, streakBonus)
            assertEquals(15, weekBonus)
            assertEquals(10, monthBonus)
            assertEquals(todayMultiplier, 1 + (streakBonus + weekBonus + monthBonus) / 100.0, 0.0)
        }
    }

    @Test fun shieldProtectsActivityButDoesNotExtendHighEnergy() {
        val days = (2..8).map { day(it, 80) } + day(0, 80)
        val active = days.map { LocalDate.parse(it.dateKey) }.toSet()
        assertEquals(setOf(today.minusDays(1)), StreakEngine.calculate(active, today).protectedDates)
        assertEquals(1, result(days).displayHighEnergyStreak)
        assertEquals(1, result(days + day(1, 0, 0)).displayHighEnergyStreak)
        assertEquals(1, result(days + day(1, 60, 0, 899)).displayHighEnergyStreak)
        assertEquals(9, result(days + day(1, 60, 0, 900)).displayHighEnergyStreak)
    }
}
