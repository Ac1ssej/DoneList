package com.donelist.app.domain.engine

import com.donelist.app.data.local.entity.DoneRecord
import com.donelist.app.domain.model.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class GrowthMapEngineTest {
    private fun map(xp: Long) = GrowthMapEngine.calculate(xp, 0)

    @Test fun firstStationIsLitEvenAtZeroAndNegativeInputsAreClamped() {
        val start = map(0)
        assertEquals(0L, start.xp)
        assertEquals("启程营地", start.current.name)
        assertEquals(120L, start.remaining)
        assertEquals(0f, start.progress, 0f)
        assertEquals(start, GrowthMapEngine.calculate(-1, -200))
        assertEquals(map(120), GrowthMapEngine.calculate(-1, 8))
        assertEquals(map(120), GrowthMapEngine.calculate(120, -1))
    }

    @Test fun allTenMilestonesUnlockExactlyOnTheirThresholds() {
        val thresholds = listOf(0L, 120L, 320L, 650L, 1100L, 1700L, 2500L, 3500L, 4800L, 6500L)
        val names = listOf("启程营地", "晨光林径", "静溪渡口", "苔石高台", "松风驿站", "观星山脊",
            "云海栈道", "极光观测站", "苍穹灯塔", "无垠星原")
        assertEquals(thresholds, map(0).stations.map { it.threshold })
        thresholds.forEachIndexed { index, xp ->
            val here = map(xp)
            assertEquals(names[index], here.current.name)
            assertEquals(index + 1, here.stations.count { it.unlocked })
            assertTrue(here.current.commemoration.isNotBlank())
            assertEquals(0f, here.progress, 0f)
            if (xp > 0) {
                val before = map(xp - 1)
                assertEquals(names[index - 1], before.current.name)
                assertEquals(1L, before.remaining)
                assertEquals(xp, before.next.threshold)
                assertFalse(before.next.unlocked)
            }
        }
        assertEquals(119f / 120, map(119).progress, 0.00001f)
        assertEquals(120L, GrowthMapEngine.calculate(75, 3).xp)
    }

    @Test fun starsAdvanceEveryTwoThousandWithoutMaterializingPriorRings() {
        assertEquals(0L, map(8499).ring)
        assertEquals(8500L, map(6500).next.threshold)
        for (n in listOf(1L, 2L, 3L, 1_000_000L)) {
            val here = map(6500 + n * 2000)
            assertEquals("星途 · 第 ${n} 环", here.current.name)
            assertTrue(here.stations.all { it.unlocked })
            assertEquals(2000L, here.remaining)
            assertEquals(n, here.ring)
            assertEquals(0.5f, map(here.xp + 1000).progress, 0f)
        }
        for (xp in 0L..15000L step 13) assertTrue(map(xp).progress in 0f..1f)
        val large = GrowthMapEngine.calculate(Long.MAX_VALUE, Int.MAX_VALUE)
        assertTrue(large.progress in 0f..1f && large.next.threshold > large.current.threshold)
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
        assertEquals(46.0, stages.contribution, 0.00001)
        val mixed = HistoryStats.trend(day, listOf(milestone, duration))
        assertEquals(mapOf("分钟" to 30.0, "次阶段推进" to 1.0), mixed.totals)
        assertEquals(mixed.contribution, mixed.daily.last(), 0.0)
    }
}
