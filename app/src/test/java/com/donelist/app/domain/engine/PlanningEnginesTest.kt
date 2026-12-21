package com.donelist.app.domain.engine

import com.donelist.app.data.local.entity.PlanItem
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
}
