package com.donelist.app.domain.engine

import java.time.LocalDate

data class Momentum(
    val todayScore: Int, val weeklyAvg: Double, val monthlyAvg: Double,
    val displayHighEnergyStreak: Int, val todayMultiplier: Double,
    val totalGrowthXp: Long, val bonusXp: Long,
    val streakBonus: Int, val weekBonus: Int, val monthBonus: Int,
    val dayMultipliers: Map<LocalDate, Double> = emptyMap()
)

object MomentumEngine {
    fun calculate(today: LocalDate, days: List<ActivityDay>): Momentum {
        val byDate = days.associateBy { LocalDate.parse(it.dateKey) }
        fun score(date: LocalDate) = byDate[date]?.actionScore ?: 0
        var week = 0
        var month = 0
        var streak = 0
        var total = 0L
        var bonus = 0L
        val multipliers = mutableMapOf<LocalDate, Double>()
        var day = byDate.keys.minOrNull()?.coerceAtMost(today) ?: today
        while (true) {
            val row = byDate[day]
            val points = score(day)
            week += points - score(day.minusDays(7))
            month += points - score(day.minusDays(30))
            val active = row != null && StreakEngine.isActive(row.doneCount, row.focusSeconds)
            val base = points + if (active) 15 else 0
            val yesterday = streak
            streak = if (active && points >= 60) streak + 1 else 0
            val consecutive = when {
                streak >= 7 -> 25
                streak >= 3 -> 15
                else -> 0
            }
            val weekly = when {
                base == 0 -> 0
                week >= 70 * 7 -> 15
                week >= 55 * 7 -> 10
                else -> 0
            }
            val monthly = if (base > 0 && month >= 50 * 30) 10 else 0
            val percent = minOf(150, 100 + consecutive + weekly + monthly)
            // Round once per day, keeping exact half points independent of floating point error.
            multipliers[day] = percent / 100.0
            val xp = (base * percent + 50) / 100
            total += xp
            bonus += xp - base
            if (day == today) return Momentum(points, week / 7.0, month / 30.0,
                if (points < 60) yesterday else streak, percent / 100.0, total, bonus,
                consecutive, weekly, monthly, multipliers)
            day = day.plusDays(1)
        }
    }
}
