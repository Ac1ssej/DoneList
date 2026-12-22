package com.donelist.app.domain.engine

import androidx.room.withTransaction
import com.donelist.app.data.ai.*
import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.entity.DailySummary
import com.donelist.app.data.local.entity.displayCode
import com.donelist.app.domain.model.SummarySource
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class RealtimeSummaryCoordinator(
    private val db: DoneListDatabase,
    private val ai: AiEngine,
    scope: CoroutineScope,
    private val onDataChanged: () -> Unit = {}
) {
    private val requests = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))

    private class DateJobState {
        val requestSeq = AtomicLong()
        val refreshing = MutableStateFlow(false)
        var job: Job? = null
        @Volatile var suggestion: SummaryGeneration? = null
    }

    private val states = ConcurrentHashMap<String, DateJobState>()
    private fun state(day: String) = states.computeIfAbsent(day) { DateJobState() }

    fun refreshing(day: String): StateFlow<Boolean> = state(day).refreshing

    fun schedule(day: String, immediate: Boolean = false): Job {
        val state = state(day)
        return synchronized(state) {
            val seq = state.requestSeq.incrementAndGet()
            state.job?.cancel()
            state.refreshing.value = true
            val job = requests.launch {
                if (!immediate) delay(2_000)
                refresh(day, state, seq, immediate)
            }
            state.job = job
            job.invokeOnCompletion {
                synchronized(state) {
                    if (seq == state.requestSeq.get()) state.refreshing.value = false
                }
            }
            job
        }
    }

    suspend fun cancelPending() {
        states.values.forEach { state ->
            synchronized(state) {
                state.requestSeq.incrementAndGet()
                state.refreshing.value = false
                state.suggestion = null
            }
        }
        // Also await superseded requests still unwinding cancellation.
        val jobs = requests.coroutineContext.job.children.toList()
        jobs.forEach { it.cancel() }
        jobs.joinAll()
    }

    internal suspend fun context(day: String): SummaryContext {
        val week = db.dailySummaries().range(LocalDate.parse(day).minusDays(6).toString(), day)
        val today = week.find { it.dateKey == day }
        val sessions = db.focusSessions().forDay(day)
        val orders = sessions.mapIndexed { index, row -> row.id to index + 1 }.toMap()
        val records = db.doneRecords().forDay(day)
        val links = sessions.associate { it.id to db.plans().linksForSession(it.id) }
        val ids = (records.mapNotNull { it.planItemId } + links.values.flatten().map { it.planItemId }).distinct()
        val items = ids.mapNotNull { db.plans().item(it) }.associateBy { it.id }
        val plans = db.plans().covering(day).map { plan ->
            WeeklyPlanSummaryInput(plan.sourceLabel, plan.weekTheme, plan.weeklyContext,
                items.values.filter { it.planId == plan.id }.map {
                    PlanProgress(it.displayCode, it.title, db.plans().seconds(it.id) / 60, it.estimatedMinutes)
                })
        }
        return SummaryContext(
            day, records.map {
                ScoredTask(it.input(), it.difficultyScore, it.taskRawScore, LogicalDay.formatInstantTime(day, it.completedAt),
                    it.tag, it.sourceFocusId?.let(orders::get),
                    items[it.planItemId]?.displayCode.orEmpty(), items[it.planItemId]?.title.orEmpty())
            },
            sessions.mapIndexed { index, row ->
                val bound = links.getValue(row.id).mapNotNull { items[it.planItemId] }
                FocusInput(row.mode, row.tag, row.actualSeconds, row.flowState, row.efficiencyFactor,
                    index + 1, LogicalDay.formatTimeRange(day, row.startedAt, row.endedAt), row.reflection, row.aiIntensity, row.source,
                    bound.map { it.displayCode }.filter { it.isNotEmpty() }.joinToString("、"),
                    bound.joinToString("、") { it.title })
            },
            today?.actionScore ?: 0, today?.focusEfficiency ?: 1.0, week.sumOf { it.actionScore } / 7.0,
            week.count { StreakEngine.isActive(it.doneCount, it.focusTotalSeconds) }, plans
        )
    }

    internal fun fingerprint(context: SummaryContext): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(context.payload().toByteArray())
        return bytes.take(16).joinToString("") { "%02x".format(it) }
    }

    private suspend fun refresh(day: String, state: DateJobState, seq: Long, force: Boolean) {
        val (input, last) = db.withTransaction { context(day) to db.dailySummaries().find(day)?.lastRecordFingerprint }
        val expected = fingerprint(input)
        val empty = input.tasks.isEmpty() && input.focus.isEmpty()
        if (!force && !empty && last == expected) return
        val result = if (empty) SummaryGeneration("", SummarySource.EMPTY) else ai.generateDailySummary(input)
        currentCoroutineContext().ensureActive()
        val written = db.withTransaction {
            if (fingerprint(context(day)) != expected || seq != state.requestSeq.get()) return@withTransaction false
            val now = System.currentTimeMillis()
            val dao = db.dailySummaries()
            dao.ensure(DailySummary(day, updatedAt = now))
            dao.publish(day, result.text, result.source, expected, now)
            state.suggestion = result.takeIf { !empty && dao.find(day)?.isUserLocked == true }
            true
        }
        if (written) onDataChanged()
    }

    suspend fun accept(day: String, expected: String): Boolean {
        // Schema v1 stores pending text only. A restored suggestion has no verified provider.
        val source = state(day).suggestion?.takeIf { it.text == expected }?.source ?: SummarySource.EMPTY
        return db.dailySummaries().accept(day, expected, source, System.currentTimeMillis()) == 1
    }
}
