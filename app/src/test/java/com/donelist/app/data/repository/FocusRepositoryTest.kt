package com.donelist.app.data.repository

import android.app.Application
import androidx.datastore.preferences.core.*
import androidx.room.Room
import com.donelist.app.data.ai.OfflineAiEngine
import com.donelist.app.data.backup.*
import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.prefs.*
import com.donelist.app.data.local.prefs.ActiveFocus.Phase
import com.donelist.app.domain.engine.*
import com.donelist.app.domain.model.*
import java.io.File
import java.time.*
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FocusRepositoryTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var db: DoneListDatabase
    private lateinit var store: ActiveFocusStore
    private lateinit var focus: FocusRepository
    private val gate = BackupImportCoordinator({ store.current() != null })
    private val day = "2026-03-10"
    private val start = LocalDate.parse(day).atTime(23, 58).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private var now = FocusTime(500_000, start, 9)
    private val alarms = mutableListOf<ActiveFocus?>()
    private val reminders = mutableListOf<Phase>()
    private var changes = 0
    private fun repository() = FocusRepository(db, store, gate.mutex,
        RealtimeSummaryCoordinator(db, OfflineAiEngine, scope), { now },
        { timer, _ -> alarms += timer }, { reminders += it }, { changes++ })

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), DoneListDatabase::class.java)
            .allowMainThreadQueries().build()
        store = ActiveFocusStore(PreferenceDataStoreFactory.create(scope = scope) {
            File(folder.root, "timer.preferences_pb")
        })
        focus = repository()
    }

    @After fun close() = runBlocking {
        scope.coroutineContext.job.cancelAndJoin()
        db.close()
    }

    private fun advance(ms: Long) { now = now.copy(elapsed = now.elapsed + ms, wall = now.wall + ms) }

    @Test fun delayedRecoverySettlesAtDeadlineOnceEvenAcrossMidnightAndCrashReplay() = runBlocking {
        focus.start(FocusMode.COUNTDOWN, 1, "读书")
        val running = store.current()!!
        advance(600_000)
        coroutineScope { repeat(3) { launch { focus.recover() } } }
        assertNull(store.current())
        val row = db.focusSessions().all().single()
        assertEquals(running.sessionId, row.id)
        assertEquals(start + 60_000, row.endedAt)
        assertEquals(day, row.dateKey)
        assertEquals(60, row.actualSeconds)
        assertEquals(FlowState.STEADY, row.flowState)
        assertEquals(60L, db.dailySummaries().find(day)!!.focusTotalSeconds)
        store.save(running)
        repository().recover()
        assertEquals(listOf(row), db.focusSessions().all())
        assertEquals(1, changes)
        assertEquals(listOf(Phase.FOCUS), reminders)
        assertNull(alarms.last())
        assertNull(store.current())
    }

    @Test fun pauseRetainsFractionResetCarriesOnceAndEarlyFinishClearsPenalty() = runBlocking {
        focus.start(FocusMode.COUNTDOWN, 15, "")
        advance(80_000)
        focus.reset()
        assertNull(store.current())
        assertEquals(1, store.pendingResets())
        focus.start(FocusMode.COUNTDOWN, 15, "")
        advance(59_800)
        focus.pause()
        advance(300_000)
        focus.finish()
        assertTrue(db.focusSessions().all().isEmpty())
        assertFalse(store.current()!!.isRunning)
        focus.resume()
        advance(200)
        focus.finish()
        val row = db.focusSessions().all().single()
        assertEquals(60, row.actualSeconds)
        assertEquals(1, row.pauseCount)
        assertEquals(1, row.resetCount)
        assertEquals(0, store.pendingResets())
        assertTrue(reminders.isEmpty())
        focus.start(FocusMode.STOPWATCH, 0, "")
        assertEquals(0, store.current()!!.resetCount)
    }

    @Test fun sameBootUsesMonotonicTimeAndRebootReanchorsUsingWallTime() = runBlocking {
        focus.start(FocusMode.COUNTDOWN, 2, "")
        now = now.copy(elapsed = now.elapsed + 40_000, wall = start + 900_000)
        repository().recover()
        assertEquals(40_000L, store.current()!!.elapsedMs(now))
        now = FocusTime(2000, start + 80_000, 10)
        repository().recover()
        assertEquals(10, store.current()!!.bootCount)
        assertEquals(80, store.current()!!.accumulatedSeconds)
        advance(80_000)
        repository().recover()
        val saved = db.focusSessions().all().single()
        assertEquals(120, saved.actualSeconds)
        assertEquals(start + 120_000, saved.endedAt)
        assertEquals("2026-03-11", saved.dateKey)
    }

    @Test fun backwardClockAfterRebootNeverSubtractsAccumulatedTime() = runBlocking {
        focus.start(FocusMode.STOPWATCH, 0, "")
        advance(40_000)
        focus.pause()
        focus.resume()
        now = FocusTime(1234, start - 1000, 10)
        repository().recover()
        assertEquals(40_000L, store.current()!!.elapsedMs(now))
    }

    @Test fun ratingRecalculatesExistingRowAndDeletionRemovesItsContribution() = runBlocking {
        focus.start(FocusMode.STOPWATCH, 0, "实验")
        advance(3_600_000)
        focus.finish()
        val row = db.focusSessions().all().single()
        assertEquals(0, row.plannedSeconds)
        assertEquals(row, focus.rating.value)
        val before = db.dailySummaries().find(row.dateKey)!!
        focus.rate(row.id, FlowState.HIGH_FLOW)
        val rated = db.focusSessions().all().single()
        assertEquals(row.id, rated.id)
        assertTrue(rated.updatedAt > row.updatedAt)
        assertEquals(FlowState.HIGH_FLOW, rated.flowState)
        assertEquals(ActionScoreEngine.efficiency(rated), rated.efficiencyFactor, 0.0)
        val after = db.dailySummaries().find(row.dateKey)!!
        assertTrue(after.actionScore > before.actionScore)
        assertEquals(3600L, after.focusTotalSeconds)
        assertEquals(rated.efficiencyFactor, after.focusEfficiency, 1e-8)
        focus.delete(row.id)
        assertEquals(0, db.dailySummaries().find(row.dateKey)!!.actionScore)
        assertEquals(3, changes)
    }

    @Test fun breakOnlyRemindsAndNeverAddsFocus() = runBlocking {
        focus.start(FocusMode.POMODORO, 1, "")
        advance(60_000)
        focus.recover()
        assertTrue(focus.offerBreak.value)
        focus.start(FocusMode.POMODORO, 5, "", Phase.BREAK)
        advance(300_000)
        focus.recover()
        focus.recover()
        assertEquals(listOf(Phase.FOCUS, Phase.BREAK), reminders)
        assertEquals(1, db.focusSessions().all().size)
        assertEquals(60L, db.dailySummaries().all().single().focusTotalSeconds)
        assertEquals(1, changes)
        assertNull(store.current())
    }

    @Test fun activeTimerBlocksImportBeforeSnapshotAndResetAllowsImport() = runBlocking {
        val prefs = UserPreferencesStore(PreferenceDataStoreFactory.create(scope = scope) {
            File(folder.root, "settings.preferences_pb")
        })
        var refreshed = false
        val backup = BackupRepository(db, prefs, folder.root, scope, gate, "1", onImported = { refreshed = true })
        val json = backup.exportJson()
        focus.start(FocusMode.COUNTDOWN, 25, "")
        val error = runCatching { backup.importJson(json, ImportMode.REPLACE_ALL) }.exceptionOrNull()
        assertEquals("请先结束或重置当前专注后再导入", error?.message)
        assertTrue(backup.snapshots().isEmpty())
        assertFalse(refreshed)
        focus.reset()
        backup.importJson(json, ImportMode.REPLACE_ALL)
        assertTrue(refreshed)
        assertTrue(backup.snapshots().single().name.startsWith("pre_import_"))
    }

    @Test fun legacyTimerJsonRestoresEveryFieldAndRunningBreakNeverScores() = runBlocking {
        val data = PreferenceDataStoreFactory.create(scope = scope) { File(folder.root, "legacy.preferences_pb") }
        store = ActiveFocusStore(data)
        focus = repository()
        for (phase in Phase.entries) {
            data.edit { it[stringPreferencesKey("session")] = """{
                "sessionId":"legacy","phase":"$phase","mode":"POMODORO","tag":"阅读",
                "plannedSeconds":180,"accumulatedSeconds":80,"partialMs":245,"anchorElapsedMs":${now.elapsed},
                "anchorWallMs":${now.wall},"bootCount":9,"isRunning":true,"pauseCount":3,"resetCount":1,
                "startedAtWallMs":${now.wall - 80245}
            }""" }
            assertEquals(ActiveFocus("legacy", phase, FocusMode.COUNTDOWN, "阅读", 180, 80,
                now.elapsed, now.wall, 9, true, 3, 1, now.wall - 80245, 245, true), store.current())
            advance(99_755)
            focus.recover()
            if (phase == Phase.FOCUS) assertTrue(focus.offerBreak.value)
            assertNull(store.current())
        }
        assertEquals(listOf(Phase.FOCUS, Phase.BREAK), reminders)
        assertEquals(180, db.focusSessions().all().single().actualSeconds)
        data.edit { it[stringPreferencesKey("settings")] = """{"defaultFocusMinutes":45,"obsolete":true}""" }
        assertEquals(UserPreferences(defaultFocusMinutes = 45), UserPreferencesStore(data).current())
    }

    @Test fun countdownBreakUsesOptInAndRequiresAnOffer() = runBlocking {
        assertTrue(runCatching { focus.start(FocusMode.COUNTDOWN, 5, "", Phase.BREAK) }.isFailure)
        focus.start(FocusMode.COUNTDOWN, 1, "", breakAfterFocus = true)
        advance(60_000)
        focus.recover()
        assertTrue(focus.offerBreak.value)
        focus.start(FocusMode.COUNTDOWN, 5, "", Phase.BREAK)
        assertEquals(Phase.BREAK, store.current()?.phase)
    }

    @Test fun manualSessionsUseEndDayAndRealElapsedTimeIncludingBothLimits() = runBlocking {
        val date = LocalDate.parse(day)
        suspend fun add(start: String, end: String, dateKey: LocalDate = date) =
            focus.addManualSession(dateKey, LocalTime.parse(start), LocalTime.parse(end), " 数学 ", "推导完成")
        val midnight = add("23:40", "00:20")
        assertEquals(day, midnight.dateKey)
        assertEquals(date.minusDays(1), Instant.ofEpochMilli(midnight.startedAt).atZone(ZoneId.systemDefault()).toLocalDate())
        assertEquals(2400, midnight.actualSeconds)
        assertEquals(2400, midnight.plannedSeconds)
        assertEquals(now.wall, midnight.updatedAt)
        assertEquals("数学", midnight.tag)
        assertEquals("推导完成", midnight.reflection)
        assertEquals(FocusMode.COUNTDOWN, midnight.mode)
        assertEquals(FocusSource.MANUAL, midnight.source)
        assertEquals(0, midnight.pauseCount + midnight.resetCount)
        assertEquals(60, add("01:00", "01:01").actualSeconds)
        assertEquals(28800, add("02:00", "10:00").actualSeconds)
        for ((start, end) in listOf("01:00" to "01:00:59", "01:00" to "09:00:01", "23:00" to "23:59")) {
            assertTrue(runCatching { add(start, end) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(runCatching { add("00:00", "00:01", date.plusDays(1)) }.isFailure)
        assertEquals(3, changes)
        assertEquals(31260L, db.dailySummaries().all().single().focusTotalSeconds)
        assertEquals(2, db.dailySummaries().all().single().scoreRulesVersion)
    }
}
