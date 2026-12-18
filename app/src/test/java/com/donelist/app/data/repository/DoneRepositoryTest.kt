package com.donelist.app.data.repository

import androidx.room.Room
import com.donelist.app.data.ai.*
import com.donelist.app.data.backup.*
import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.entity.*
import com.donelist.app.data.local.prefs.UserPreferences
import com.donelist.app.domain.engine.*
import com.donelist.app.domain.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.encodeToString
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DoneRepositoryTest {
    private val day = "2026-01-09"
    private val task = DoneRecord(dateKey = day, title = "论文复现", recordMode = RecordMode.MILESTONE,
        milestoneLevel = MilestoneLevel.EXPLORE, completedAt = 1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var db: DoneListDatabase
    private lateinit var repo: DoneRepository
    private lateinit var summaries: RealtimeSummaryCoordinator
    private var prefs = UserPreferences(aiApiKey = "local-test")
    private val requests = Channel<Pair<Job, CompletableDeferred<TaskEvaluation>>>(Channel.UNLIMITED)
    private val answer = TaskEvaluation(1.8, MilestoneLevel.KEY_NODE, "阶段突破", DifficultySource.AI_ONLINE)
    private val calls = AtomicInteger()
    private val fallbacks = AtomicInteger()
    private var generate: suspend (SummaryContext) -> String = { "回顾 " + it.dateKey }

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), DoneListDatabase::class.java)
            .allowMainThreadQueries().build()
        val online = object : AiEngine by OfflineAiEngine {
            override suspend fun evaluateTask(input: TaskInput): TaskEvaluation {
                val result = CompletableDeferred<TaskEvaluation>()
                requests.send(currentCoroutineContext().job to result)
                return result.await()
            }
            override suspend fun generateDailySummary(context: SummaryContext): SummaryGeneration {
                calls.incrementAndGet()
                return SummaryGeneration(generate(context), SummarySource.AI_ONLINE)
            }
        }
        val offline = object : AiEngine by OfflineAiEngine {
            override suspend fun generateDailySummary(context: SummaryContext): SummaryGeneration {
                fallbacks.incrementAndGet()
                return OfflineAiEngine.generateDailySummary(context)
            }
        }
        val router = HybridAiRouter({ prefs }, online, offline)
        summaries = RealtimeSummaryCoordinator(db, router, scope)
        repo = DoneRepository(db, router, summaries, scope, Mutex())
    }

    @After fun tearDown() = runBlocking {
        scope.coroutineContext.job.cancelAndJoin()
        db.close()
    }

    private suspend fun request() = withTimeout(5000) { requests.receive() }
    private suspend fun saved() = requireNotNull(db.doneRecords().find(task.id))
    private suspend fun summary() = requireNotNull(db.dailySummaries().find(day))
    private suspend fun finish(call: Pair<Job, CompletableDeferred<TaskEvaluation>>) {
        call.second.complete(answer)
        withTimeout(5000) { call.first.join() }
    }

    @Test fun delayedEvaluationCannotOverwriteEditsOrManualLockAndReevaluationRecomputes() = runBlocking {
        repo.add(task)
        val first = request()
        assertEquals(1L, saved().revision)
        assertEquals(DifficultySource.AI_OFFLINE, saved().difficultySource)
        repo.edit(saved().copy(title = "更正标题"))
        val second = request()
        val edited = saved()
        assertEquals(2L, edited.revision)
        finish(first)
        assertEquals(edited, saved())
        repo.edit(saved(), manual = 0.85)
        finish(second)
        assertEquals(0.85, saved().difficultyScore, 0.0)
        assertTrue(saved().difficultyLocked)
        assertEquals(DifficultySource.USER_MANUAL, saved().difficultySource)
        repo.reevaluate(task.id)
        finish(request())
        assertFalse(saved().difficultyLocked)
        assertEquals(MilestoneLevel.KEY_NODE, saved().milestoneLevel)
        assertEquals(20 * 1.8 * 1.15, saved().taskRawScore, 1e-10)
        assertEquals(saved().taskRawScore, summary().taskRawTotal, 1e-10)
        assertEquals(1, summary().doneCount)
    }

    @Test fun delayedEvaluationCannotResurrectDeletedRow() = runBlocking {
        repo.add(task)
        val pending = request()
        repo.delete(task.id)
        finish(pending)
        assertNull(db.doneRecords().find(task.id))
        assertEquals(0, summary().doneCount)
        assertEquals(0, summary().actionScore)
    }

    @Test fun sortingHabitsWithEqualInitialOrdersRespectsTheArchiveBoundary() = runBlocking {
        val a = Habit(name = "阅读", category = "学习", recordMode = RecordMode.DURATION, createdAt = 1)
        val b = a.copy(id = java.util.UUID.randomUUID().toString(), name = "写作", createdAt = 2)
        repo.saveHabit(a)
        repo.saveHabit(b)
        repo.moveHabit(b.id, -1)
        assertEquals(listOf(b.id, a.id), db.habits().ordered().map { it.id })
        repo.archive(b.id)
        repo.moveHabit(b.id, -1)
        assertEquals(listOf(a.id, b.id), db.habits().ordered().map { it.id })
        repo.archive(b.id, false)
        assertEquals(listOf(b.id, a.id), db.habits().ordered().map { it.id })
    }

    @Test fun habitLockSurvivesArchiveAndOfflineModeSkipsNetwork() = runBlocking {
        val habit = Habit(name = "科研", category = "科研", recordMode = RecordMode.MILESTONE,
            difficultyLocked = true, defaultDifficulty = 1.65, createdAt = 1)
        repo.saveHabit(habit)
        repo.add(task.copy(habitId = habit.id))
        assertTrue(saved().difficultyLocked)
        assertEquals(1.65, saved().difficultyScore, 0.0)
        repo.archive(habit.id)
        assertTrue(db.habits().find(habit.id)!!.isArchived)
        assertEquals(habit.id, saved().habitId)
        prefs = UserPreferences()
        repo.reevaluate(task.id)
        withTimeout(5000) { while (saved().difficultySource != DifficultySource.AI_OFFLINE) delay(10) }
        assertTrue(requests.tryReceive().isFailure)
    }

    @Test fun separateDaysDebounceIndependentlyAndUnchangedInputIsSkipped() = runBlocking {
        val second = "2026-01-10"
        repo.add(task, 1.0)
        repo.add(task.copy(id = java.util.UUID.randomUUID().toString(), dateKey = second), 1.0)
        val firstJob = summaries.schedule(day)
        val secondJob = summaries.schedule(second)
        val replaced = summaries.schedule(day)
        assertTrue(firstJob.isCancelled)
        assertEquals(0, calls.get())
        withTimeout(7000) { joinAll(secondJob, replaced) }
        assertEquals(2, calls.get())
        assertEquals("回顾 $day", summary().summaryText)
        assertEquals("回顾 $second", db.dailySummaries().find(second)!!.summaryText)
        assertTrue(summary().lastRecordFingerprint.matches(Regex("[0-9a-f]{32}")))
        summaries.schedule(day).join()
        assertEquals(2, calls.get())
        repo.refresh(day).join()
        assertEquals(3, calls.get())
    }

    @Test fun supersededRequestPropagatesCancellationWithoutOfflineWrite() = runBlocking {
        repo.add(task, 1.0)
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        generate = {
            if (calls.get() == 1) {
                started.complete(Unit)
                try { awaitCancellation() } finally { cancelled.complete(Unit) }
            }
            "新总结"
        }
        val old = repo.refresh(day)
        withTimeout(5000) { started.await() }
        val latest = repo.refresh(day)
        withTimeout(5000) { cancelled.await(); joinAll(old, latest) }
        assertTrue(old.isCancelled)
        assertEquals(0, fallbacks.get())
        assertEquals("新总结", summary().summaryText)
        assertFalse(repo.refreshing(day).value)
    }

    @Test fun commitRechecksFingerprintEvenWithoutNewRequestSequence() = runBlocking {
        repo.add(task, 1.0)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        generate = { started.complete(Unit); release.await(); "过期文本" }
        val pending = repo.refresh(day)
        withTimeout(5000) { started.await() }
        db.doneRecords().save(listOf(saved().copy(feynmanReflection = "新收获")))
        release.complete(Unit)
        pending.join()
        assertEquals("", summary().summaryText)
        assertEquals("", summary().lastRecordFingerprint)
        generate = { it.tasks.single().task.feynmanReflection }
        repo.refresh(day).join()
        assertEquals("新收获", summary().summaryText)
    }

    @Test fun handwrittenTextSurvivesStatsAutoManualAndEmptyDayThenSuggestionUnlocks() = runBlocking {
        repo.add(task, 1.0)
        repo.saveSummary(day, "我的总结")
        repo.edit(saved().copy(detailNote = "新进展"), 1.6)
        assertEquals("我的总结", summary().summaryText)
        summaries.schedule(day).join()
        assertEquals("回顾 $day", summary().pendingAiSuggestion)
        generate = { "手动刷新建议" }
        repo.refresh(day).join()
        assertEquals("我的总结", summary().summaryText)
        assertEquals(SummarySource.USER_EDITED, summary().summarySource)
        assertEquals("手动刷新建议", summary().pendingAiSuggestion)
        repo.delete(task.id)
        repo.refresh(day).join()
        assertTrue(summary().isUserLocked)
        assertEquals("我的总结", summary().summaryText)
        assertNull(summary().pendingAiSuggestion)
        repo.add(task, 1.0)
        repo.refresh(day).join()
        assertFalse(repo.acceptSuggestion(day, "过期建议"))
        assertTrue(repo.acceptSuggestion(day, "手动刷新建议"))
        assertFalse(summary().isUserLocked)
        assertNull(summary().pendingAiSuggestion)
        assertEquals("手动刷新建议", summary().summaryText)
        assertEquals(SummarySource.AI_ONLINE, summary().summarySource)
        repo.delete(task.id)
        repo.refresh(day).join()
        assertEquals(SummarySource.EMPTY, summary().summarySource)
        assertEquals("", summary().summaryText)
    }

    @Test fun importHooksCancelBothKindsOfWork() = runBlocking {
        repo.add(task)
        val evaluation = request().first
        val started = CompletableDeferred<Unit>()
        generate = { started.complete(Unit); awaitCancellation() }
        val pending = repo.refresh(day)
        withTimeout(5000) { started.await() }
        repo.cancelPending()
        summaries.cancelPending()
        assertTrue(pending.isCancelled && evaluation.isCancelled)
        assertEquals(0, fallbacks.get())
        assertEquals("", summary().summaryText)
    }

    @Test fun focusAndEveryTaskInputParticipateInFingerprintAndBackupRoundTrip() = runBlocking {
        val focus = FocusSession(dateKey = day, mode = FocusMode.STOPWATCH, tag = "课堂",
            plannedSeconds = 0, actualSeconds = 901, startedAt = 0, endedAt = 901000)
        db.focusSessions().insertOnce(focus)
        repo.add(task)
        finish(request())
        val captured = CompletableDeferred<SummaryContext>()
        generate = { captured.complete(it); "专注总结" }
        repo.refresh(day).join()
        val context = withTimeout(5000) { captured.await() }
        assertEquals(901L, summary().focusTotalSeconds)
        assertEquals(1, context.activeDays)
        assertEquals(summary().actionScore / 7.0, context.sevenDayAverage, 0.0)
        val hash = summary().lastRecordFingerprint
        assertEquals(hash, summaries.fingerprint(context))
        val scored = context.tasks.single()
        val t = scored.task
        val f = context.focus.single()
        val taskVariants = listOf(t.copy(title = "x"), t.copy(detailNote = "x"),
            t.copy(feynmanReflection = "x"), t.copy(recordMode = RecordMode.DURATION),
            t.copy(quantity = 2.0), t.copy(unitLabel = "题"), t.copy(milestoneLevel = MilestoneLevel.HALFWAY))
        val focusVariants = listOf(f.copy(mode = FocusMode.COUNTDOWN), f.copy(tag = "复习"),
            f.copy(actualSeconds = 902), f.copy(flowState = FlowState.HIGH_FLOW), f.copy(efficiencyFactor = 0.8))
        val variants = taskVariants.map { context.copy(tasks = listOf(scored.copy(task = it))) } +
            focusVariants.map { context.copy(focus = listOf(it)) } + listOf(
                context.copy(tasks = listOf(scored.copy(difficultyScore = 1.0))),
                context.copy(tasks = listOf(scored.copy(taskRawScore = 0.0))),
                context.copy(actionScore = 99), context.copy(activeDays = 5), context.copy(sevenDayAverage = 99.0)
            )
        variants.forEach { assertNotEquals(hash, summaries.fingerprint(it)) }
        val backup = Backup(1, APP_PACKAGE, "1.0.0", 1, BackupData(emptyList(), listOf(saved()),
            listOf(focus), listOf(summary()), emptyList(), UserPreferences()))
        assertEquals(backup, BackupValidator.parse(backupJson.encodeToString(backup)))
    }
}
