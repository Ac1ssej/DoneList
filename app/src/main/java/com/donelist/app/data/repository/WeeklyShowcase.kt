package com.donelist.app.data.repository

import com.donelist.app.data.local.entity.DailySummary
import com.donelist.app.data.local.entity.label
import com.donelist.app.domain.engine.Momentum
import com.donelist.app.domain.model.PlanItemStatus
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.ln1p

data class WeeklyShowcase(
    val doneCount: Int, val activeCount: Int, val totalSeconds: Long, val tracks: List<TrackFocus>,
    val averageScore: Double, val peakMultiplier: Double, val breakthrough: Breakthrough?, val highlights: List<String>
) {
    val totalMinutes get() = totalSeconds / 60

    data class TrackFocus(val planId: String?, val label: String, val seconds: Long) {
        val minutes get() = seconds / 60
    }

    data class Breakthrough(val id: String, val label: String, val difficulty: Double, val focusedMinutes: Double) {
        val score get() = difficulty * (1 + ln1p(focusedMinutes / 30.0))
    }
}

fun PlanWeek.showcase(summaries: List<DailySummary>, momentum: Momentum, today: LocalDate): WeeklyShowcase {
    val first = LocalDate.parse(start)
    val last = minOf(LocalDate.parse(end), today)
    val days = (ChronoUnit.DAYS.between(first, last) + 1).coerceIn(1, 7)
    val average = summaries.filter { it.dateKey in start..last.toString() }.sumOf { it.actionScore } / days.toDouble()
    val peak = momentum.dayMultipliers.filterKeys { it in first..last }.values.maxOrNull() ?: 1.0
    val active = items.filterNot { it.isArchived }
    val completed = active.filter { it.externalStatus == PlanItemStatus.DONE }
    val itemSeconds = weekLinks.groupBy { it.planItemId }.mapValues { (_, links) -> links.sumOf { it.allocatedSeconds.toLong() } }
    val tracks = plans.map { plan ->
        val seconds = items.filter { it.planId == plan.id }.sumOf { itemSeconds[it.id] ?: 0L }
        WeeklyShowcase.TrackFocus(plan.id, plan.sourceLabel, seconds)
    }.toMutableList()
    val outside = totalSeconds - tracks.sumOf { it.seconds }
    if (outside > 0) tracks += WeeklyShowcase.TrackFocus(null, "计划外专注", outside)

    val completedIds = completed.map { it.id }.toSet()
    val sessions = weekFocus.associateBy { it.id }
    val candidates = completed.map {
        WeeklyShowcase.Breakthrough(it.id, it.label, it.difficultyAnchor, (itemSeconds[it.id] ?: 0L) / 60.0)
    } + weekDone.filterNot { it.planItemId in completedIds }.map {
        val seconds = itemSeconds[it.planItemId] ?: sessions[it.sourceFocusId]?.actualSeconds?.toLong() ?: 0L
        WeeklyShowcase.Breakthrough(it.id, it.title, it.difficultyScore, seconds / 60.0)
    }
    val ranked = candidates.sortedWith(compareByDescending<WeeklyShowcase.Breakthrough> { it.score }
        .thenByDescending { it.difficulty }.thenByDescending { it.focusedMinutes }.thenBy { it.id })
    return WeeklyShowcase(completed.size, active.size, totalSeconds, tracks, average, peak, ranked.firstOrNull(),
        ranked.take(6).map { it.label })
}
