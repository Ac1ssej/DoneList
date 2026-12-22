package com.donelist.app.data.repository

import android.app.Application
import com.donelist.app.data.backup.*
import com.donelist.app.data.local.entity.*
import com.donelist.app.data.local.prefs.ActiveFocus
import com.donelist.app.data.local.prefs.UserPreferences
import com.donelist.app.di.AppContainer
import com.donelist.app.domain.engine.ActionScoreEngine
import com.donelist.app.domain.model.*
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HistoryRecalculationTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var app: AppContainer
    private val db get() = app.database
    private val day = "2026-01-10"
    private val task = DoneRecord(dateKey = day, title = "推导", recordMode = RecordMode.MILESTONE,
        milestoneLevel = MilestoneLevel.KEY_NODE, completedAt = 1, revision = 3, updatedAt = 123)

    @Before fun setup() {
        app = AppContainer(context)
        runBlocking { app.preferences.update { UserPreferences() } }
    }

    @After fun close() = runBlocking { app.close() }

    @Test fun verifiedSnapshotPrecedesStatsOnlyRecalculationAndNewerHandwritingStillWins() = runBlocking {
        val raw = requireNotNull(javaClass.getResource("/v2.2.0.json")).readText()
        val source = BackupValidator.parse(raw)
        app.backup.importJson(raw, ImportMode.REPLACE_ALL)
        val old = source.data.dailySummaries.single().copy(updatedAt = 100)
        val summaryOnly = old.copy(dateKey = "2026-01-09", scoreRulesVersion = 1)
        db.dailySummaries().save(listOf(old, summaryOnly))
        db.shieldLogs().save(source.data.streakShieldLogs)
        val other = source.data.focusSessions.single().copy(id = UUID.randomUUID().toString(),
            dateKey = "2026-01-08", updatedAt = 500, reflection = "")
        db.focusSessions().save(listOf(other))
        db.plans().saveLinks(source.data.focusPlanLinks.map { it.copy(sessionId = other.id) })
        db.doneRecords().save(listOf(task.copy(dateKey = "2026-01-07")))
        val before = BackupValidator.parse(app.backup.exportJson()).data
        app.widgetDay.value = ""
        assertEquals(4, withTimeout(10000) { app.recalculateAllHistory() })
        withTimeout(5000) { while (app.widgetDay.value.isEmpty()) delay(10) }
        val pre = app.backup.snapshots().single { it.name.startsWith("pre_recalc_") }
        assertEquals(before, BackupValidator.parse(pre.readText()).data)
        val after = BackupValidator.parse(app.backup.exportJson()).data
        assertEquals(before.doneRecords.map { it.copy(taskRawScore = ActionScoreEngine.taskScore(it)) }, after.doneRecords)
        assertEquals(before.copy(doneRecords = after.doneRecords, dailySummaries = after.dailySummaries), after)
        val stats = after.dailySummaries.associateBy { it.dateKey }
        assertTrue(stats.values.all { it.scoreRulesVersion == 3 })
        assertEquals(123L, stats.getValue("2026-01-07").updatedAt)
        val focusOnly = stats.getValue(other.dateKey)
        assertEquals(500L, focusOnly.updatedAt)
        assertEquals((901 + 0.45 * (-0.2 * 300 + 0.4 * 601)) / 60, focusOnly.focusBaseScore, 1e-9)
        assertEquals(0, stats.getValue(summaryOnly.dateKey).actionScore)
        val expected = ActionScoreEngine.calculate(source.data.doneRecords, source.data.focusSessions)
        val revised = old.copy(scoreRulesVersion = 3, actionScore = expected.actionScore,
            taskRawTotal = expected.taskRawTotal, focusBaseScore = expected.focusBaseScore)
        assertEquals(revised, stats.getValue(day))
        val newer = old.copy(summaryText = "另一台设备手写", updatedAt = 101)
        app.backup.importJson(backupJson.encodeToString(source.copy(data = source.data.copy(dailySummaries = listOf(newer)))),
            ImportMode.MERGE_BY_UUID)
        assertEquals(revised.copy(summaryText = newer.summaryText, updatedAt = 101), db.dailySummaries().find(day))
    }

    @Test fun failedSnapshotAndTransactionBothLeaveTheDatabaseUntouched() = runBlocking {
        db.doneRecords().save(listOf(task))
        val before = BackupValidator.parse(app.backup.exportJson()).data
        val directory = File(context.filesDir, "auto_backups")
        directory.writeText("blocked")
        assertTrue(runCatching { app.recalculateAllHistory() }.exceptionOrNull() is java.io.IOException)
        assertEquals(before, BackupValidator.parse(app.backup.exportJson()).data)
        assertTrue(directory.delete())
        db.doneRecords().save(listOf(task.copy(taskRawScore = 67.0)))
        assertTrue(runCatching { app.recalculateAllHistory() }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(app.backup.snapshots().isEmpty())
        assertEquals(67.0, db.doneRecords().find(task.id)!!.taskRawScore, 0.0)
        db.doneRecords().save(listOf(task))
        withContext(Dispatchers.IO) {
            db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER fail_recalc BEFORE UPDATE OF action_score ON daily_summaries
                BEGIN SELECT RAISE(ABORT, 'forced rollback'); END""")
        }
        val failure = runCatching { app.recalculateAllHistory() }.exceptionOrNull()
        assertTrue(failure.toString(), "forced rollback" in failure.toString())
        assertEquals(before, BackupValidator.parse(app.backup.exportJson()).data)
        assertEquals(before, BackupValidator.parse(app.backup.snapshots().single().readText()).data)
    }

    @Test fun runningFocusAndBothPendingAiPathsBlockBeforeSnapshotWithoutCancelling() = runBlocking {
        suspend fun rejected(message: String) {
            val failure = runCatching { withTimeout(5000) { app.recalculateAllHistory() } }.exceptionOrNull()
            assertEquals(message, failure?.message)
            assertTrue(app.backup.snapshots().none { it.name.startsWith("pre_recalc_") })
        }
        app.activeFocus.save(ActiveFocus("timer", ActiveFocus.Phase.FOCUS, FocusMode.STOPWATCH,
            "", 0, 0, 0, 0, 0, true, 0, 0, 0))
        rejected("请先结束或重置当前专注后再重算")
        app.activeFocus.save(null)
        // Hold the TLS handshake on loopback so neither request can finish before the guard runs.
        ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { endpoint ->
            app.preferences.update { it.copy(aiBaseUrl = "https://127.0.0.1:${endpoint.localPort}", aiApiKey = "test") }
            app.done.add(task)
            rejected("AI 正在整理分析中，请稍候再试")
            assertTrue(app.done.hasPendingWork())
            app.done.cancelPending()
            val session = FocusSession(dateKey = day, mode = FocusMode.STOPWATCH, plannedSeconds = 0,
                actualSeconds = 600, startedAt = 1, endedAt = 600001)
            db.focusSessions().save(listOf(session))
            assertTrue(app.focus.saveReflection(session.id, "完成测试"))
            rejected("AI 正在整理分析中，请稍候再试")
            assertTrue(app.focus.hasPendingWork())
            assertEquals(ExtractionStatus.PENDING, db.focusSessions().find(session.id)!!.extractionStatus)
            app.focus.cancelPending()
        }
    }

    @Test fun lockedSummaryTimestampSurvivesLinkMutationsTrackDeleteAndAsyncSuggestionAcrossBidirectionalMerge() = runBlocking {
        app.preferences.update { it.copy(aiMode = AiMode.OFFLINE_ONLY) }
        val planA = WeeklyPlan(sourceKey = "math", sourceLabel = "数学", weekStart = day, weekEnd = day, createdAt = 1, updatedAt = 1)
        val planB = WeeklyPlan(sourceKey = "cs", sourceLabel = "计科", weekStart = day, weekEnd = day, createdAt = 2, updatedAt = 2)
        val easy = PlanItem(planId = planA.id, code = "A1", title = "基础题", tag = "数学",
            estimatedMinutes = 60, difficultyAnchor = 0.8, createdAt = 1, updatedAt = 1)
        val hard = PlanItem(planId = planA.id, code = "A2", title = "压轴题", tag = "数学",
            estimatedMinutes = 60, difficultyAnchor = 2.0, createdAt = 1, updatedAt = 1)
        val extra = PlanItem(planId = planB.id, code = "B1", title = "系统实验", tag = "计科",
            estimatedMinutes = 60, difficultyAnchor = 1.8, createdAt = 2, updatedAt = 2)
        val session = FocusSession(dateKey = day, mode = FocusMode.STOPWATCH, tag = "数学",
            plannedSeconds = 0, actualSeconds = 3600, startedAt = 1, endedAt = 3600001, updatedAt = 100,
            planItemId = easy.id, planMatchLocked = true)
        db.plans().save(listOf(planA, planB))
        db.plans().saveItems(listOf(easy, hard, extra))
        db.focusSessions().save(listOf(session))
        db.plans().saveLinks(listOf(FocusPlanLink(session.id, easy.id, 3600, sortOrder = 0)))
        val initialStats = ActionScoreEngine.calculate(emptyList(), listOf(session), mapOf(session.id to easy.difficultyAnchor))
        val lockedAt = 1_000L
        db.dailySummaries().save(listOf(DailySummary(day, scoreRulesVersion = 3, actionScore = initialStats.actionScore,
            taskRawTotal = initialStats.taskRawTotal, focusTotalSeconds = initialStats.focusTotalSeconds,
            focusEfficiency = initialStats.focusEfficiency, focusBaseScore = initialStats.focusBaseScore, doneCount = 0,
            summaryText = "旧手写正文", summarySource = SummarySource.USER_EDITED, isUserLocked = true, updatedAt = lockedAt)))

        val deviceBBase = BackupValidator.parse(app.backup.exportJson())
        val deviceBBackup = backupJson.encodeToString(deviceBBase.copy(data = deviceBBase.data.copy(
            dailySummaries = listOf(deviceBBase.data.dailySummaries.single().copy(
                summaryText = "设备 B 新手写正文", updatedAt = lockedAt + 1_000L))
        )))

        // 1. Rebind to easy + hard -> score changes, locked text & updatedAt stay unchanged.
        assertTrue(app.focus.bindPlanItems(session.id, listOf(easy.id, hard.id)))
        val afterBind = requireNotNull(db.dailySummaries().find(day))
        assertTrue(afterBind.focusBaseScore > initialStats.focusBaseScore)
        assertEquals("旧手写正文", afterBind.summaryText)
        assertEquals(lockedAt, afterBind.updatedAt)

        // 2. Manual allocation favoring hard -> score changes again, updatedAt stays lockedAt.
        val revAfterBind = requireNotNull(db.focusSessions().find(session.id)).revision
        assertTrue(app.focus.updateAllocations(session.id, revAfterBind, mapOf(easy.id to 600, hard.id to 3000)))
        val afterAlloc = requireNotNull(db.dailySummaries().find(day))
        assertTrue(afterAlloc.focusBaseScore > afterBind.focusBaseScore)
        assertEquals("旧手写正文", afterAlloc.summaryText)
        assertEquals(lockedAt, afterAlloc.updatedAt)

        // 3. Delete single linked item -> score recalculates, updatedAt stays lockedAt.
        app.plans.deleteItem(hard.id)
        val afterItemDelete = requireNotNull(db.dailySummaries().find(day))
        assertTrue(afterItemDelete.focusBaseScore < afterAlloc.focusBaseScore)
        assertEquals("旧手写正文", afterItemDelete.summaryText)
        assertEquals(lockedAt, afterItemDelete.updatedAt)

        // 4. Rebind to planB item and delete whole track -> score recalculates, updatedAt stays lockedAt.
        assertTrue(app.focus.bindPlanItems(session.id, listOf(extra.id)))
        val afterRebindB = requireNotNull(db.dailySummaries().find(day))
        assertTrue(afterRebindB.focusBaseScore > afterItemDelete.focusBaseScore)
        app.plans.deletePlan(planB.id)
        val afterTrackDelete = requireNotNull(db.dailySummaries().find(day))
        assertTrue(afterTrackDelete.focusBaseScore < afterRebindB.focusBaseScore)
        assertEquals("旧手写正文", afterTrackDelete.summaryText)
        assertEquals(lockedAt, afterTrackDelete.updatedAt)

        // 5. Async AI summary suggestion publishes onto locked summary -> suggestion updates, updatedAt stays lockedAt.
        app.done.refresh(day).join()
        val afterSuggestion = requireNotNull(db.dailySummaries().find(day))
        assertFalse(afterSuggestion.pendingAiSuggestion.isNullOrBlank())
        assertEquals("旧手写正文", afterSuggestion.summaryText)
        assertEquals(lockedAt, afterSuggestion.updatedAt)

        // 6. Export Device A after mutations, then verify bidirectional MERGE_BY_UUID & idempotency.
        val deviceABackup = app.backup.exportJson()

        // B -> A: Device B's newer handwriting wins over Device A's mutated-day old handwriting.
        app.backup.importJson(deviceBBackup, ImportMode.MERGE_BY_UUID)
        val mergedBIntoA = requireNotNull(db.dailySummaries().find(day))
        assertEquals("设备 B 新手写正文", mergedBIntoA.summaryText)
        assertEquals(lockedAt + 1_000L, mergedBIntoA.updatedAt)
        app.backup.importJson(deviceBBackup, ImportMode.MERGE_BY_UUID)
        assertEquals(mergedBIntoA, db.dailySummaries().find(day))

        // A -> B: Device B restores its own state, then merges Device A -> Device B's newer handwriting still wins.
        app.backup.importJson(deviceBBackup, ImportMode.REPLACE_ALL)
        app.backup.importJson(deviceABackup, ImportMode.MERGE_BY_UUID)
        val mergedAIntoB = requireNotNull(db.dailySummaries().find(day))
        assertEquals("设备 B 新手写正文", mergedAIntoB.summaryText)
        assertEquals(lockedAt + 1_000L, mergedAIntoB.updatedAt)
        app.backup.importJson(deviceABackup, ImportMode.MERGE_BY_UUID)
        assertEquals(mergedAIntoB, db.dailySummaries().find(day))
    }
}
