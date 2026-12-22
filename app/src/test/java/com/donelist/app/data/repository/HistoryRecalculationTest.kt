package com.donelist.app.data.repository

import android.app.Application
import com.donelist.app.data.backup.*
import com.donelist.app.data.local.entity.*
import com.donelist.app.data.local.prefs.ActiveFocus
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
}
