package com.donelist.app.domain.engine

import com.donelist.app.data.local.entity.DailySummary
import com.donelist.app.data.local.entity.DoneRecord
import com.donelist.app.data.local.entity.UnlockedLandmark
import com.donelist.app.domain.model.RecordMode
import java.time.LocalDate
import java.time.YearMonth

data class ActivityDay(val dateKey: String, val actionScore: Int, val doneCount: Int, val focusSeconds: Long)
data class GrowthHistory(val total: Long, val streak: StreakResult, val map: GrowthProgress,
                         val weeks: List<List<HeatDay?>>, val momentum: Momentum,
                         val achievements: AchievementMetaphors, val bestScore: Int,
                         val snapshots: Map<String, UnlockedLandmark>)
data class HeatDay(val date: LocalDate, val score: Int) {
    val level get() = (score.coerceIn(0, 100) + 24) / 25
}
data class MemoryDay(val daysAgo: Int, val date: LocalDate, val records: List<DoneRecord>, val summary: DailySummary?)
data class HabitTrend(val activeDays: Int, val totals: Map<String, Double>, val contribution: Double,
                      val daily: List<Double>, val unit: String, val records: List<DoneRecord>)

object HistoryStats {
    fun month(month: YearMonth, days: List<ActivityDay>): List<List<HeatDay?>> {
        val scores = days.associate { it.dateKey to it.actionScore }
        val offset = month.atDay(1).dayOfWeek.value - 1
        return List((offset + month.lengthOfMonth() + 6) / 7) { week ->
            List(7) { weekday ->
                val day = week * 7 + weekday - offset + 1
                if (day !in 1..month.lengthOfMonth()) null
                else month.atDay(day).let { HeatDay(it, scores[it.toString()] ?: 0) }
            }
        }
    }

    fun growth(today: LocalDate, days: List<ActivityDay>, unlocked: List<UnlockedLandmark>,
               focus: List<FocusTotals>, feynmanCount: Int): GrowthHistory {
        val scores = days.associate { it.dateKey to it.actionScore }
        val active = days.filter { StreakEngine.isActive(it.doneCount, it.focusSeconds) }
            .mapTo(mutableSetOf()) { LocalDate.parse(it.dateKey) }
        val streak = StreakEngine.calculate(active, today)
        val total = scores.values.sumOf { it.toLong() }
        val monday = today.minusWeeks(15).minusDays(today.dayOfWeek.value - 1L)
        val weeks = List(16) { week ->
            List(7) { weekday ->
                val date = monday.plusDays(7L * week + weekday)
                if (date > today) null else HeatDay(date, scores[date.toString()] ?: 0)
            }
        }
        val momentum = MomentumEngine.calculate(today, days)
        val achievements = AchievementMetaphorEngine.calculate(focus, days.sumOf { it.doneCount }, feynmanCount)
        val snapshots = unlocked.associateBy { it.nodeId }
        val best = scores.values.maxOrNull() ?: 0
        val map = GrowthMapEngine.calculate(momentum.totalGrowthXp, snapshots.keys, achievements.focusMinutes,
            achievements.reflections, best)
        return GrowthHistory(total, streak, map, weeks, momentum, achievements, best, snapshots)
    }

    fun trend(today: LocalDate, records: List<DoneRecord>): HabitTrend {
        fun DoneRecord.unit() = when (recordMode) {
            RecordMode.MILESTONE -> "次阶段推进"
            RecordMode.DURATION -> "分钟"
            RecordMode.QUANTIFIABLE -> unitLabel.ifBlank { "次" }
        }
        val totals = records.groupBy { it.unit() }.mapValues { (_, rows) -> rows.sumOf { it.quantity ?: 1.0 } }
        val byDay = records.groupBy { it.dateKey }
        // Include linked outcomes and group quantitative splits before the daily standalone cap.
        val scores = byDay.mapValues { ActionScoreEngine.taskContribution(it.value) }
        val singleUnit = totals.keys.singleOrNull()
        val daily = List(30) { i ->
            val key = today.minusDays(29L - i).toString()
            if (singleUnit == null) scores[key] ?: 0.0
            else byDay[key].orEmpty().sumOf { it.quantity ?: 1.0 }
        }
        return HabitTrend(byDay.size, totals, scores.values.sum(), daily, singleUnit ?: "贡献分", records)
    }
}
