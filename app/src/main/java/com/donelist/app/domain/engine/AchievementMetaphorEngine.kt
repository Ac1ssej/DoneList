package com.donelist.app.domain.engine

data class FocusTotals(val tag: String, val seconds: Long, val sessions: Int, val reflections: Int)
data class AchievementMetaphors(
    val focusMinutes: Long, val doneCount: Int, val reflections: Int,
    val studyPeriods: Long, val readingSessions: Long, val enduranceHours: Long,
    val topTagMinutes: Map<String, Long>
)

object AchievementMetaphorEngine {
    // Time equivalents only: 45-minute classes, 30-minute reading blocks and one-hour workouts.
    fun calculate(focus: List<FocusTotals>, doneCount: Int, feynmanCount: Int): AchievementMetaphors {
        val minutes = focus.sumOf { it.seconds } / 60
        val tags = focus.filter { it.tag.isNotBlank() }
            .sortedWith(compareByDescending<FocusTotals> { it.sessions }.thenByDescending { it.seconds }.thenBy { it.tag })
            .take(2).associate { it.tag to it.seconds / 60 }
        return AchievementMetaphors(minutes, doneCount, feynmanCount + focus.sumOf { it.reflections },
            minutes / 45, minutes / 30, minutes / 60, tags)
    }
}
