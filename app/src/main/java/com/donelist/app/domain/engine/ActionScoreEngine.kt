package com.donelist.app.domain.engine

import com.donelist.app.data.local.entity.DoneRecord
import com.donelist.app.data.local.entity.FocusSession
import com.donelist.app.domain.engine.ActionScoreConfig as C
import com.donelist.app.domain.model.*
import kotlin.math.expm1
import kotlin.math.roundToInt

data class ActionScoreBreakdown(
    val taskRawTotal: Double,
    val focusTotalSeconds: Long,
    val focusEfficiency: Double,
    val focusBaseScore: Double,
    val rawScore: Double,
    val actionScore: Int
)

object ActionScoreEngine {
    private fun Double?.positive() = this?.takeIf { it.isFinite() && it > 0 } ?: 0.0
    private fun DoneRecord.difficulty() =
        difficultyScore.positive().coerceIn(C.DIFFICULTY_MIN, C.DIFFICULTY_MAX)

    private fun quantScore(group: List<DoneRecord>): Double {
        // Normalize before summing so even multiple Double.MAX_VALUE inputs have finite weights.
        val scale = group.maxOf { it.quantity.positive() }
        if (scale == 0.0) return 0.0
        var weight = 0.0
        var weightedDifficulty = 0.0
        for (record in group) {
            val ratio = (record.quantity.positive() / scale) /
                record.referenceQuantitySnapshot.positive().coerceAtLeast(C.MIN_REFERENCE)
            weight += ratio
            weightedDifficulty += record.difficulty() * ratio
        }
        if (weight == 0.0) return 0.0
        val multiplier = -C.QUANT_CAP * expm1(-C.QUANT_DECAY_K * (scale * weight))
        return C.TASK_UNIT_WEIGHT * (weightedDifficulty / weight) * multiplier
    }

    fun taskScore(record: DoneRecord): Double {
        if (record.recordMode != RecordMode.MILESTONE) return quantScore(listOf(record))
        val factor = when (record.milestoneLevel) {
            MilestoneLevel.EXPLORE -> C.MILESTONE_EXPLORE
            MilestoneLevel.HALFWAY -> C.MILESTONE_HALFWAY
            MilestoneLevel.KEY_NODE -> C.MILESTONE_KEY_NODE
            MilestoneLevel.BREAKTHROUGH -> C.MILESTONE_BREAKTHROUGH
            null -> 0.0
        }
        return C.TASK_UNIT_WEIGHT * record.difficulty() * factor
    }

    private fun FocusSession.seconds() =
        if (mode == FocusMode.STOPWATCH) actualSeconds else minOf(actualSeconds, plannedSeconds)

    fun intensity(session: FocusSession) = with(session) {
        when {
            intensityLocked || (reflection.isNotBlank() && extractionStatus != ExtractionStatus.NONE) -> aiIntensity
            flowState == FlowState.HIGH_FLOW -> C.HIGH_FLOW
            flowState == FlowState.DISTRACTED -> C.DISTRACTED
            else -> 1.0
        }
    }

    fun efficiency(session: FocusSession): Double = with(session) {
        val completion = if (mode == FocusMode.STOPWATCH || plannedSeconds <= 0) 1.0
            else (seconds().toDouble() / plannedSeconds).coerceIn(0.0, 1.0)
        val stability = (1.0 - C.PAUSE_PENALTY * pauseCount - C.RESET_PENALTY * resetCount)
            .coerceIn(C.STABILITY_MIN, 1.0)
        val objective = if (source == FocusSource.MANUAL) 1.0 else
            (1.0 - C.COMPLETION_WEIGHT * (1.0 - completion)) * stability
        (objective * intensity(session)).coerceIn(C.EFFICIENCY_MIN, C.EFFICIENCY_MAX)
    }

    fun calculate(records: List<DoneRecord>, sessions: List<FocusSession>): ActionScoreBreakdown {
        val (linked, standalone) = records.partition { it.sourceFocusId != null }
        val extracted = linked.groupBy { it.dateKey to it.sourceFocusId }.values.sumOf { group ->
            -C.FOCUS_EXTRACT_CAP * expm1(-group.sumOf(::taskScore) / C.FOCUS_EXTRACT_CAP)
        }
        val (individual, grouped) = standalone.partition {
            it.habitId == null || it.recordMode == RecordMode.MILESTONE
        }
        val tasks = extracted + individual.sumOf(::taskScore) + grouped
            .groupBy { Triple(it.dateKey, it.habitId, it.recordMode) }.values.sumOf(::quantScore)
        var seconds = 0L
        var effective = 0.0
        for (session in sessions) {
            val duration = session.seconds()
            if (duration < C.MIN_VALID_FOCUS_SECONDS) continue
            seconds += duration
            effective += duration * efficiency(session)
        }
        val efficiency = if (seconds == 0L) 1.0
            else (effective / seconds).coerceIn(C.DAILY_EFFICIENCY_MIN, C.DAILY_EFFICIENCY_MAX)
        val base = C.FOCUS_BASE_CAP * -expm1(-effective / C.FOCUS_BASE_TAU_SECONDS)
        val raw = tasks * efficiency + base
        val score = (-C.DAILY_SCORE_MAX * expm1(-raw / C.DAILY_SCORE_TAU)).roundToInt()
        return ActionScoreBreakdown(tasks, seconds, efficiency, base, raw, score.coerceIn(0, 100))
    }
}
