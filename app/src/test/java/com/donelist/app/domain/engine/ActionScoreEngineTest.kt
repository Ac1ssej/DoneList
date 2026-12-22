package com.donelist.app.domain.engine

import com.donelist.app.data.local.entity.DoneRecord
import com.donelist.app.data.local.entity.FocusSession
import com.donelist.app.domain.model.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.exp

class ActionScoreEngineTest {
    private val engine = ActionScoreEngine
    private val task = DoneRecord(dateKey = "2026-01-01", title = "洛谷", habitId = "practice",
        recordMode = RecordMode.QUANTIFIABLE, quantity = 1.0, completedAt = 1)
    private val session = FocusSession(dateKey = task.dateKey, mode = FocusMode.COUNTDOWN,
        plannedSeconds = 1800, actualSeconds = 1800, startedAt = 0, endedAt = 1800000)
    private fun capped(raw: Double) = 90 * (1 - exp(-raw / 90))
    private fun total(vararg items: DoneRecord) = engine.calculate(items.toList(), emptyList()).taskRawTotal
    private fun focus(vararg items: FocusSession) = engine.calculate(emptyList(), items.toList())

    @Test fun referenceQuantityAndDurationUseSameSaturatingCurve() {
        assertEquals(20.0, engine.taskScore(task), 1e-12)
        val duration = task.copy(recordMode = RecordMode.DURATION, quantity = 60.0, referenceQuantitySnapshot = 60.0)
        assertEquals(capped(20.0), total(duration), 1e-12)
        assertEquals(capped(40.0), total(task, duration), 1e-12)
        assertTrue(total(task.copy(quantity = 2.0)) in capped(20.01)..capped(32.99))
        assertEquals(capped(33.0), total(task.copy(quantity = 1e10)), 1e-12)
    }

    @Test fun splitUsesWeightedRatiosOnlyWithinSameHabitDayAndMode() {
        val twice = task.copy(quantity = 2.0)
        assertEquals(total(twice), total(task, task), 0.0)
        assertEquals(total(twice.copy(difficultyScore = 1.5)),
            total(task, task.copy(quantity = 2.0, referenceQuantitySnapshot = 2.0, difficultyScore = 2.0)), 1e-12)
        assertEquals(total(task.copy(quantity = 3.0, difficultyScore = 5.0 / 3)),
            total(task, twice.copy(difficultyScore = 2.0)), 1e-12)
        assertEquals(capped(40.0), total(task, task.copy(dateKey = "2026-01-02")), 1e-12)
        assertEquals(capped(40.0), total(task, task.copy(habitId = "other")), 1e-12)
        val single = task.copy(habitId = null)
        assertEquals(capped(40.0), total(single, single), 1e-12)
    }

    @Test fun researchMilestonesAddIndependently() {
        val records = MilestoneLevel.entries.map {
            task.copy(recordMode = RecordMode.MILESTONE, milestoneLevel = it, quantity = null)
        }
        assertArrayEquals(doubleArrayOf(12.0, 20.0, 28.0, 36.0),
            records.map(engine::taskScore).toDoubleArray(), 1e-12)
        assertEquals(capped(96.0), total(*records.toTypedArray()), 1e-12)
    }

    @Test fun emptyAndMinuteThresholdKeepSeconds() {
        val empty = engine.calculate(emptyList(), emptyList())
        assertEquals(0, empty.actionScore)
        assertEquals(1.0, empty.focusEfficiency, 0.0)
        assertEquals(empty, focus(session.copy(actualSeconds = 59)))
        val minute = session.copy(plannedSeconds = 60, actualSeconds = 60)
        val result = focus(minute, minute.copy(plannedSeconds = 61, actualSeconds = 61))
        assertEquals(121L, result.focusTotalSeconds)
        assertEquals(121.0 / 60, result.focusBaseScore, 1e-12)
        assertEquals(60L, focus(minute.copy(actualSeconds = 75)).focusTotalSeconds)
    }

    @Test fun focusQualityCompletionAndStabilityAffectScore() {
        val high = session.copy(flowState = FlowState.HIGH_FLOW)
        val low = session.copy(flowState = FlowState.DISTRACTED, pauseCount = 10, resetCount = 3)
        val half = session.copy(actualSeconds = 900, pauseCount = 1, resetCount = 1)
        assertEquals(0.875 * 0.92, engine.efficiency(half), 1e-12)
        assertEquals(0.68, engine.efficiency(low), 1e-12)
        assertEquals(0.70, focus(low).focusEfficiency, 0.0)
        assertEquals((1.15 * 2 + 0.875 * 0.92) / 3, focus(high, half).focusEfficiency, 1e-12)
        val good = engine.calculate(listOf(task), listOf(high))
        val bad = engine.calculate(listOf(task), listOf(low))
        assertTrue(good.actionScore > bad.actionScore)
        assertEquals(capped(20.0) + 30 * 1.15, good.rawScore, 1e-12)
    }

    @Test fun lockedAndEvaluatedIntensityReplaceFlowAndManualSkipsStability() {
        val high = session.copy(flowState = FlowState.HIGH_FLOW, aiIntensity = 0.9, reflection = "投入")
        assertEquals(1.15, engine.efficiency(high), 0.0)
        assertEquals(0.9, engine.efficiency(high.copy(reflection = "", intensityLocked = true)), 0.0)
        for (status in listOf(ExtractionStatus.PENDING, ExtractionStatus.DONE, ExtractionStatus.FAILED)) {
            val rated = high.copy(extractionStatus = status, aiIntensity = 1.0)
            assertEquals(1.0, engine.efficiency(rated), 0.0)
            assertEquals(1.15, engine.efficiency(rated.copy(reflection = " ")), 0.0)
        }
        val low = high.copy(intensityLocked = true, aiIntensity = 0.65, actualSeconds = 900, pauseCount = 10)
        assertEquals(0.65, engine.efficiency(low), 0.0)
        assertEquals(0.70, focus(low).focusEfficiency, 0.0)
        val manual = low.copy(aiIntensity = 1.35, source = FocusSource.MANUAL, resetCount = 5)
        assertEquals(1.35, engine.efficiency(manual), 0.0)
        assertEquals(1.35, focus(manual).focusEfficiency, 1e-12)
    }

    @Test fun linkedRowsUseOneHighestBonusPerValidSessionIncludingEditedChildren() {
        val linked = task.copy(sourceFocusId = session.id, isAiExtracted = true, recordMode = RecordMode.MILESTONE,
            milestoneLevel = MilestoneLevel.KEY_NODE, quantity = null, difficultyScore = 1.5)
        val edited = linked.copy(userEdited = true, title = "改名", milestoneLevel = MilestoneLevel.EXPLORE)
        fun score(vararg rows: DoneRecord) = engine.calculate(rows.toList(), listOf(session), mapOf(session.id to 0.6))
        val single = score(linked)
        assertEquals(16.0, single.taskRawTotal, 0.0)
        assertEquals(30 * 1.225, single.focusBaseScore, 1e-12)
        assertEquals(single, score(linked, edited, linked))
        val decimal = linked.copy(difficultyScore = 1.35)
        assertEquals(score(decimal), score(decimal, decimal, decimal))
        assertEquals(single, score(linked, *Array(200) { edited }))
        assertEquals(16 + capped(20.0), score(linked, edited, task).taskRawTotal, 1e-12)
        assertEquals(30.0, score(linked.copy(difficultyScore = 1.4), edited.copy(difficultyScore = 0.6)).focusBaseScore, 1e-12)
        assertEquals(0.0, score(edited.copy(dateKey = "2026-02-02")).taskRawTotal, 0.0)
        assertEquals(0.0, score(edited.copy(sourceFocusId = "g")).taskRawTotal, 0.0)
        assertEquals(0.0, engine.calculate(listOf(linked), listOf(session.copy(actualSeconds = 59))).rawScore, 0.0)
        val second = session.copy(id = "g")
        assertEquals(21.0, engine.calculate(listOf(linked, edited.copy(sourceFocusId = "g")),
            listOf(session, second)).taskRawTotal, 0.0)
        assertArrayEquals(doubleArrayOf(5.0, 10.0, 16.0, 24.0), MilestoneLevel.entries.map {
            score(edited.copy(milestoneLevel = it)).taskRawTotal
        }.toDoubleArray(), 0.0)
    }

    @Test fun focusGradientAndPlanDifficultyUseEffectiveMinutes() {
        fun minutes(n: Int, d: Double = 1.0) = engine.calculate(emptyList(),
            listOf(session.copy(plannedSeconds = n * 60, actualSeconds = n * 60)), mapOf(session.id to d))
        assertEquals(48, minutes(170).actionScore)
        assertEquals(65, minutes(270).actionScore)
        assertTrue(minutes(270).actionScore - minutes(170).actionScore in 15..20)
        assertEquals(82.0, minutes(100, 0.1).rawScore, 1e-12)
        assertEquals(145.0, minutes(100, 4.0).rawScore, 1e-12)
    }

    @Test fun standaloneCapIsAppliedOnceAndNeverCapsFocus() {
        val hard = task.copy(recordMode = RecordMode.MILESTONE, quantity = null,
            milestoneLevel = MilestoneLevel.BREAKTHROUGH, difficultyScore = 2.0)
        assertEquals(52.2, engine.taskScore(hard), 1e-12)
        assertEquals(47.85, engine.taskScore(task.copy(quantity = 1e10, difficultyScore = 2.0)), 1e-12)
        assertEquals(capped(104.4), total(hard, hard), 1e-12)
        val result = engine.calculate(List(1000) { hard }, listOf(session))
        assertEquals(90.0, result.taskRawTotal, 1e-12)
        assertEquals(120.0, result.rawScore, 1e-12)
    }

    @Test fun hugeFocusCapsAtHundredEvenWithMoreThanIntMaxSeconds() {
        val huge = session.copy(mode = FocusMode.STOPWATCH, actualSeconds = Int.MAX_VALUE, plannedSeconds = 0)
        val result = focus(huge, huge)
        assertEquals(2L * Int.MAX_VALUE, result.focusTotalSeconds)
        assertEquals(2.0 * Int.MAX_VALUE / 60, result.focusBaseScore, 1e-8)
        assertEquals(100, result.actionScore)
        assertEquals(100, engine.calculate(List(1000) { task.copy(habitId = null) }, listOf(huge)).actionScore)
    }

    @Test fun rejectsInvalidQuantitiesAndKeepsExtremeWeightsFinite() {
        for (value in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertEquals(0.0, total(task.copy(quantity = value)), 0.0)
            assertTrue(total(task.copy(referenceQuantitySnapshot = value, difficultyScore = value)).isFinite())
        }
        val huge = task.copy(quantity = Double.MAX_VALUE, referenceQuantitySnapshot = 0.01)
        assertEquals(capped(33.0 * 1.225), total(huge, huge.copy(difficultyScore = 5.0)), 1e-12)
        assertEquals(0, focus(session.copy(plannedSeconds = 0)).actionScore)
    }
}
