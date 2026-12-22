package com.donelist.app.domain.engine

import com.donelist.app.data.local.entity.*
import com.donelist.app.data.repository.PlanWeek
import com.donelist.app.data.repository.showcase
import com.donelist.app.data.local.prefs.FocusCheckpoint
import com.donelist.app.domain.model.*
import java.time.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class PlanningEnginesTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.parse("2026-12-31")
    private fun clock(time: String) = Clock.fixed(day.atTime(LocalTime.parse(time)).atZone(zone).toInstant(), zone)
    private val a = PlanItem("a", "p", "A", title = "推导", estimatedMinutes = 10, createdAt = 1)
    private val b = a.copy(id = "b", estimatedMinutes = 20)

    @Test fun midnightAndCutoffUseClockZoneAndHalfSecondBuffer() {
        for (hour in 0..4) {
            val edge = clock("0$hour:00")
            val before = Clock.offset(edge, Duration.ofSeconds(-1))
            assertEquals(day.minusDays(1), LogicalDay.today(hour, before))
            assertEquals(day, LogicalDay.today(hour, edge))
            assertEquals(hour > 0, LogicalDay.isLateNight(before.instant(), hour, zone))
            assertFalse(LogicalDay.isLateNight(edge.instant(), hour, zone))
            assertEquals(1500L, LogicalDay.nextTransitionDelayMs(hour, before))
            assertEquals((24 - hour) * 3600000L + 500, LogicalDay.nextTransitionDelayMs(hour, edge))
            assertEquals(1500L, LogicalDay.nextTransitionDelayMs(hour, clock("23:59:59")))
        }
        assertEquals(day.minusDays(1), LogicalDay.today(8, clock("03:59")))
        assertEquals(day, LogicalDay.today(-1, clock("23:59")))
        assertEquals(3600500L, LogicalDay.nextTransitionDelayMs(1, clock("00:00")))
    }

    @Test fun manualTimesUseRealDatesAndSinglePrefixWhenBothEndpointsShift() {
        fun range(start: String, end: String, cutoff: Int): String {
            val (from, to) = LogicalDay.resolveManualWindow(day, LocalTime.parse(start), LocalTime.parse(end), cutoff, zone)
            assertEquals(day, LogicalDay.of(to.toInstant(), cutoff, zone))
            return LogicalDay.formatTimeRange(day.toString(), from.toInstant().toEpochMilli(), to.toInstant().toEpochMilli(), zone)
        }
        assertEquals("前日 23:30–00:45", range("23:30", "00:45", 0))
        assertEquals("23:30–次日 00:45", range("23:30", "00:45", 1))
        assertEquals("次日 00:15–01:20", range("00:15", "01:20", 2))
        assertEquals("03:50–04:00", range("03:50", "04:00", 4))
        assertEquals("次日 00:15", LogicalDay.formatInstantTime(day.minusDays(1).toString(), clock("00:15").millis(), zone))
        assertEquals("前日 23:59", LogicalDay.formatInstantTime(day.plusDays(1).toString(), clock("23:59").millis(), zone))
    }

    @Test fun largestRemainderHandlesOverflowTiesInvalidWeightsAndZero() {
        fun split(n: Int, vararg weights: Double) = AllocationEngine.distribute(n, weights.toList())
        assertEquals(listOf(2, 2, 1), split(5, Double.NaN, Double.POSITIVE_INFINITY, -1.0))
        assertEquals(listOf(0, 7, 0), split(7, 0.0, Double.MIN_VALUE, Double.NEGATIVE_INFINITY))
        assertEquals(listOf(0, 0), split(0, 1.0, 2.0))
        assertEquals(listOf(1, 2, 4), split(7, 1.0, 2.0, 3.0))
        assertEquals(listOf(1073741824, 1073741823), split(Int.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE))
        val rng = Random(42)
        repeat(500) {
            val weights = List(rng.nextInt(1, 6)) { rng.nextDouble() * Double.MAX_VALUE }
            val total = rng.nextInt(Int.MAX_VALUE)
            val result = AllocationEngine.distribute(total, weights)
            assertEquals(total.toLong(), result.sumOf { it.toLong() })
            assertTrue(result.all { it >= 0 })
            assertEquals(result, AllocationEngine.distribute(total, weights))
        }
    }

    @Test fun remainingBudgetHasFiveMinuteFloorAndOverrunFallsBackToEstimates() {
        fun weighted(seconds: Long) = AllocationEngine.weightedByRemaining(30, listOf(a, b), mapOf("a" to 610L, "b" to seconds))
        assertEquals(listOf(6, 24), weighted(0))
        assertEquals(listOf(15, 15), weighted(1199))
        assertEquals(listOf(10, 20), weighted(1201))
    }

    @Test fun settlementKeepsExactSegmentsAndOnlyDistributesUnassignedSeconds() {
        fun settle(total: Int, vararg points: FocusCheckpoint, switched: Boolean = true) =
            AllocationEngine.settleTimer(total, listOf("a", "b"), points.toList(), switched,
                mapOf("a" to a, "b" to b), emptyMap())
        val late = settle(3000, FocusCheckpoint("b", 400), FocusCheckpoint("b", 200), FocusCheckpoint("deleted", 100))
        assertEquals(listOf(800, 2200), late.map { it.allocatedSeconds })
        assertEquals(listOf(AllocationSource.WEIGHTED, AllocationSource.CHECKPOINT), late.map { it.allocationSource })
        val exact = settle(100, FocusCheckpoint("a", 72), FocusCheckpoint("b", 28))
        assertEquals(listOf(72, 28), exact.map { it.allocatedSeconds })
        assertTrue(exact.all { it.allocationSource == AllocationSource.CHECKPOINT })
        val rewind = settle(5, FocusCheckpoint("a", Int.MAX_VALUE), FocusCheckpoint("b", Int.MAX_VALUE))
        assertEquals(listOf(3, 2), rewind.map { it.allocatedSeconds })
        assertTrue(settle(60, FocusCheckpoint("a", 60), switched = false).all { it.allocationSource == AllocationSource.WEIGHTED })
        assertEquals(listOf(20, 40), settle(60).map { it.allocatedSeconds })
        assertTrue(AllocationEngine.settleTimer(60, emptyList(), emptyList(), false, emptyMap(), emptyMap()).isEmpty())
    }

    @Test fun recommendationsFilterFatigueAndInactiveTasksAndBreakTiesStably() {
        val high = a.copy(energyLevel = EnergyLevel.HIGH, priority = PlanPriority.MUST)
        assertTrue(PlanRecommendationEngine.recommend(EnergyLevel.LOW, null, listOf(high, b.copy(isArchived = true),
            b.copy(externalStatus = PlanItemStatus.DONE)), emptyMap()).isEmpty())
        val rows = listOf(a.copy(id = "d"), b, a.copy(id = "z", sortOrder = -1), a)
        val result = PlanRecommendationEngine.recommend(EnergyLevel.LOW, null, rows, emptyMap())
        assertEquals(listOf("z", "a", "b"), result.map { it.item.id })
        assertTrue(result.all { it.score == 40 && it.reason.isNotBlank() })
    }

    @Test fun recommendationScoreIncludesThresholdsPrioritiesAndMinuteInertia() {
        fun score(minutes: Int, focused: Long = 0, priority: PlanPriority = PlanPriority.NORMAL) =
            PlanRecommendationEngine.recommend(EnergyLevel.MEDIUM, 10,
                listOf(a.copy(estimatedMinutes = minutes, priority = priority)), mapOf("a" to focused)).single().score
        assertEquals(150, score(10))
        assertEquals(125, score(13))
        assertEquals(110, score(14))
        assertEquals(110, score(20))
        assertEquals(90, score(21))
        assertEquals(125, score(11, 59))
        assertEquals(180, score(11, 60, PlanPriority.MUST))
        assertEquals(155, score(1, 600, PlanPriority.OPTIONAL))
        val low = a.copy(energyLevel = EnergyLevel.LOW)
        assertEquals(10, PlanRecommendationEngine.recommend(EnergyLevel.HIGH, null, listOf(low), emptyMap()).single().score)
    }

    @Test fun showcaseKeepsHistoricalMomentumWindowStableTiesAndUnplannedTime() {
        val start = LocalDate.parse("2026-12-14")
        val today = start.plusDays(2)
        val past = (1..30).map { ActivityDay(start.minusDays(it.toLong()).toString(), 90, 1, 0) }
        val rows = listOf(DailySummary(start.toString(), actionScore = 90, updatedAt = 1),
            DailySummary(today.toString(), actionScore = 60, updatedAt = 1))
        val momentum = MomentumEngine.calculate(today, past + rows.map { ActivityDay(it.dateKey, it.actionScore, 1, 0) })
        assertEquals(1.50, momentum.dayMultipliers.getValue(start), 0.0)
        val plan = WeeklyPlan(id = "p", sourceKey = "s", sourceLabel = "数学", weekStart = start.toString(),
            weekEnd = start.plusDays(6).toString(), createdAt = 1)
        val completed = a.copy(code = "M-1234567890", externalStatus = PlanItemStatus.DONE, difficultyAnchor = 1.5)
        val items = listOf(completed.copy(id = "b", title = "第二项"), completed,
            completed.copy(id = "archived", isArchived = true)) + (1..6).map {
            completed.copy(id = "x$it", title = "练习$it", difficultyAnchor = 1.0)
        }
        val session = FocusSession("f", plan.weekStart, FocusMode.STOPWATCH, plannedSeconds = 0,
            actualSeconds = 3600, startedAt = 0, endedAt = 3600000)
        val child = DoneRecord(dateKey = plan.weekStart, title = "重复关联", planItemId = "a",
            recordMode = RecordMode.QUANTIFIABLE, quantity = 1.0, completedAt = 1, difficultyScore = 2.0)
        val week = PlanWeek(plan.weekStart, plan.weekEnd, listOf(plan), items,
            listOf(session, session, session.copy(id = "other", actualSeconds = 90)), listOf(child),
            listOf(FocusPlanLink("f", "a", 1800), FocusPlanLink("f", "b", 1800)))
        val result = week.showcase(rows, momentum, today)
        assertEquals(8, result.doneCount)
        assertEquals(8, result.activeCount)
        assertEquals(61L, result.totalMinutes)
        assertEquals(listOf(3600L, 90L), result.tracks.map { it.seconds })
        assertEquals("计划外专注", result.tracks.last().label)
        assertEquals(1.5, result.peakMultiplier, 0.0)
        assertEquals(50.0, result.averageScore, 0.0)
        assertEquals(150.0 / 7, week.showcase(rows, momentum, today.plusWeeks(1)).averageScore, 0.0)
        assertEquals("a", result.breakthrough?.id)
        assertEquals(1.5 * (1 + kotlin.math.ln(2.0)), result.breakthrough!!.score, 1e-10)
        assertEquals("推导", result.highlights.first())
        assertEquals(6, result.highlights.size)
        assertFalse(child.title in result.highlights)
        val standalone = child.copy(id = "standalone", planItemId = null, title = "独立成果")
        assertEquals(standalone.title, week.copy(items = emptyList(), records = listOf(standalone))
            .showcase(rows, momentum, today).breakthrough?.label)
        assertNull(week.copy(items = emptyList(), records = emptyList()).showcase(rows, momentum, today).breakthrough)
    }

    @Test fun manualCutoffClampsInvalidValues() {
        val end = LocalTime.of(5, 0)
        val start = LocalTime.of(4, 0)
        assertEquals(LogicalDay.resolveManualWindow(day, start, end, 4, zone),
            LogicalDay.resolveManualWindow(day, start, end, 7, zone))
    }
}
