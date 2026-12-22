package com.donelist.app.domain.engine

import com.donelist.app.data.local.entity.DoneRecord
import com.donelist.app.domain.model.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class GrowthMapEngineTest {
    private fun map(xp: Long, vararg ids: String) = GrowthMapEngine.calculate(xp, ids.toSet())

    @Test fun sixteenFixedStationsUseExactlyTwelveStampsWithoutAutoUnlock() {
        val thresholds = listOf(80L, 200L, 360L, 560L, 820L, 1140L, 1520L, 1980L, 2520L, 3150L, 3900L, 4800L)
        assertEquals(thresholds, GrowthMapEngine.thresholds)
        assertEquals(16, GrowthMapEngine.nodes.size)
        assertEquals(12, map(0).stations.sumOf { it.costStamps })
        assertEquals(map(0), map(-1))
        assertEquals(80L, map(0).remaining)
        thresholds.forEachIndexed { index, xp ->
            assertEquals(index, map(xp - 1).earnedStamps)
            assertEquals(1L, map(xp - 1).remaining)
            assertEquals(index + 1, map(xp).availableStamps)
            assertEquals("camp_start", map(xp).stations.single { it.unlocked }.nodeId)
            assertEquals("trail_dawn", map(xp).stations.single { it.canUnlock }.nodeId)
            assertEquals(0f, map(xp).progress, 0f)
        }
    }

    @Test fun anyBranchReachesBeaconThenStarfieldAndDebtNeverRevokesNodes() {
        for (branch in listOf(listOf("mountain_study", "mountain_steps", "mountain_ridge"),
            listOf("valley_ferry", "valley_bridge", "valley_station"),
            listOf("corridor_pavilion", "corridor_echo", "corridor_aurora"))) {
            val lit = mutableSetOf<String>()
            for (id in listOf("trail_dawn") + branch + listOf("summit_beacon", "summit_starfield")) {
                val stations = GrowthMapEngine.calculate(1140, lit).stations
                assertTrue(stations.single { it.nodeId == id }.canUnlock)
                if (id != "summit_starfield") assertFalse(stations.single { it.nodeId == "summit_starfield" }.canUnlock)
                lit += id
            }
            val debt = GrowthMapEngine.calculate(0, lit)
            assertEquals(7, debt.stations.count { it.unlocked })
            assertEquals(6, debt.spentStamps)
            assertEquals(0, GrowthMapEngine.calculate(1140, lit).availableStamps)
            assertEquals(1, GrowthMapEngine.calculate(1520, lit).availableStamps)
        }
    }

    @Test fun secretsAreIndependentAndFree() {
        fun eligible(m: Long, r: Int, best: Int) = GrowthMapEngine.calculate(0, emptySet(), m, r, best)
            .stations.filter { it.canUnlock }.map { it.nodeId }
        assertTrue(eligible(599, 9, 79).isEmpty())
        assertEquals(listOf("secret_lantern"), eligible(600, 9, 79))
        assertEquals(listOf("secret_monolith"), eligible(599, 10, 79))
        assertEquals(listOf("secret_peak"), eligible(599, 9, 80))
        assertEquals(0, map(0, "secret_peak").spentStamps)
    }

    @Test fun ringsAdvanceEvery1500AndStayBoundedAtExtremeXp() {
        assertEquals(0L, map(6299).ring)
        for (n in listOf(1L, 2L, 3L, 1_000_000L)) {
            val here = map(4800 + n * 1500)
            assertEquals(1500L, here.remaining)
            assertEquals(n, here.ring)
            assertEquals(0.5f, map(here.xp + 750).progress, 0f)
        }
        for (xp in 0L..15000L step 13) assertTrue(map(xp).progress in 0f..1f)
        assertTrue(map(Long.MAX_VALUE).progress in 0f..1f)
    }

    @Test fun equivalentsUseAllMinutesButRankOnlyRealTagsByFrequency() {
        val result = AchievementMetaphorEngine.calculate(listOf(FocusTotals("读书", 3600, 2, 1),
            FocusTotals("", 900, 9, 1), FocusTotals("数学", 1800, 4, 2), FocusTotals("实验", 4500, 1, 0)), 7, 3)
        assertEquals(AchievementMetaphors(180, 7, 7, 4, 6, 3, mapOf("数学" to 30L, "读书" to 60L)), result)
        assertEquals(listOf("数学", "读书"), result.topTagMinutes.keys.toList())
    }

    @Test fun heatLevelsAndCalendarAlignmentAreSharedAcrossViews() {
        val date = LocalDate.parse("2024-02-29")
        assertEquals(listOf(0, 1, 1, 2, 2, 3, 3, 4, 4),
            listOf(0, 1, 25, 26, 50, 51, 75, 76, 100).map { HeatDay(date, it).level })
        val rows = HistoryStats.month(java.time.YearMonth.from(date), emptyList())
        assertEquals(29, rows.flatten().filterNotNull().size)
        assertEquals(date, rows.last()[3]?.date)
    }

    @Test fun trendSeparatesHistoricalUnitsAndCountsMilestones() {
        val day = LocalDate.parse("2026-01-01")
        val milestone = DoneRecord(title = "研究", dateKey = day.toString(), recordMode = RecordMode.MILESTONE,
            milestoneLevel = MilestoneLevel.KEY_NODE, completedAt = 1)
        val duration = milestone.copy(recordMode = RecordMode.DURATION, milestoneLevel = null,
            referenceQuantitySnapshot = 60.0, quantity = 30.0, unitLabel = "分钟")
        val stages = HistoryStats.trend(day, listOf(milestone, milestone))
        assertEquals(2.0, stages.daily.last(), 0.0)
        assertEquals(56.0, stages.contribution, 0.00001)
        val linked = milestone.copy(habitId = "h", sourceFocusId = "f")
        val timed = duration.copy(habitId = "h")
        val history = HistoryStats.trend(day, listOf(linked, timed, timed))
        assertEquals(48.0, history.contribution, 1e-10)
        assertEquals(48.0, history.daily.last(), 1e-10)
        val mixed = HistoryStats.trend(day, listOf(milestone, duration))
        assertEquals(mapOf("分钟" to 30.0, "次阶段推进" to 1.0), mixed.totals)
        assertEquals(mixed.contribution, mixed.daily.last(), 0.0)
    }
}
