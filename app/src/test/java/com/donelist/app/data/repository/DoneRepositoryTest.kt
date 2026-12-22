package com.donelist.app.data.repository

import android.app.Application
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.time.LocalDate
import java.time.ZoneId
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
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

    private fun mockSummary(context: SummaryContext, comment: String): String {
        val timeline = context.focus.joinToString("\n") { "· ${it.timeRange}｜${it.tag}｜推进任务" }
            .ifBlank { "· 今日以独立记录为主，无计时专注段。" }
        return "${SummaryTemplate.overviewLine(context)}\n【专注脉络】\n$timeline\n【成果与进展】完成记录。\n【简评】$comment"
    }

    private suspend fun expected(comment: String, date: String = day) = mockSummary(summaries.context(date), comment)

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
                return SummaryGeneration(mockSummary(context, generate(context)), SummarySource.AI_ONLINE)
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
        assertTrue(repo.hasPendingWork())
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
        assertFalse(repo.hasPendingWork())
        assertFalse(saved().difficultyLocked)
        assertEquals(MilestoneLevel.KEY_NODE, saved().milestoneLevel)
        assertEquals(28 * 1.36, saved().taskRawScore, 1e-10)
        assertEquals(-90 * kotlin.math.expm1(-saved().taskRawScore / 90), summary().taskRawTotal, 1e-10)
        assertEquals(1, summary().doneCount)
    }

    @Test fun delayedReevaluationCannotRewriteChildAfterExtensionMovedItToAnotherDay() = runBlocking {
        val focus = FocusSession("f", day, FocusMode.COUNTDOWN, plannedSeconds = 60, actualSeconds = 60,
            startedAt = 0, endedAt = 60000)
        db.focusSessions().save(listOf(focus))
        db.doneRecords().save(listOf(task.copy(sourceFocusId = focus.id, isAiExtracted = true, userEdited = true)))
        repo.reevaluate(task.id)
        val pending = request()
        val next = LocalDate.parse(day).plusDays(1).toString()
        db.focusSessions().save(listOf(focus.copy(dateKey = next, revision = 1)))
        db.doneRecords().moveChildren(focus.id, next)
        db.recalculate(day)
        db.recalculate(next)
        val moved = saved()
        val stats = db.dailySummaries().find(next)!!
        finish(pending)
        assertEquals(moved, saved())
        assertEquals(stats, db.dailySummaries().find(next))
        assertEquals(0, summary().doneCount)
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
        assertEquals(expected("回顾 $day"), summary().summaryText)
        assertEquals(expected("回顾 $second", second), db.dailySummaries().find(second)!!.summaryText)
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
        assertEquals(expected("新总结"), summary().summaryText)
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
        assertEquals(expected("新收获"), summary().summaryText)
    }

    @Test fun handwrittenTextSurvivesStatsAutoManualAndEmptyDayThenSuggestionUnlocks() = runBlocking {
        repo.add(task, 1.0)
        repo.saveSummary(day, "我的总结")
        val lockedAt = summary().updatedAt
        repo.edit(saved().copy(detailNote = "新进展"), 1.6)
        assertEquals("我的总结", summary().summaryText)
        assertEquals(lockedAt, summary().updatedAt)
        summaries.schedule(day).join()
        assertEquals(expected("回顾 $day"), summary().pendingAiSuggestion)
        assertEquals(lockedAt, summary().updatedAt)
        generate = { "手动刷新建议" }
        repo.refresh(day).join()
        assertEquals("我的总结", summary().summaryText)
        assertEquals(SummarySource.USER_EDITED, summary().summarySource)
        assertEquals(expected("手动刷新建议"), summary().pendingAiSuggestion)
        assertEquals(lockedAt, summary().updatedAt)
        repo.delete(task.id)
        repo.refresh(day).join()
        assertTrue(summary().isUserLocked)
        assertEquals("我的总结", summary().summaryText)
        assertNull(summary().pendingAiSuggestion)
        assertEquals(lockedAt, summary().updatedAt)
        repo.add(task, 1.0)
        repo.refresh(day).join()
        assertFalse(repo.acceptSuggestion(day, "过期建议"))
        assertTrue(repo.acceptSuggestion(day, expected("手动刷新建议")))
        assertFalse(summary().isUserLocked)
        assertNull(summary().pendingAiSuggestion)
        assertEquals(expected("手动刷新建议"), summary().summaryText)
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
            f.copy(orderIndex = 2), f.copy(timeRange = "14:00-15:00"), f.copy(reflection = "心得"),
            f.copy(aiIntensity = 1.2), f.copy(source = FocusSource.MANUAL),
            f.copy(actualSeconds = 902), f.copy(flowState = FlowState.HIGH_FLOW), f.copy(efficiencyFactor = 0.8))
        val variants = taskVariants.map { context.copy(tasks = listOf(scored.copy(task = it))) } +
            focusVariants.map { context.copy(focus = listOf(it)) } + listOf(
                context.copy(tasks = listOf(scored.copy(completedTime = "10:01"))),
                context.copy(tasks = listOf(scored.copy(tag = "标签"))),
                context.copy(tasks = listOf(scored.copy(sourceFocusOrder = 1))),
                context.copy(tasks = listOf(scored.copy(difficultyScore = 1.0))),
                context.copy(tasks = listOf(scored.copy(taskRawScore = 0.0))),
                context.copy(actionScore = 99), context.copy(activeDays = 5), context.copy(sevenDayAverage = 99.0)
            )
        variants.forEach { assertNotEquals(hash, summaries.fingerprint(it)) }
        val backup = Backup(BACKUP_SCHEMA_VERSION, APP_PACKAGE, "2.0.0", 1, BackupData(emptyList(), listOf(saved()),
            listOf(focus), listOf(summary()), emptyList(), UserPreferences()))
        assertEquals(backup, BackupValidator.parse(backupJson.encodeToString(backup)))
    }

    @Test fun chronologicalQueriesUseStableTiesAndRecentTagsOnlyIncludeRealUsage() = runBlocking {
        val session = FocusSession("c", day, FocusMode.STOPWATCH, " 数学 ", 0, 60, startedAt = 2, endedAt = 80)
        db.focusSessions().save(listOf(session, session.copy(id = "b", startedAt = 1, endedAt = 90),
            session.copy(id = "a", endedAt = 100), session.copy(id = "d", tag = "阅读")))
        assertEquals(listOf("b", "c", "d", "a"), db.focusSessions().forDay(day).map { it.id })
        assertEquals(db.focusSessions().forDay(day), repo.focus(day).first())
        val done = task.copy(id = "a", completedAt = 100, tag = "实验")
        db.doneRecords().save(listOf(done, done.copy(id = "b", completedAt = 90, tag = "\t数学　"),
            done.copy(id = "c", completedAt = 90, tag = "阅读")))
        assertEquals(listOf("b", "c", "a"), db.doneRecords().forDay(day).map { it.id })
        val habit = Habit(name = "写作", category = "学习", recordMode = RecordMode.MILESTONE, createdAt = 110)
        db.habits().save(listOf(habit, habit.copy(id = "h", name = "归档", isArchived = true),
            habit.copy(id = "blank", name = "\t　")))
        assertEquals(listOf("实验", "数学", "阅读"), repo.recentTags.first())
        repo.hideTag(" 数学 ")
        assertEquals(listOf("实验", "阅读"), repo.recentTags.first())
        assertEquals(" 数学 ", db.focusSessions().find("c")?.tag)
        db.habits().save((1..12).map { habit.copy(id = "h$it", name = "新$it", updatedAt = 200L + it) })
        assertEquals(listOf("实验", "阅读"), repo.recentTags.first())
        db.doneRecords().save((1..25).map { done.copy(id = "r$it", tag = "新$it", completedAt = 300L + it) })
        assertEquals((25 downTo 1).map { "新$it" } + listOf("实验", "阅读"), repo.recentTags.first())
    }

    @Test fun hiddenTagsStayInHistoryAndJournalCombinesBothSourcesByTime() = runBlocking {
        db.focusSessions().save(listOf(FocusSession("f", day, FocusMode.STOPWATCH, " 阅读 ", 0, 60,
            startedAt = 10, endedAt = 60010, reflection = "读完第三章")))
        db.doneRecords().save(listOf(
            task.copy(id = "a", tag = "阅读", completedAt = 61000, feynmanReflection = "复述要点"),
            task.copy(id = "b", tag = "数学", completedAt = 200, feynmanReflection = "整理错题"),
            task.copy(id = "c", tag = "阅读", completedAt = 80000, feynmanReflection = "　 ")))
        repo.hideTag("阅读")
        assertEquals(listOf("数学"), repo.recentTags.first())
        assertEquals(listOf("阅读", "数学"), repo.usedTags.first())
        val (records, sessions) = repo.tagHistory("阅读").first()
        assertEquals(listOf("c", "a"), records.map { it.id })
        assertEquals("f", sessions.single().id)
        val journal = repo.journal.first()
        assertEquals(listOf("复述要点", "读完第三章", "整理错题"), journal.map { it.text })
        assertEquals(listOf(null, 10L, null), journal.map { it.start })
    }

    @Test fun unlockChecksFreshBalancesAndSecretsInsideTransaction() = runBlocking {
        assertFalse(repo.unlockLandmark("trail_dawn"))
        assertFalse(repo.unlockLandmark("secret_peak"))
        db.dailySummaries().save(listOf(DailySummary(day, actionScore = 80, doneCount = 1, updatedAt = 1)))
        assertFalse(repo.unlockLandmark("mountain_study"))
        val results = List(2) { async { repo.unlockLandmark("trail_dawn") } }.awaitAll()
        assertEquals(1, results.count { it })
        assertFalse(repo.unlockLandmark("mountain_study"))
        assertTrue(repo.unlockLandmark("secret_peak"))
        val saved = db.landmarks().all()
        assertEquals(setOf("camp_start", "trail_dawn", "secret_peak"), saved.map { it.nodeId }.toSet())
        assertEquals(95L, saved.single { it.nodeId == "trail_dawn" }.xpSnapshot)
        db.dailySummaries().clear()
        assertEquals(0, repo.growth(java.time.LocalDate.now()).first().map.availableStamps)
        assertEquals(saved, db.landmarks().all())
    }

    @Test fun realFocusAndFeynmanRowsDriveSecretSnapshotsAndTagMinutes() = runBlocking {
        val session = FocusSession("a", day, FocusMode.STOPWATCH, " 研究 ", 0, 18000,
            startedAt = 0, endedAt = 18000000, reflection = "推导")
        db.focusSessions().save(listOf(session, session.copy(id = "b", tag = "研究", reflection = "\n")))
        db.doneRecords().save((1..9).map { task.copy(id = it.toString(), feynmanReflection = "思考$it") })
        db.recalculate(day)
        val history = repo.growth(java.time.LocalDate.parse(day)).first()
        assertEquals(10, history.achievements.reflections)
        assertEquals(9, history.achievements.doneCount)
        assertEquals(mapOf("研究" to 600L), history.achievements.topTagMinutes)
        assertTrue(repo.unlockLandmark("secret_monolith"))
        assertTrue(repo.unlockLandmark("secret_lantern"))
        val lantern = db.landmarks().all().single { it.nodeId == "secret_lantern" }
        assertEquals(0, lantern.costStamps)
        assertEquals(600L, lantern.focusMinutesSnapshot)
        assertEquals(history.map.xp, lantern.xpSnapshot)
    }

    @Test fun reversedIdsStayChronologicalFromRoomThroughPayloadHttpAndOfflineText() = runBlocking {
        fun at(hour: Int, minute: Int) = LocalDate.parse(day).atTime(hour, minute)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val early = FocusSession("ffffffff-ffff-4fff-8fff-ffffffffffff", day, FocusMode.COUNTDOWN,
            "上午算法", 1500, 1500, startedAt = at(8, 5), endedAt = at(8, 30),
            reflection = "推导递推式", aiIntensity = 1.2, source = FocusSource.MANUAL)
        val late = early.copy(id = "00000000-0000-4000-8000-000000000000", tag = "下午实验",
            startedAt = at(14, 20), endedAt = at(14, 45), reflection = "跑通模型", source = FocusSource.TIMER)
        db.focusSessions().save(listOf(late, early))
        fun outcome(session: FocusSession, title: String) = task.copy(id = session.id, title = title,
            sourceFocusId = session.id, tag = session.tag, completedAt = session.endedAt)
        db.doneRecords().save(listOf(outcome(late, "模型验证"), outcome(early, "算法证明")))
        db.recalculate(day)
        val captured = CompletableDeferred<SummaryContext>()
        generate = { captured.complete(it); "总结" }
        repo.refresh(day).join()
        val context = withTimeout(5000) { captured.await() }
        assertEquals(listOf(1, 2), context.focus.map { it.orderIndex })
        assertEquals(listOf("08:05–08:30", "14:20–14:45"), context.focus.map { it.timeRange })
        assertEquals(listOf(1, 2), context.tasks.map { it.sourceFocusOrder })
        assertEquals(listOf("08:30", "14:45"), context.tasks.map { it.completedTime })
        assertEquals("上午算法", context.tasks.first().tag)
        assertEquals("推导递推式", context.focus.first().reflection)
        assertEquals(1.2, context.focus.first().aiIntensity, 0.0)
        assertEquals(FocusSource.MANUAL, context.focus.first().source)
        val buffer = Buffer()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            chain.request().body!!.writeTo(buffer)
            Response.Builder().protocol(Protocol.HTTP_1_1).code(200).message("OK").request(chain.request())
                .body("""{"choices":[{"finish_reason":"stop","message":{"content":${JsonPrimitive(mockSummary(context, "总结"))}}}]}""".toResponseBody()).build()
        }.build()
        DeepSeekAiClient({ prefs }, http).generateDailySummary(context)
        val messages = Json.parseToJsonElement(buffer.readUtf8()).jsonObject.getValue("messages").jsonArray
        val prompt = messages.first().jsonObject.getValue("content").jsonPrimitive.content
        assertTrue("orderIndex" in prompt && "timeRange" in prompt && "严禁颠倒" in prompt)
        val payload = messages.last().jsonObject.getValue("content").jsonPrimitive.content
        assertEquals(context.payload(), payload)
        val text = OfflineAiEngine.generateDailySummary(context).text
        for (output in listOf(payload, text)) {
            for ((a, b) in listOf("上午算法" to "下午实验", "算法证明" to "模型验证", "08:05–08:30" to "14:20–14:45")) {
                assertTrue(output, output.indexOf(a) >= 0 && output.indexOf(a) < output.indexOf(b))
            }
        }
        assertTrue(text.indexOf("算法证明") < text.indexOf("14:20–14:45"))
    }

    @Test fun importAwaitsSupersededSummariesStillCleaningUp() = runBlocking {
        repo.add(task, 1.0)
        val started = CompletableDeferred<Unit>()
        val cleaningUp = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        generate = {
            started.complete(Unit)
            try { awaitCancellation() } finally {
                withContext(NonCancellable) { cleaningUp.complete(Unit); release.await() }
            }
        }
        val old = repo.refresh(day)
        withTimeout(5000) { started.await() }
        val next = summaries.schedule(day)
        withTimeout(5000) { cleaningUp.await() }
        val cancel = async(start = CoroutineStart.UNDISPATCHED) { summaries.cancelPending() }
        try {
            assertFalse(cancel.isCompleted)
        } finally {
            release.complete(Unit)
        }
        withTimeout(5000) { cancel.await() }
        assertTrue(old.isCompleted && next.isCompleted)
    }

    @Test fun completedUnlockedTaskRemainsEligibleAndAmbiguityIsComputedBeforeTruncation() = runBlocking {
        prefs = UserPreferences()
        val plan = WeeklyPlan(sourceKey = "s", sourceLabel = "科研", weekStart = day, weekEnd = day, createdAt = 1)
        val other = plan.copy(id = "q", sourceKey = "q")
        db.plans().save(listOf(plan, other))
        val item = PlanItem(planId = plan.id, code = "X-1", title = "补码", tag = "计组", createdAt = 1)
        val duplicate = item.copy(id = "z", planId = other.id, sortOrder = 100, title = "电路")
        db.plans().saveItems(listOf(item, duplicate.copy(externalStatus = PlanItemStatus.DONE)))
        assertTrue(repo.add(task.copy(tag = "计组")))
        assertEquals(item.id, saved().planItemId)
        assertFalse(saved().planMatchLocked)
        db.plans().markDone(item.id, 2)
        assertTrue(repo.edit(saved().copy(title = "听课")))
        assertEquals(item.id, saved().planItemId)
        db.plans().saveItems(listOf(duplicate) + (1..40).map {
            item.copy(id = "f$it", code = "F-$it", tag = "其他", title = "阅读", priority = PlanPriority.MUST)
        })
        val prompts = db.plans().inputFor(saved()).candidatePlanItems
        assertTrue(prompts.size <= 25)
        assertTrue(prompts.none { it.id == duplicate.id })
        val kept = prompts.single { it.id == item.id }
        assertTrue(kept.ambiguousTag && kept.ambiguousCode)
        assertNull(match(prompts, "X-1", "计组"))
        assertEquals(item.id, match(prompts, "X-1 补码", "计组")?.id)
        db.plans().saveItems(listOf(item.copy(isArchived = true)))
        assertTrue(db.plans().inputFor(saved()).candidatePlanItems.none { it.id == item.id })
    }

    @Test fun standaloneTaskUsesActualTagAndDiscardsStalePlanEvaluation() = runBlocking {
        val plan = WeeklyPlan(sourceKey = "s",sourceLabel = "研究",weekStart = day,weekEnd = day,createdAt = 1)
        val item = PlanItem(planId = plan.id,code = "C",title = "补码",tag = "唯一标签",createdAt = 1)
        db.plans().save(listOf(plan))
        db.plans().saveItems(listOf(item))
        repo.add(task.copy(tag = item.tag))
        val pending = request()
        val offline = saved()
        assertEquals(item.id,offline.planItemId)
        db.plans().saveItems(listOf(item.copy(isArchived = true)))
        finish(pending)
        assertEquals(offline,saved())
    }

    @Test fun explicitBindingAndOptOutSurviveOnlineEditsAndReevaluation() = runBlocking {
        val plan = WeeklyPlan(sourceKey = "s", sourceLabel = "科研", weekStart = day, weekEnd = day, createdAt = 1)
        val a = PlanItem(planId = plan.id, code = "A", title = "积分", createdAt = 1)
        val b = a.copy(id = "b", code = "B", title = "论文复现")
        db.plans().save(listOf(plan))
        db.plans().saveItems(listOf(a, b))
        suspend fun malicious() {
            val (job, result) = request()
            result.complete(answer.copy(matchedPlanItemId = b.id, matchedSubsteps = listOf("幻觉")))
            withTimeout(5000) { job.join() }
        }
        assertTrue(repo.add(task.copy(planMatchLocked = true, planItemId = a.id)))
        assertEquals(a.id, saved().planItemId)
        assertTrue(db.plans().inputFor(saved()).candidatePlanItems.isEmpty())
        malicious()
        assertEquals(a.id, saved().planItemId)
        repo.reevaluate(task.id)
        malicious()
        assertEquals(a.id, saved().planItemId)
        assertTrue(repo.edit(saved().copy(title = "论文复现", planItemId = null, planMatchLocked = true)))
        assertNull(saved().planItemId)
        malicious()
        repo.reevaluate(task.id)
        malicious()
        assertNull(saved().planItemId)
        assertTrue(saved().planMatchLocked)
        assertEquals("[]", saved().matchedSubstepsJson)
    }

    @Test fun summaryKeepsPhysicalOrderAndEachPlanAcrossBothMidnightBoundaries() = runBlocking {
        val date = LocalDate.parse(day)
        fun at(offset: Long, hour: Int) =
            date.plusDays(offset).atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val plan = WeeklyPlan(sourceKey = "s", sourceLabel = "复习", weekStart = day, weekEnd = day, createdAt = 1)
        val a = PlanItem(planId = plan.id, code = "M-1234567890", title = "积分", createdAt = 1)
        val b = a.copy(id = "b", code = "B", title = "矩阵")
        db.plans().save(listOf(plan))
        db.plans().saveItems(listOf(a, b))
        val early = FocusSession("z", day, FocusMode.STOPWATCH, plannedSeconds = 0, actualSeconds = 3600,
            startedAt = at(-1, 23), endedAt = at(0, 0), planItemId = a.id)
        val late = early.copy(id = "a", startedAt = at(1, 0), endedAt = at(1, 1), planItemId = null)
        db.focusSessions().save(listOf(late, early))
        db.plans().saveLinks(listOf(FocusPlanLink(early.id, a.id, 2700),
            FocusPlanLink(early.id, b.id, 900, sortOrder = 1)))
        db.doneRecords().save(listOf(task.copy(completedAt = at(1, 1)), task.copy(id = "x", completedAt = at(-1, 23))))
        val context = summaries.context(day)
        assertEquals(listOf("前日 23:00–00:00", "次日 00:00–01:00"), context.focus.map { it.timeRange })
        assertEquals(listOf("前日 23:00", "次日 01:00"), context.tasks.map { it.completedTime })
        assertEquals("B", context.focus.first().planCode)
        assertEquals("积分、矩阵", context.focus.first().planTitle)
        assertFalse(a.code in context.payload())
        assertEquals(listOf(45L, 15L), context.weeklyPlans.single().items.map { it.minutes })
        val text = OfflineAiEngine.generateDailySummary(context).text
        assertEquals(text, SummaryTemplate.validateAndNormalize(text, context))
        assertTrue(text.indexOf("前日 23:00–00:00") < text.indexOf("次日 00:00–01:00"))
        assertTrue("积分、矩阵" in text && "前日 23:00 完成" in text && "次日 01:00 完成" in text)
    }
}
