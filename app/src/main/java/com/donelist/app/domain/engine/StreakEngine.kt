package com.donelist.app.domain.engine

import java.time.LocalDate

data class StreakResult(
    val activeDays: Int,
    val currentStreak: Int,
    val shields: Int,
    val protectedDates: Set<LocalDate>
)

object StreakEngine {
    fun isActive(doneCount: Int, focusSeconds: Long) = doneCount > 0 || focusSeconds >= 900

    fun calculate(activeDates: Set<LocalDate>, today: LocalDate): StreakResult {
        var active = 0
        var streak = 0
        var shields = 0
        var missed = 0
        val protected = mutableSetOf<LocalDate>()
        var day = activeDates.minOrNull() ?: today
        while (day <= today) {
            if (day in activeDates) {
                active++
                streak++
                missed = 0
                if (active % 7 == 0 && shields < 3) shields++
            } else if (day < today) {
                missed++
                if (missed >= 2 || shields == 0) {
                    streak = 0
                } else if (day.plusDays(1) in activeDates) {
                    shields--
                    protected += day
                    streak++
                }
                // Yesterday's single absence with a shield stays pending until today is active.
            }
            day = day.plusDays(1)
        }
        return StreakResult(active, streak, shields, protected)
    }
}
