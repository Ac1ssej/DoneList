package com.donelist.app.data.repository

import android.app.Application
import androidx.datastore.preferences.core.*
import androidx.room.Room
import com.donelist.app.data.ai.*
import com.donelist.app.data.backup.*
import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.entity.*
import com.donelist.app.data.local.prefs.*
import com.donelist.app.data.local.prefs.ActiveFocus.Phase
import com.donelist.app.domain.engine.*
import com.donelist.app.domain.model.*
import java.io.File
import java.time.*
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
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
    private lateinit var summaries: RealtimeSummaryCoordinator
    private val gate = BackupImportCoordinator({ store.current() != null }, {
        focus.cancelPending()
        summaries.cancelPending()
    })
    private var settings = UserPreferences()
    private data class Analysis(val input: FocusReflectionInput, val job: Job,
                                val result: CompletableDeferred<FocusAnalysisResult> = CompletableDeferred())
    private val requests = Channel<Analysis>(Channel.UNLIMITED)
    private val ai = HybridAiRouter({ settings }, object : AiEngine by OfflineAiEngine {
        override suspend fun analyzeFocusReflection(input: FocusReflectionInput): FocusAnalysisResult {
            val call = Analysis(input, currentCoroutineContext().job)
            requests.send(call)
            return call.result.await()
        }
    })
    private val day = "2026-03-10"
    private val start = LocalDate.parse(day).atTime(23, 58).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private var now = FocusTime(500_000, start, 9)
    private val alarms = mutableListOf<ActiveFocus?>()
    private val reminders = mutableListOf<Phase>()
    private var changes = 0
    private var cutoff = 0
    private fun repository() = FocusRepository(db, store, gate.mutex,
        summaries, ai, scope, { now },
        { timer, _ -> alarms += timer }, { reminders += it }, { changes++ }, cutoffHour = { cutoff })

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), DoneListDatabase::class.java)
            .allowMainThreadQueries().build()
        store = ActiveFocusStore(PreferenceDataStoreFactory.create(scope = scope) {
            File(folder.root, "timer.preferences_pb")
        })
        summaries = RealtimeSummaryCoordinator(db, OfflineAiEngine, scope)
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
        focus.start(FocusMode.COUNTDOWN, 1, "", breakAfterFocus = true)
        advance(60_000)
        focus.recover()
        assertTrue(focus.offerBreak.value)
        focus.start(FocusMode.COUNTDOWN, 5, "", Phase.BREAK)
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
        assertEquals(3, db.dailySummaries().all().single().scoreRulesVersion)
    }

    private fun enableOnline() { settings = settings.copy(aiApiKey = "test") }
    private suspend fun request() = withTimeout(5000) { requests.receive() }
    private suspend fun session() = db.focusSessions().all().single()
    private suspend fun records() = db.doneRecords().all()
    private suspend fun manual(text: String = "") = focus.addManualSession(
        LocalDate.parse(day), LocalTime.of(8, 0), LocalTime.of(8, 25), "研究", text)

    private suspend fun Analysis.finish(vararg titles: String) {
        result.complete(FocusAnalysisResult(1.32, "终评", titles.map {
            ExtractedTaskItem(it, "细节", 1.6, MilestoneLevel.KEY_NODE, "成果")
        }))
        withTimeout(5000) { job.join() }
    }

    private fun backup(): BackupRepository {
        val prefs = UserPreferencesStore(PreferenceDataStoreFactory.create(scope = scope) {
            File(folder.root, "backup.preferences_pb")
        })
        return BackupRepository(db, prefs, folder.root, scope, gate, "2.0.0")
    }

    @Test fun offlineCommitIsImmediateAndClearRestoresFlowEfficiency() = runBlocking {
        val id = manual().id
        focus.rate(id, FlowState.DISTRACTED)
        assertTrue(focus.saveReflection(id, "跑通实验。推导公式"))
        val row = session()
        assertEquals(ExtractionStatus.DONE, row.extractionStatus)
        assertEquals(2L, row.revision)
        assertEquals(row.aiIntensity, row.efficiencyFactor, 0.0)
        assertTrue(row.aiIntensity > 1.0)
        assertEquals(setOf("跑通实验", "推导公式"), records().map { it.title }.toSet())
        for (task in records()) {
            assertTrue(task.isAiExtracted && !task.userEdited)
            assertEquals(id, task.sourceFocusId)
            assertEquals(row.endedAt, task.completedAt)
            assertEquals(day, task.dateKey)
            assertEquals("研究", task.tag)
            assertEquals(RecordMode.MILESTONE, task.recordMode)
            assertNull(task.quantity)
            assertEquals(DifficultySource.AI_OFFLINE, task.difficultySource)
            assertEquals(ActionScoreEngine.taskScore(task), task.taskRawScore, 0.0)
        }
        val stats = db.dailySummaries().all().single()
        assertEquals(2, stats.doneCount)
        assertEquals(3, stats.scoreRulesVersion)
        assertEquals(ActionScoreEngine.calculate(records(), listOf(row)).actionScore, stats.actionScore)
        assertTrue(requests.tryReceive().isFailure)
        assertTrue(focus.saveReflection(id, "  "))
        assertEquals(ExtractionStatus.NONE, session().extractionStatus)
        assertEquals(1.0, session().aiIntensity, 0.0)
        assertEquals("", session().aiIntensityReason)
        assertEquals(0.85, session().efficiencyFactor, 0.0)
        assertTrue(records().isEmpty())
        assertEquals(0, db.dailySummaries().all().single().doneCount)
    }

    @Test fun manualReflectionCommitsAndRefreshesBeforeOnlineThenDiscardsSupersededResults() = runBlocking {
        enableOnline()
        val saved = manual("推导公式")
        val old = request()
        assertEquals(FocusSource.MANUAL, old.input.source)
        assertEquals("08:00–08:25", old.input.timeRange)
        assertEquals(ExtractionStatus.PENDING, saved.extractionStatus)
        assertEquals(saved, session())
        assertEquals("推导公式", records().single().title)
        assertEquals(1, changes)
        assertTrue(summaries.refreshing(day).value)
        withTimeout(5000) { assertTrue(focus.saveReflection(saved.id, "复现实验")) }
        val latest = request()
        latest.finish("在线成果")
        val final = session()
        assertEquals(ExtractionStatus.DONE, final.extractionStatus)
        assertEquals(1.32, final.efficiencyFactor, 0.0)
        assertEquals(3, changes)
        assertEquals("在线成果", records().single().title)
        assertEquals(DifficultySource.AI_ONLINE, records().single().difficultySource)
        assertEquals(1.32, db.dailySummaries().all().single().focusEfficiency, 1e-10)
        old.finish("过期成果")
        assertEquals(final, session())
        assertEquals("在线成果", records().single().title)
        assertEquals(3, changes)
    }

    @Test fun lateSuccessAndFailureCannotResurrectDeletedOrClearedAnalysis() = runBlocking {
        enableOnline()
        val id = manual("推导公式").id
        val old = request()
        focus.saveReflection(id, "")
        old.finish("已清空")
        assertEquals(ExtractionStatus.NONE, session().extractionStatus)
        assertTrue(records().isEmpty())
        focus.saveReflection(id, "复习数学")
        val obsolete = request()
        focus.saveReflection(id, "调试代码")
        val last = request()
        obsolete.result.completeExceptionally(java.io.IOException())
        withTimeout(5000) { obsolete.job.join() }
        assertEquals(ExtractionStatus.PENDING, session().extractionStatus)
        focus.delete(id)
        last.finish("不能复活")
        assertTrue(db.focusSessions().all().isEmpty())
        assertTrue(records().isEmpty())
        assertEquals(0, db.dailySummaries().all().single().actionScore)
        assertFalse(focus.saveReflection(id, "不存在"))
    }

    @Test fun failureKeepsOfflineRowsAndRetryDoesNotRepeatTheOfflinePass() = runBlocking {
        enableOnline()
        val row = manual("跑通模型")
        val call = request()
        val before = records()
        call.result.completeExceptionally(java.io.IOException("offline"))
        withTimeout(5000) { call.job.join() }
        assertEquals(ExtractionStatus.FAILED, session().extractionStatus)
        assertEquals(row.aiIntensity, session().aiIntensity, 0.0)
        assertEquals(before, records())
        assertTrue(focus.retryAnalysis(row.id))
        val retry = request()
        assertEquals(ExtractionStatus.PENDING, session().extractionStatus)
        assertFalse(focus.retryAnalysis(row.id))
        assertEquals(before, records())
        retry.finish("终评成果")
        assertEquals(ExtractionStatus.DONE, session().extractionStatus)
        assertEquals("终评成果", records().single().title)
        assertFalse(focus.retryAnalysis(row.id))
    }

    @Test fun manualLockInvalidatesPendingRevisionAndSurvivesLaterAnalysisAndClear() = runBlocking {
        enableOnline()
        val row = manual("复习数学")
        val call = request()
        assertTrue(focus.updateIntensity(row.id, 0.72))
        val locked = session()
        assertTrue(locked.intensityLocked)
        assertEquals(row.revision + 1, locked.revision)
        assertEquals(ExtractionStatus.DONE, locked.extractionStatus)
        assertEquals(0.72, db.dailySummaries().all().single().focusEfficiency, 1e-10)
        call.finish("失效")
        assertEquals(locked, session())
        focus.saveReflection(row.id, "推导公式")
        request().finish("新成果")
        assertEquals("新成果", records().single().title)
        assertEquals(0.72, session().aiIntensity, 0.0)
        focus.saveReflection(row.id, "")
        assertTrue(records().isEmpty())
        assertEquals(0.72, session().efficiencyFactor, 0.0)
        assertTrue(runCatching { focus.updateIntensity(row.id, 1.36) }.isFailure)
    }

    @Test fun editedChildrenSurviveBothPassesAndDetachOnFocusDeletion() = runBlocking {
        enableOnline()
        val id = manual("实现接口").id
        val online = request()
        val done = DoneRepository(db, ai, summaries, scope, gate.mutex)
        val original = records().single()
        assertTrue(done.edit(original.copy(title = "  API   Test ", sourceFocusId = null,
            isAiExtracted = false, userEdited = false), 1.4))
        val protected = records().single()
        assertEquals(id, protected.sourceFocusId)
        assertTrue(protected.userEdited && protected.isAiExtracted)
        online.finish("api test", "新成果", " 新成果 ")
        assertEquals(2, records().size)
        assertTrue(protected in records())
        focus.saveReflection(id, "api test；修正错误")
        assertEquals(setOf(protected.title, "修正错误"), records().map { it.title }.toSet())
        request().finish("API Test", "修订")
        assertTrue(protected in records())
        focus.saveReflection(id, "")
        assertEquals(listOf(protected), records())
        focus.saveReflection(id, "同步成果")
        val pending = request()
        focus.delete(id)
        pending.finish("晚到")
        val independent = records().single()
        assertEquals(protected.id, independent.id)
        assertEquals(protected.title, independent.title)
        assertTrue(independent.userEdited && !independent.isAiExtracted)
        assertNull(independent.sourceFocusId)
        assertEquals(-90 * kotlin.math.expm1(-independent.taskRawScore / 90), db.dailySummaries().all().single().taskRawTotal, 1e-10)
        assertEquals(independent, BackupValidator.parse(backup().exportJson()).data.doneRecords.single())
    }

    @Test fun startupAndRestoreSettlePendingWithoutChangingUserData() = runBlocking {
        val row = manual("推导公式").copy(extractionStatus = ExtractionStatus.PENDING)
        db.focusSessions().save(listOf(row))
        val backup = backup()
        val text = backup.exportJson()
        val offline = records()
        focus = repository()
        gate.mutex.withLock { assertEquals(row.copy(extractionStatus = ExtractionStatus.DONE), session()) }
        for (mode in ImportMode.entries) {
            db.focusSessions().clear()
            db.doneRecords().clear()
            backup.importJson(text, mode)
            assertEquals(row.copy(extractionStatus = ExtractionStatus.DONE), session())
            assertEquals(offline, records())
        }
    }

    @Test fun importingSameIdAndRevisionCancelsAndJoinsWithoutCrossImportWrites() = runBlocking {
        enableOnline()
        val row = manual("离线成果")
        val pending = request()
        val backup = backup()
        val text = withTimeout(5000) { backup.exportJson() }
        val offline = records()
        withTimeout(5000) { backup.importJson(text, ImportMode.REPLACE_ALL) }
        assertTrue(pending.job.isCancelled && pending.job.isCompleted)
        pending.finish("不应写入")
        assertEquals(row.copy(extractionStatus = ExtractionStatus.DONE), session())
        assertEquals(offline, records())
        assertFalse(summaries.refreshing(day).value)
    }

    @Test fun failedOnlineWriteRollsBackReplacementAndMarksOnlyThisRevisionFailed() = runBlocking {
        enableOnline()
        val row = manual("跑通实验")
        val offline = records()
        val stats = db.dailySummaries().all().single()
        db.openHelper.writableDatabase.execSQL("""
            CREATE TRIGGER reject_online BEFORE INSERT ON done_records WHEN NEW.difficulty_source = 'AI_ONLINE'
            BEGIN SELECT RAISE(ABORT, 'test rollback'); END
        """)
        request().finish("替换结果")
        assertEquals(ExtractionStatus.FAILED, session().extractionStatus)
        assertEquals(row.aiIntensity, session().aiIntensity, 0.0)
        assertEquals(offline, records())
        assertEquals(stats, db.dailySummaries().all().single())
    }

    private suspend fun installPlan(): PlanItem {
        val p = WeeklyPlan(sourceKey = "a", sourceLabel = "研究", weekStart = day, weekEnd = day, createdAt = 1)
        val item = PlanItem(planId = p.id, code = "CS-4", title = "补码", tag = "研究",
            substepsJson = """["补码"]""", createdAt = 1)
        db.plans().save(listOf(p))
        db.plans().saveItems(listOf(item))
        return item
    }

    @Test fun lockedUnbindInvalidatesResponseAndKeepsEditedChildAndScore() = runBlocking {
        val item = installPlan()
        enableOnline()
        val s = focus.addManualSession(LocalDate.parse(day), LocalTime.of(8,0), LocalTime.of(8,25),
            "研究","推导补码。实现接口",planItemId = item.id)
        val call = request()
        assertTrue(focus.hasPendingWork())
        assertEquals(item.id, call.input.boundPlanItem?.id)
        assertTrue(call.input.candidatePlanItems.isEmpty())
        assertTrue(records().all { it.planItemId == item.id && "补码" in it.matchedSubstepsJson })
        val protected = records().first().copy(userEdited = true)
        db.doneRecords().save(listOf(protected))
        val summary = db.dailySummaries().all().single()
        focus.bindPlanItem(s.id, null)
        call.finish("旧评估")
        assertFalse(focus.hasPendingWork())
        assertTrue(session().planMatchLocked && session().planItemId == null)
        assertEquals(ExtractionStatus.DONE, session().extractionStatus)
        assertEquals(protected, records().first { it.userEdited })
        assertNull(records().first { !it.userEdited }.planItemId)
        assertEquals(summary.actionScore, db.dailySummaries().all().single().actionScore)
        focus.saveReflection(s.id, "复习补码")
        val unbound = request()
        assertTrue(unbound.input.candidatePlanItems.isEmpty())
        unbound.finish("复习")
        assertNull(session().planItemId)
    }

    @Test fun staleCandidatesAndTimerDeletionCannotChangeScoreOrLeavePending() = runBlocking {
        val item = installPlan()
        enableOnline()
        val s = manual("推导补码")
        val call = request()
        assertEquals(item.id, s.planItemId)
        db.plans().saveItems(listOf(item.copy(title = "新任务", updatedAt = 2)))
        val before = records()
        call.finish("过期")
        assertEquals(ExtractionStatus.DONE, session().extractionStatus)
        assertEquals(before, records())
        focus.start(FocusMode.COUNTDOWN,1,"研究",planItemId = item.id)
        assertTrue(store.current()!!.planMatchLocked)
        PlanRepository(db,gate.mutex,{ store.current()?.referencedPlanItemIds().orEmpty() }) {}.deleteItem(item.id)
        advance(60000)
        focus.finish()
        val timer = db.focusSessions().all().single { it.id != s.id }
        assertNull(timer.planItemId)
        assertFalse(timer.planMatchLocked)
    }

    @Test fun autoCandidatesOmitCompletedItemsButKeepUnlockedPreviousMatchesOnReanalysis() = runBlocking {
        val (a, b) = pair()
        db.plans().markDone(b.id, 10)
        assertEquals(listOf(a.id), db.plans().candidates(day).map { it.id })
        val row = manual("今天很投入")
        assertFalse(row.planMatchLocked)
        assertEquals(a.id, row.planItemId)
        assertTrue(records().isEmpty())
        db.plans().markDone(a.id, 11)
        assertTrue(db.plans().candidates(day).isEmpty())
        assertEquals(listOf(a.id), db.plans().inputFor(row).candidatePlanItems.map { it.id })
        assertTrue(focus.saveReflection(row.id, "今天很专注"))
        assertEquals(a.id, session().planItemId)
        assertTrue(focus.bindPlanItem(row.id, b.id))
        assertEquals(b.id, db.plans().inputFor(session()).boundPlanItem!!.id)
        assertEquals(PlanItemStatus.DONE, db.plans().item(b.id)!!.externalStatus)
    }

    @Test fun fullSetIsMatchedBeforeTruncationAndSummaryContainsCumulativeProgress() = runBlocking {
        val item = installPlan()
        val extra = (1..40).map { item.copy(id = "x$it", code = "CS-X$it", title = "其他",
            difficultyContext = "难".repeat(150), priority = PlanPriority.MUST, substepsJson = """["${"多".repeat(120)}"]""") }
        db.plans().saveItems(extra)
        enableOnline()
        val row = manual("推导了 CS-4 的补码")
        val input = request().input
        assertEquals(item.id, input.candidatePlanItems.first().id)
        assertTrue(input.candidatePlanItems.all { it.ambiguousTag })
        assertTrue(input.candidatePlanItems.size <= 25)
        assertTrue(kotlinx.serialization.json.Json.encodeToString(input.candidatePlanItems).toByteArray().size <= 16384)
        assertEquals(item.id, row.planItemId)
        val context = summaries.context(day)
        assertEquals("CS-4",context.focus.single().planCode)
        assertEquals("CS-4",context.tasks.single().planCode)
        assertTrue("25/60" in OfflineAiEngine.generateDailySummary(context).text)
        focus.cancelPending()
    }

    @Test fun httpRetryCommitsExactlyOneFinalVersion() = runBlocking {
        enableOnline()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val body = """{"intensity":1.2,"intensityReason":"正常","matchedPlanItemId":null,"matchedSubsteps":[],
            "extractedTasks":[{"title":"在线整理","detailNote":"","difficulty":1.1,"milestoneLevel":"KEY_NODE","reason":"整理"}]}"""
        val client = okhttp3.OkHttpClient.Builder().addInterceptor {
            val response = """{"choices":[{"finish_reason":"stop","message":{"content":${kotlinx.serialization.json.JsonPrimitive(body)}}}]}"""
            okhttp3.Response.Builder().request(it.request()).protocol(okhttp3.Protocol.HTTP_1_1).message("test")
                .code(if (calls.incrementAndGet() == 1) 503 else 200).body(response.toResponseBody()).build()
        }.build()
        val local = HybridAiRouter({ settings }, DeepSeekAiClient({ settings },client))
        focus = FocusRepository(db,store,gate.mutex,summaries,local,scope,{ now },{ _,_ -> },{}, { changes++ })
        manual("推导公式")
        withTimeout(5000) { while (session().extractionStatus == ExtractionStatus.PENDING) delay(20) }
        gate.mutex.withLock {
            assertEquals(2,calls.get())
            assertEquals(2,changes)
            assertEquals("在线整理",records().single().title)
            assertEquals(1L,session().revision)
        }
    }

    @Test fun legacyBoundFocusUpgradesWithoutLosingElapsedTimeAndAllReferencesRoundTrip() = runBlocking {
        val legacy = ActiveFocus("old", Phase.FOCUS, FocusMode.STOPWATCH, "", 0, 120, now.elapsed,
            now.wall, now.boot, true, 0, 0, now.wall - 120000, planItemId = "a", planMatchLocked = true)
        store.save(legacy)
        val upgraded = store.current()!!
        assertEquals(listOf("a"), upgraded.planItemIds)
        assertEquals("a", upgraded.currentSegmentItemId)
        assertEquals(0, upgraded.currentSegmentStartElapsedSec)
        assertEquals(120000L, upgraded.elapsedMs(now))
        val extended = upgraded.copy(planItemIds = listOf("b"), currentSegmentItemId = "c",
            checkpoints = listOf(FocusCheckpoint("d", 12)), baseLinks = listOf(FocusPlanLink("old", "e", 120)),
            switchedInSession = true, extendingExisting = true, baseActualSeconds = 120, baseRevision = 5)
        store.save(extended)
        assertEquals(extended, store.current())
        assertEquals(setOf("a", "b", "c", "d", "e"), store.current()!!.referencedPlanItemIds())
    }

    @Test fun everySingleBindingWriteExportsValidV4AndReplayDoesNotDuplicateLinks() = runBlocking {
        val repository = backup()
        suspend fun snapshot() = BackupValidator.parse(repository.exportJson()).data
        val item = installPlan()
        focus.start(FocusMode.COUNTDOWN, 1, "研究", planItemId = item.id)
        val timer = store.current()!!
        advance(60000)
        focus.finish()
        val first = snapshot()
        assertEquals(FocusPlanLink(timer.sessionId, item.id, 60), first.focusPlanLinks.single())
        store.save(timer)
        focus.recover()
        assertEquals(first.focusPlanLinks, snapshot().focusPlanLinks)
        focus.delete(timer.sessionId)
        assertTrue(snapshot().focusPlanLinks.isEmpty())
        enableOnline()
        val row = manual("推导补码")
        val call = request()
        assertEquals(item.id, snapshot().focusPlanLinks.single().planItemId)
        call.result.complete(FocusAnalysisResult(1.1, "核验", emptyList(), matchedPlanItemId = item.id,
            matchedSubsteps = listOf("补码")))
        withTimeout(5000) { call.job.join() }
        assertEquals("""["补码"]""", snapshot().focusPlanLinks.single().matchedSubstepsJson)
        focus.bindPlanItem(row.id, null)
        assertTrue(snapshot().focusPlanLinks.isEmpty())
        focus.bindPlanItem(row.id, item.id)
        assertEquals(FocusPlanLink(row.id, item.id, 1500), snapshot().focusPlanLinks.single())
        focus.delete(row.id)
        assertTrue(snapshot().focusPlanLinks.isEmpty())
    }

    private suspend fun pair(): Pair<PlanItem, PlanItem> {
        val a = installPlan()
        val b = a.copy(id = "b", code = "LA-1", title = "矩阵", substepsJson = """["矩阵"]""")
        db.plans().saveItems(listOf(b))
        return a to b
    }

    @Test fun promptCombinesManualTimeCompletionFlowAndBothAnalysisPassesAtOneRevision() = runBlocking {
        val (a, b) = pair()
        val unrelated = a.copy(id = "other", code = "CS-9")
        db.plans().saveItems(listOf(unrelated))
        focus.start(FocusMode.STOPWATCH, 0, "研究", planItemIds = listOf(a.id, b.id))
        advance(901000)
        focus.finish()
        val initial = session()
        val notifications = changes
        enableOnline()
        val split = mapOf(a.id to 301, b.id to 600)
        val text = "推导补码 5 分钟，复习矩阵"
        assertTrue(withTimeout(5000) {
            focus.commitReflectionPrompt(initial.id, initial.revision, split,
                listOf(a.id, a.id, unrelated.id, "missing"), FlowState.HIGH_FLOW, text)
        })
        val call = request()
        val saved = session()
        assertEquals(initial.revision + 1, saved.revision)
        assertEquals(saved, focus.rating.value)
        assertEquals(notifications + 1, changes)
        assertEquals(PlanItemStatus.DONE, db.plans().item(a.id)!!.externalStatus)
        assertEquals(PlanItemStatus.PENDING, db.plans().item(b.id)!!.externalStatus)
        assertEquals(PlanItemStatus.PENDING, db.plans().item(unrelated.id)!!.externalStatus)
        assertEquals(FlowState.HIGH_FLOW, saved.flowState)
        assertTrue(saved.intensityLocked)
        assertEquals(1.15, saved.efficiencyFactor, 0.0)
        assertEquals(text, saved.reflection)
        assertEquals(ExtractionStatus.PENDING, saved.extractionStatus)
        assertEquals(listOf(a.id, b.id), call.input.bindings.map { it.id })
        assertEquals(setOf(a.id, b.id), records().map { it.planItemId }.toSet())
        suspend fun checkStatsAndLinks() {
            val links = db.plans().linksForSession(initial.id)
            assertEquals(split, links.associate { it.planItemId to it.allocatedSeconds })
            assertTrue(links.all { it.allocationSource == AllocationSource.MANUAL })
            val stats = db.dailySummaries().find(saved.dateKey)!!
            assertEquals(records().size, stats.doneCount)
            assertEquals(ActionScoreEngine.calculate(records(), listOf(session()),
                db.sessionDifficulties(listOf(session()))).actionScore, stats.actionScore)
        }
        checkStatsAndLinks()
        call.result.complete(FocusAnalysisResult(0.75, "终评", emptyList(),
            itemAllocations = mapOf(a.id to 9.0, b.id to 1.0)))
        withTimeout(5000) { call.job.join() }
        assertEquals(saved.revision, session().revision)
        assertEquals(1.15, session().aiIntensity, 0.0)
        assertEquals(ExtractionStatus.DONE, session().extractionStatus)
        checkStatsAndLinks()
    }

    @Test fun invalidPromptAndSqlFailureLeaveEveryRowRatingAndNotificationsIntact() = runBlocking {
        val (a, b) = pair()
        val c = a.copy(id = "c", code = "CS-5")
        db.plans().saveItems(listOf(c))
        focus.start(FocusMode.COUNTDOWN, 2, "", planItemIds = listOf(a.id, b.id, c.id))
        advance(120000)
        focus.finish()
        val old = session()
        val repo = backup()
        val before = BackupValidator.parse(repo.exportJson()).data
        val notifications = changes
        val valid = mapOf(a.id to 30, b.id to 90, c.id to 0)
        suspend fun submit(split: Map<String, Int>, revision: Long = old.revision) =
            focus.commitReflectionPrompt(old.id, revision, split, listOf(a.id), FlowState.DISTRACTED, "推导补码")
        assertFalse(submit(valid, old.revision + 1))
        assertFalse(focus.commitReflectionPrompt("missing", old.revision, valid))
        for (bad in listOf(valid - c.id, valid + ("unknown" to 0), valid + (c.id to 1),
            mapOf(a.id to -1, b.id to 121, c.id to 0),
            mapOf(a.id to Int.MAX_VALUE, b.id to Int.MAX_VALUE, c.id to 122))) assertFalse(submit(bad))
        assertEquals(before, BackupValidator.parse(repo.exportJson()).data)
        assertEquals(old, focus.rating.value)
        db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER fail_prompt BEFORE UPDATE OF action_score ON daily_summaries
            BEGIN SELECT RAISE(ABORT, 'forced rollback after all writes'); END""")
        assertFalse(submit(valid))
        assertEquals(before, BackupValidator.parse(repo.exportJson()).data)
        assertEquals(old, focus.rating.value)
        assertEquals(notifications, changes)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_prompt")
        assertTrue(focus.commitReflectionPrompt(old.id, old.revision, allocations = valid))
        assertEquals(old.revision + 1, session().revision)
        assertEquals(session(), focus.rating.value)
        assertEquals(valid, db.plans().linksForSession(old.id).associate { it.planItemId to it.allocatedSeconds })
        assertEquals(notifications + 1, changes)
    }

    @Test fun promptRespectsCheckpointsAndOnlySuccessfulStateChangeCancelsPendingAnalysis() = runBlocking {
        val (a, b) = pair()
        focus.start(FocusMode.COUNTDOWN, 10, "", planItemIds = listOf(a.id, b.id))
        advance(240000)
        focus.switchCheckpoint(b.id)
        advance(360000)
        focus.finish()
        val initial = session()
        enableOnline()
        assertTrue(focus.commitReflectionPrompt(initial.id, initial.revision, reflection = "复习矩阵 1 分钟，推导补码"))
        val call = request()
        val pending = session()
        assertEquals(ExtractionStatus.PENDING, pending.extractionStatus)
        assertFalse(focus.commitReflectionPrompt(initial.id, initial.revision, flowChoice = FlowState.DISTRACTED))
        assertFalse(call.job.isCancelled)
        assertEquals(pending, focus.rating.value)
        assertTrue(focus.commitReflectionPrompt(initial.id, pending.revision, flowChoice = FlowState.DISTRACTED))
        call.finish("失效终评")
        assertTrue(call.job.isCancelled)
        val saved = session()
        assertEquals(pending.revision + 1, saved.revision)
        assertEquals(ExtractionStatus.DONE, saved.extractionStatus)
        assertEquals(0.85, saved.efficiencyFactor, 0.0)
        assertEquals(pending.reflection, saved.reflection)
        assertTrue(records().none { it.title == "失效终评" })
        val links = db.plans().linksForSession(initial.id)
        assertEquals(listOf(240, 360), links.map { it.allocatedSeconds })
        assertTrue(links.all { it.allocationSource == AllocationSource.CHECKPOINT })
    }

    @Test fun weightedEstimatesAreScoreNeutralAndRealAllocationsRecalculateInsideWrites() = runBlocking {
        val (first, second) = pair()
        val a = first.copy(estimatedMinutes = 30, difficultyAnchor = 0.6)
        val b = second.copy(estimatedMinutes = 90, difficultyAnchor = 2.0)
        db.plans().saveItems(listOf(a, b))
        val plans = PlanRepository(db, gate.mutex, { emptySet() }) {}
        val ids = listOf(a.id, b.id)
        val row = focus.addManualSession(LocalDate.parse(day), LocalTime.of(8,0), LocalTime.of(9,0),
            "复习", planItemIds = ids)
        suspend fun stats() = db.dailySummaries().find(day)!!
        suspend fun links() = db.plans().linksForSession(row.id)
        val before = stats()
        assertEquals(60 * 1.135, before.focusBaseScore, 1e-10)
        val initial = links()
        plans.saveItem(a.copy(estimatedMinutes = 240))
        assertTrue(focus.bindPlanItems(row.id, ids))
        assertNotEquals(initial, links())
        assertTrue(links().all { it.allocationSource == AllocationSource.WEIGHTED })
        assertEquals(before.focusBaseScore, stats().focusBaseScore, 0.0)
        assertEquals(before.actionScore, stats().actionScore)

        assertTrue(focus.updateAllocations(row.id, session().revision, mapOf(a.id to 0, b.id to 3600)))
        assertEquals(87.0, stats().focusBaseScore, 1e-10)
        val manual = links()
        for (source in listOf(AllocationSource.CHECKPOINT, AllocationSource.AI)) {
            db.plans().saveLinks(listOf(manual[0].copy(allocationSource = AllocationSource.WEIGHTED),
                manual[1].copy(allocationSource = source)))
            assertEquals(2.0, db.sessionDifficulties(listOf(row)).getValue(row.id), 0.0)
        }
        db.plans().saveLinks(manual.map { it.copy(allocatedSeconds = 0) })
        assertEquals(1.3, db.sessionDifficulties(listOf(row)).getValue(row.id), 1e-10)
        db.plans().saveLinks(manual)
        plans.saveItem(b.copy(difficultyAnchor = 1.0))
        assertEquals(87.0, stats().focusBaseScore, 1e-10)
        plans.deleteItem(b.id)
        assertEquals(60 * 0.82, stats().focusBaseScore, 1e-10)
        assertTrue(focus.bindPlanItems(row.id, emptyList()))
        assertEquals(60.0, stats().focusBaseScore, 1e-10)
    }

    @Test fun linkChangesProtectLegacyDaysAndCreateMissingStatsAtomically() = runBlocking {
        val (a, b) = pair()
        val row = focus.addManualSession(LocalDate.parse(day), LocalTime.of(8,0), LocalTime.of(9,0), "研究")
        val legacy = DailySummary(day, scoreRulesVersion = 2, actionScore = 77, focusTotalSeconds = 3600, updatedAt = 1)
        db.dailySummaries().save(listOf(legacy))
        assertTrue(focus.bindPlanItems(row.id, listOf(a.id, b.id)))
        assertTrue(focus.updateAllocations(row.id, session().revision, mapOf(a.id to 1800, b.id to 1800)))
        assertEquals(legacy, db.dailySummaries().find(day))
        db.dailySummaries().clear()
        assertTrue(focus.bindPlanItem(row.id, b.id))
        assertEquals(3, db.dailySummaries().find(day)!!.scoreRulesVersion)
        val before = session()
        db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER reject_stats BEFORE UPDATE OF action_score ON daily_summaries
            BEGIN SELECT RAISE(ABORT, 'forced failure'); END""")
        assertTrue(runCatching { focus.bindPlanItem(row.id, a.id) }.isFailure)
        assertEquals(before, session())
        assertEquals(b.id, db.plans().linksForSession(row.id).single().planItemId)
    }

    @Test fun unswitchedMultiSelectionUsesRemainingWeightsAndRecoveryNeverDoubleCounts() = runBlocking {
        val (a, b) = pair()
        db.plans().saveItems(listOf(a.copy(estimatedMinutes = 20)))
        focus.start(FocusMode.COUNTDOWN, 10, "", planItemIds = listOf(a.id, b.id))
        val running = store.current()!!
        assertEquals(a.id, running.currentSegmentItemId)
        advance(600000)
        focus.recover()
        val row = session()
        val links = db.plans().linksForSession(row.id)
        assertEquals(listOf(150, 450), links.map { it.allocatedSeconds })
        assertTrue(links.all { it.allocationSource == AllocationSource.WEIGHTED })
        store.save(running)
        repository().recover()
        assertEquals(row, session())
        assertEquals(links, db.plans().linksForSession(row.id))
        assertEquals(1, reminders.size)
    }

    @Test fun restoredLegacyMultiSelectionKeepsUnknownPrefixAndSplitsOnlyThatPrefix() = runBlocking {
        val (a, b) = pair()
        focus.start(FocusMode.COUNTDOWN, 50, "", planItemIds = listOf(a.id, b.id))
        store.save(store.current()!!.copy(currentSegmentItemId = null))
        advance(2400000)
        val recovered = repository()
        recovered.recover()
        assertNull(store.current()!!.currentSegmentItemId)
        assertTrue(recovered.switchCheckpoint(b.id))
        assertTrue(store.current()!!.checkpoints.isEmpty())
        advance(600000)
        recovered.recover()
        val links = db.plans().linksForSession(session().id)
        assertEquals(listOf(1200, 1800), links.map { it.allocatedSeconds })
        assertEquals(listOf(AllocationSource.WEIGHTED, AllocationSource.CHECKPOINT), links.map { it.allocationSource })
    }

    @Test fun extensionSwitchOnlyAddsNewSegmentsAndKeepsStrongerManualSources() = runBlocking {
        val (a, b) = pair()
        focus.start(FocusMode.COUNTDOWN, 2, "", planItemIds = listOf(a.id, b.id))
        advance(120000)
        focus.finish()
        val initial = session()
        assertTrue(focus.updateAllocations(initial.id, initial.revision, mapOf(a.id to 90, b.id to 30)))
        assertTrue(focus.extendSession(initial.id, 1))
        advance(17000)
        assertTrue(focus.switchCheckpoint(b.id))
        val active = store.current()!!
        assertEquals(listOf(FocusCheckpoint(a.id, 17)), active.checkpoints)
        advance(43000)
        focus.finish()
        val links = db.plans().linksForSession(initial.id)
        assertEquals(listOf(107, 73), links.map { it.allocatedSeconds })
        assertTrue(links.all { it.allocationSource == AllocationSource.MANUAL })
        store.save(active)
        repository().recover()
        assertEquals(180, session().actualSeconds)
        assertEquals(links, db.plans().linksForSession(initial.id))
    }

    @Test fun deletingOneOfThreeSegmentsOnlyRedistributesReleasedSeconds() = runBlocking {
        val (a, b) = pair()
        val c = a.copy(id = "c", code = "CS-5")
        db.plans().saveItems(listOf(c))
        focus.start(FocusMode.COUNTDOWN, 3, "", planItemIds = listOf(a.id, b.id, c.id))
        advance(30000)
        assertTrue(focus.switchCheckpoint(b.id))
        advance(60000)
        assertTrue(focus.switchCheckpoint(c.id))
        PlanRepository(db, gate.mutex, { store.current()?.referencedPlanItemIds().orEmpty() }) {}.deleteItem(b.id)
        advance(90000)
        focus.recover()
        val links = db.plans().linksForSession(session().id)
        assertEquals(listOf(a.id, c.id), links.map { it.planItemId })
        assertEquals(listOf(60, 120), links.map { it.allocatedSeconds })
        assertTrue(links.all { it.allocationSource == AllocationSource.CHECKPOINT })
    }

    @Test fun firstSwitchClosesDefaultSegmentAndDueSwitchSettlesFirst() = runBlocking {
        val (a, b) = pair()
        focus.start(FocusMode.COUNTDOWN, 50, "", planItemIds = listOf(a.id, b.id, b.id))
        assertEquals(a.id, store.current()!!.currentSegmentItemId)
        assertEquals(0, store.current()!!.currentSegmentStartElapsedSec)
        assertFalse(store.current()!!.switchedInSession)
        assertEquals(listOf(a.id, b.id), store.current()!!.planItemIds)
        advance(2400000)
        assertTrue(focus.switchCheckpoint(b.id))
        assertFalse(focus.switchCheckpoint(b.id))
        advance(600000)
        assertFalse(focus.switchCheckpoint(a.id, true))
        assertNull(store.current())
        val links = db.plans().linksForSession(session().id)
        assertEquals(listOf(2400, 600), links.map { it.allocatedSeconds })
        assertEquals(listOf(AllocationSource.CHECKPOINT, AllocationSource.CHECKPOINT), links.map { it.allocationSource })
        assertEquals(PlanItemStatus.PENDING, db.plans().item(b.id)!!.externalStatus)
        assertEquals(1, reminders.size)
        assertEquals(3000L, db.dailySummaries().find(session().dateKey)!!.focusTotalSeconds)
        assertTrue(focus.saveReflection(session().id, "复习补码 2 分钟，推导矩阵"))
        assertEquals(links.map { it.allocatedSeconds }, db.plans().linksForSession(session().id).map { it.allocatedSeconds })
        assertEquals(links.map { it.allocationSource }, db.plans().linksForSession(session().id).map { it.allocationSource })
    }

    @Test fun pausedSwitchMarksPreviousWithoutReenteringGateAndSurvivesOptionalWriteFailure() = runBlocking {
        val (a, b) = pair()
        focus.start(FocusMode.STOPWATCH, 0, "", planItemIds = listOf(a.id))
        advance(42000)
        focus.pause()
        advance(60000)
        assertTrue(withTimeout(5000) { focus.switchCheckpoint(b.id, true) })
        assertEquals(PlanItemStatus.DONE, db.plans().item(a.id)!!.externalStatus)
        assertEquals(42, store.current()!!.currentSegmentStartElapsedSec)
        advance(60000)
        focus.resume()
        advance(20000)
        db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER fail_done BEFORE UPDATE ON plan_items
            BEGIN SELECT RAISE(ABORT, 'forced'); END""")
        assertTrue(focus.switchCheckpoint(a.id, true))
        assertEquals(a.id, store.current()!!.currentSegmentItemId)
        assertEquals(PlanItemStatus.PENDING, db.plans().item(b.id)!!.externalStatus)
        advance(8000)
        focus.finish()
        assertEquals(70, session().actualSeconds)
        assertEquals(listOf(50, 20), db.plans().linksForSession(session().id).map { it.allocatedSeconds })
    }

    @Test fun invalidBindingsAndSixthItemAreRejectedWithoutChangingTimer() = runBlocking {
        val a = installPlan()
        val rows = (1..6).map { a.copy(id = "x$it", code = "X$it", isArchived = it == 6) }
        db.plans().saveItems(rows)
        assertTrue(runCatching { focus.start(FocusMode.STOPWATCH, 0, "", planItemIds = (rows.take(5) + a).map { it.id }) }.isFailure)
        assertNull(store.current())
        focus.start(FocusMode.STOPWATCH, 0, "", planItemIds = rows.take(5).map { it.id })
        val before = store.current()
        for (id in listOf(a.id, rows.last().id, "missing")) assertFalse(focus.switchCheckpoint(id))
        assertEquals(before, store.current())
        focus.reset()
        val row = manual()
        assertFalse(focus.bindPlanItems(row.id, listOf(rows.last().id)))
        assertFalse(focus.extendSession(row.id, 10))
    }

    @Test fun repeatedExtensionPreservesBaselineAndEarlyCommitReplayAndResetAreIdempotent() = runBlocking {
        val (a, b) = pair()
        focus.start(FocusMode.COUNTDOWN, 2, "", breakAfterFocus = true, planItemIds = listOf(a.id, b.id))
        advance(120000)
        focus.recover()
        val initial = session()
        val id = initial.id
        assertTrue(focus.updateAllocations(id, initial.revision, mapOf(a.id to 90, b.id to 30)))
        val base = session()
        assertFalse(focus.extendSession(id, 0))
        assertFalse(focus.extendSession(id, 121))
        assertTrue(focus.extendSession(id, 10))
        val extending = store.current()!!
        assertTrue(extending.extendingExisting && extending.breakAfterFocus)
        assertEquals(initial.startedAt, extending.startedAtWallMs)
        assertEquals(base.revision, extending.baseRevision)
        assertEquals(120, extending.baseActualSeconds)
        assertEquals(a.id, extending.currentSegmentItemId)
        assertEquals(120, extending.currentSegmentStartElapsedSec)
        assertFalse(extending.switchedInSession)
        assertEquals(db.plans().linksForSession(id), extending.baseLinks)
        assertNull(focus.rating.value)
        assertFalse(focus.offerBreak.value)
        assertFalse(focus.extendSession(id, 10))
        assertFalse(focus.bindPlanItems(id, emptyList()))
        assertFalse(focus.updateAllocations(id, base.revision, mapOf(a.id to 0, b.id to 120)))
        assertFalse(focus.commitReflectionPrompt(id, base.revision, markDoneIds = listOf(a.id), reflection = "推导补码"))
        assertEquals(base, session())
        assertEquals(PlanItemStatus.PENDING, db.plans().item(a.id)!!.externalStatus)
        assertFalse(focus.saveReflection(id, "推导补码"))
        assertFalse(focus.updateIntensity(id, 1.2))
        assertFalse(focus.delete(id))
        focus.finish()
        assertNotNull(store.current())
        advance(20000)
        focus.finish()
        val early = session()
        assertEquals(140, early.actualSeconds)
        assertEquals(base.revision + 1, early.revision)
        assertEquals(listOf(105, 35), db.plans().linksForSession(id).map { it.allocatedSeconds })
        store.save(extending)
        repository().recover()
        assertNull(store.current())
        assertEquals(early, session())
        assertTrue(focus.extendSession(id, 1))
        advance(60000)
        focus.recover()
        assertEquals(200, session().actualSeconds)
        val after = db.plans().linksForSession(id)
        assertEquals(listOf(150, 50), after.map { it.allocatedSeconds })
        assertTrue(after.all { it.allocationSource == AllocationSource.MANUAL })
        assertTrue(focus.extendSession(id, 1))
        val committed = session()
        advance(50000)
        focus.reset()
        assertEquals(0, store.pendingResets())
        assertNull(store.current())
        assertEquals(committed, session())
        assertEquals(after, db.plans().linksForSession(id))
        db.focusSessions().save(listOf(committed.copy(plannedSeconds = 28800, actualSeconds = 28800)))
        assertFalse(focus.extendSession(id, 1))
    }

    @Test fun extensionAcrossCutoffMovesAllChildrenAndRecomputesBothDays() = runBlocking {
        cutoff = 1
        val (a, b) = pair()
        focus.start(FocusMode.COUNTDOWN, 5, "", planItemId = a.id)
        advance(300000)
        focus.finish()
        val base = session()
        assertEquals(day, base.dateKey)
        focus.saveReflection(base.id, "推导补码。整理笔记")
        val edited = records().first().copy(title = "独立手编", userEdited = true, difficultyLocked = true)
        db.doneRecords().save(listOf(edited))
        val old = records()
        assertEquals(2, old.size)
        assertTrue(focus.extendSession(base.id, 60))
        advance(600000)
        assertTrue(focus.switchCheckpoint(b.id))
        advance(3000000)
        focus.recover()
        val next = LocalDate.parse(day).plusDays(1).toString()
        assertEquals(next, session().dateKey)
        assertEquals(old.map { it.copy(dateKey = next) }, records())
        val links = db.plans().linksForSession(base.id)
        assertEquals(listOf(900, 3000), links.map { it.allocatedSeconds })
        assertTrue(links.all { it.allocationSource == AllocationSource.CHECKPOINT })
        assertEquals(0, db.dailySummaries().find(day)!!.doneCount)
        assertEquals(0L, db.dailySummaries().find(day)!!.focusTotalSeconds)
        assertEquals(2, db.dailySummaries().find(next)!!.doneCount)
        assertEquals(3900L, db.dailySummaries().find(next)!!.focusTotalSeconds)
        BackupValidator.parse(backup().exportJson())
        Unit
    }

    @Test fun manualLogicalEndAndPartialOfflineTimeKeepIndividualSubsteps() = runBlocking {
        cutoff = 2
        advance(3600000)
        val (a, b) = pair()
        val row = focus.addManualSession(LocalDate.parse(day), LocalTime.of(23, 45), LocalTime.of(0, 25), "",
            "推导补码 10 分钟，复习矩阵", planItemIds = listOf(a.id, b.id))
        assertEquals(day, row.dateKey)
        assertEquals("23:45–次日 00:25", LogicalDay.formatTimeRange(day, row.startedAt, row.endedAt))
        val links = db.plans().linksForSession(row.id)
        assertEquals(listOf(600, 1800), links.map { it.allocatedSeconds })
        assertTrue(links.all { it.allocationSource == AllocationSource.AI })
        assertEquals("""["补码","矩阵"]""", row.matchedSubstepsJson)
        val children = records().associateBy { it.planItemId }
        assertEquals("""["补码"]""", children.getValue(a.id).matchedSubstepsJson)
        assertEquals("""["矩阵"]""", children.getValue(b.id).matchedSubstepsJson)
        assertTrue(focus.bindPlanItems(row.id, listOf(b.id)))
        assertTrue(records().all { it.planItemId == b.id })
        assertEquals("""["矩阵"]""", records().first { "矩阵" in it.title }.matchedSubstepsJson)
        assertTrue(runCatching { focus.addManualSession(LocalDate.parse(day).plusDays(1), LocalTime.MIDNIGHT,
            LocalTime.of(0, 10), "") }.isFailure)
    }

    @Test fun manualAllocationInvalidatesOnlinePassAndCannotBeReplacedByAnotherAnalysis() = runBlocking {
        val (a, b) = pair()
        enableOnline()
        val row = focus.addManualSession(LocalDate.parse(day), LocalTime.of(8, 0), LocalTime.of(8, 30), "",
            "推导补码，复习矩阵", planItemIds = listOf(a.id, b.id))
        val call = request()
        assertEquals(listOf(a.id, b.id), call.input.boundPlanItems.map { it.id })
        assertEquals(listOf(a.updatedAt, b.updatedAt), call.input.boundPlanItems.map { it.version })
        val manual = mapOf(a.id to 300, b.id to 1500)
        assertFalse(focus.updateAllocations(row.id, row.revision + 1, manual))
        assertFalse(focus.updateAllocations(row.id, row.revision, mapOf(a.id to 1800)))
        assertFalse(focus.updateAllocations(row.id, row.revision, mapOf(a.id to -1, b.id to 1801)))
        assertFalse(focus.updateAllocations(row.id, row.revision, mapOf(a.id to 300, b.id to 1501)))
        assertEquals(ExtractionStatus.PENDING, session().extractionStatus)
        val update = gate.mutex.withLock {
            val queued = async(start = CoroutineStart.UNDISPATCHED) { focus.updateAllocations(row.id, row.revision, manual) }
            call.result.complete(FocusAnalysisResult(1.2, "旧", emptyList(), itemAllocations = mapOf(a.id to 9.0, b.id to 1.0)))
            queued
        }
        assertTrue(withTimeout(5000) { update.await() })
        withTimeout(5000) { call.job.join() }
        assertEquals(ExtractionStatus.DONE, session().extractionStatus)
        assertEquals(row.revision + 1, session().revision)
        assertFalse(focus.updateAllocations(row.id, row.revision, manual))
        assertTrue(focus.saveReflection(row.id, "推导补码 20 分钟，复习矩阵"))
        val next = request()
        val tasks = listOf(ExtractedTaskItem("补码推导", "", 1.1, MilestoneLevel.KEY_NODE, "推导", "fake"),
            ExtractedTaskItem("矩阵计算", "", 1.1, MilestoneLevel.KEY_NODE, "计算", b.id))
        next.result.complete(FocusAnalysisResult(1.2, "终评", tasks, itemAllocations = mapOf(a.id to 9.0, b.id to 1.0),
            matchedSubstepsByItem = mapOf(a.id to listOf("补码", "矩阵"), b.id to listOf("矩阵", "补码"))))
        withTimeout(5000) { next.job.join() }
        val links = db.plans().linksForSession(row.id)
        assertEquals(manual, links.associate { it.planItemId to it.allocatedSeconds })
        assertTrue(links.all { it.allocationSource == AllocationSource.MANUAL })
        val children = records().associateBy { it.title }
        assertEquals(a.id, children.getValue("补码推导").planItemId)
        assertEquals("""["补码"]""", children.getValue("补码推导").matchedSubstepsJson)
        assertEquals(b.id, children.getValue("矩阵计算").planItemId)
        assertEquals("""["矩阵"]""", children.getValue("矩阵计算").matchedSubstepsJson)
    }

    @Test fun secondaryVersionChangeAndExtensionInvalidatePendingCalibration() = runBlocking {
        val (a, b) = pair()
        enableOnline()
        focus.start(FocusMode.COUNTDOWN, 10, "", planItemIds = listOf(a.id, b.id))
        advance(600000)
        focus.finish()
        val id = session().id
        focus.saveReflection(id, "推导补码")
        val stale = request()
        db.plans().saveItems(listOf(b.copy(updatedAt = b.updatedAt + 1)))
        stale.finish("不应出现")
        assertEquals(ExtractionStatus.DONE, session().extractionStatus)
        assertEquals("推导补码", records().single().title)
        focus.saveReflection(id, "推导补码")
        val valid = request()
        valid.result.complete(FocusAnalysisResult(1.2, "终评", emptyList(), itemAllocations = mapOf(a.id to 2.0, b.id to 1.0)))
        withTimeout(5000) { valid.job.join() }
        assertEquals(listOf(400, 200), db.plans().linksForSession(id).map { it.allocatedSeconds })
        assertTrue(db.plans().linksForSession(id).all { it.allocationSource == AllocationSource.AI })
        focus.saveReflection(id, "复习矩阵")
        val old = request()
        assertTrue(focus.extendSession(id, 1))
        old.finish("续时前的过期结果")
        assertEquals(ExtractionStatus.DONE, session().extractionStatus)
        assertEquals("复习矩阵", records().single().title)
        advance(60000)
        focus.finish()
        val links = db.plans().linksForSession(id)
        assertEquals(listOf(440, 220), links.map { it.allocatedSeconds })
        assertTrue(links.all { it.allocationSource == AllocationSource.AI })
    }

    @Test fun weekTracksSecondaryHistoryAndSumsAllocatedSecondsBeforeConvertingToMinutes() = runBlocking {
        val a = installPlan()
        val other = WeeklyPlan(sourceKey = "math", sourceLabel = "数学", weekStart = day, weekEnd = day, createdAt = 1)
        val b = a.copy(id = "b", code = "B", planId = other.id)
        val past = other.copy(id = "past", sourceKey = "old", weekStart = "2026-03-01", weekEnd = "2026-03-01")
        val c = b.copy(id = "c", planId = past.id)
        db.plans().save(listOf(other, past))
        db.plans().saveItems(listOf(b, c))
        val plans = PlanRepository(db, gate.mutex, { emptySet() }) {}
        val first = focus.addManualSession(LocalDate.parse(day), LocalTime.of(8, 0), LocalTime.of(8, 2), "",
            planItemIds = listOf(a.id, b.id))
        val second = focus.addManualSession(LocalDate.parse(day), LocalTime.of(9, 0), LocalTime.of(9, 2), "",
            planItemIds = listOf(a.id, b.id))
        for (row in listOf(first, second)) {
            assertTrue(focus.updateAllocations(row.id, row.revision, mapOf(a.id to 30, b.id to 90)))
        }
        val outside = focus.addManualSession(LocalDate.parse(past.weekStart), LocalTime.of(7, 0), LocalTime.of(7, 2), "",
            planItemIds = listOf(c.id, b.id))
        val week = plans.week(day, day).first()
        assertTrue(week.sessions.any { it.id == outside.id })
        assertEquals(240L, week.totalSeconds)
        assertEquals(2, week.weekFocus.size)
        assertEquals(60L, week.secondsFor(setOf(a.id)))
        assertEquals(180L, week.secondsFor(setOf(b.id)))
        assertEquals(180L + db.plans().linksForSession(outside.id).last().allocatedSeconds, db.plans().seconds(b.id))
        assertEquals(db.plans().seconds(b.id), week.focusedSeconds.getValue(b.id))
        assertTrue("专注 4 /" in week.report())
        assertTrue("专注 1 /" in week.report(a.planId))
        assertTrue("未完成 · 3 /" in week.report(b.planId))
        assertFalse("外部" in week.report())
    }

    @Test fun independentProgressDoesNotInvalidateUnchangedPlanVersions() = runBlocking {
        val (a, b) = pair()
        enableOnline()
        val row = focus.addManualSession(LocalDate.parse(day), LocalTime.of(8, 0), LocalTime.of(8, 20), "",
            "复习矩阵", listOf(a.id, b.id))
        val pending = request()
        focus.addManualSession(LocalDate.parse(day), LocalTime.of(9, 0), LocalTime.of(9, 10), "", planItemId = a.id)
        pending.result.complete(FocusAnalysisResult(1.2, "终评", emptyList(), itemAllocations = mapOf(a.id to 3.0, b.id to 1.0)))
        withTimeout(5000) { pending.job.join() }
        assertEquals(listOf(900, 300), db.plans().linksForSession(row.id).map { it.allocatedSeconds })
    }

    @Test fun removedCheckpointTargetReleasesExactTimeAndChangedExtensionBaselineCannotBeReplayed() = runBlocking {
        val (a, b) = pair()
        focus.start(FocusMode.COUNTDOWN, 2, "", planItemId = a.id)
        advance(60000)
        assertTrue(focus.switchCheckpoint(b.id))
        PlanRepository(db, gate.mutex, { store.current()?.referencedPlanItemIds().orEmpty() }) {}.deleteItem(a.id)
        advance(60000)
        focus.finish()
        val row = session()
        assertEquals(b.id, row.planItemId)
        assertEquals(120, db.plans().linksForSession(row.id).single().allocatedSeconds)
        assertTrue(focus.extendSession(row.id, 1))
        val changed = row.copy(revision = row.revision + 1, reflection = "已更正")
        db.focusSessions().save(listOf(changed))
        advance(60000)
        focus.finish()
        assertNull(store.current())
        assertEquals(changed, session())
        assertEquals(120, db.plans().linksForSession(row.id).single().allocatedSeconds)
        assertEquals(1, reminders.size)
    }

    @Test fun activeExtensionBlocksDeletingLinkedItemOrTrackWithoutLosingExtendedTime() = runBlocking {
        val (a, b) = pair()
        val otherTrack = WeeklyPlan(sourceKey = "other", sourceLabel = "其他", weekStart = day, weekEnd = day, createdAt = 1)
        val unrelated = a.copy(id = "u1", planId = otherTrack.id, code = "U-1", title = "无关项")
        db.plans().save(listOf(otherTrack))
        db.plans().saveItems(listOf(unrelated))
        val plans = PlanRepository(db, gate.mutex,
            { store.current()?.referencedPlanItemIds().orEmpty() },
            extendingSession = { store.current()?.takeIf { it.extendingExisting }?.sessionId }) {}
        focus.start(FocusMode.COUNTDOWN, 25, "", planItemIds = listOf(a.id, b.id))
        advance(1500000)
        focus.recover()
        val base = session()
        assertEquals(1500, base.actualSeconds)
        assertTrue(focus.extendSession(base.id, 10))
        advance(480000)
        val itemError = runCatching { plans.deleteItem(a.id) }.exceptionOrNull()
        assertTrue(itemError is IllegalStateException && itemError.message == "请先结束或重置当前续时后再删除关联任务")
        val trackError = runCatching { plans.deletePlan(a.planId) }.exceptionOrNull()
        assertTrue(trackError is IllegalStateException && trackError.message == "请先结束或重置当前续时后再删除关联任务")
        plans.deleteItem(unrelated.id)
        assertNull(db.plans().item(unrelated.id))
        assertNotNull(db.plans().item(a.id))
        assertNotNull(db.plans().plan(a.planId))
        focus.recover()
        assertNotNull(store.current())
        advance(120000)
        focus.recover()
        assertNull(store.current())
        assertEquals(2100, session().actualSeconds)
        assertEquals(2100, db.plans().linksForSession(base.id).sumOf { it.allocatedSeconds })
    }
}
