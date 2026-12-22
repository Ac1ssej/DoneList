package com.donelist.app.domain.engine

import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

object LogicalDay {
    private val time = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

    fun of(instant: Instant, cutoffHour: Int, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        instant.atZone(zone).minusHours(cutoffHour.coerceIn(0, 4).toLong()).toLocalDate()

    fun today(cutoffHour: Int, clock: Clock = Clock.systemDefaultZone()) = of(clock.instant(), cutoffHour, clock.zone)

    fun isLateNight(instant: Instant, cutoffHour: Int, zone: ZoneId = ZoneId.systemDefault()) =
        cutoffHour > 0 && instant.atZone(zone).hour < cutoffHour

    fun nextTransitionDelayMs(cutoffHour: Int, clock: Clock = Clock.systemDefaultZone()): Long {
        val now = ZonedDateTime.now(clock)
        val midnight = now.toLocalDate().atStartOfDay(clock.zone)
        val cutoff = midnight.plusHours(cutoffHour.coerceIn(0, 4).toLong())
        val next = if (now < cutoff) cutoff else now.toLocalDate().plusDays(1).atStartOfDay(clock.zone)
        return Duration.between(now, next).toMillis() + 500
    }

    fun resolveManualWindow(
        logicalDate: LocalDate, startTime: LocalTime, endTime: LocalTime, cutoffHour: Int,
        zone: ZoneId = ZoneId.systemDefault()
    ): Pair<ZonedDateTime, ZonedDateTime> {
        val end = if (endTime.hour < cutoffHour.coerceIn(0, 4)) logicalDate.plusDays(1) else logicalDate
        val start = if (endTime < startTime) end.minusDays(1) else end
        return start.atTime(startTime).atZone(zone) to end.atTime(endTime).atZone(zone)
    }

    private fun format(day: LocalDate, value: ZonedDateTime): String {
        val prefix = when (value.toLocalDate()) {
            day.plusDays(1) -> "次日 "
            day.minusDays(1) -> "前日 "
            else -> ""
        }
        return prefix + value.format(time)
    }

    fun formatInstantTime(dateKey: String, epochMs: Long, zone: ZoneId = ZoneId.systemDefault()) =
        format(LocalDate.parse(dateKey), Instant.ofEpochMilli(epochMs).atZone(zone))

    fun formatTimeRange(dateKey: String, startedAt: Long, endedAt: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val day = LocalDate.parse(dateKey)
        val start = Instant.ofEpochMilli(startedAt).atZone(zone)
        val end = Instant.ofEpochMilli(endedAt).atZone(zone)
        val last = if (end.toLocalDate() == start.toLocalDate()) end.format(time) else format(day, end)
        return format(day, start) + "–" + last
    }
}
