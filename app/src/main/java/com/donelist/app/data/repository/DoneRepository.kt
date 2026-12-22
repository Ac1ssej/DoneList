package com.donelist.app.data.repository

import androidx.room.withTransaction
import com.donelist.app.data.ai.*
import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.engine.*
import com.donelist.app.domain.model.*
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class DoneRepository(
    private val db: DoneListDatabase,
    private val ai: HybridAiRouter,
    private val summaries: RealtimeSummaryCoordinator,
    scope: CoroutineScope,
    private val importMutex: Mutex,
    private val onDataChanged: () -> Unit = {},
    private val cutoffHour: suspend () -> Int = { 0 }
) {
    private val evaluations = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
    private val pending = ConcurrentHashMap<String, Job>()
    val habits = db.habits().observe()
    fun records(day: String) = db.doneRecords().observe(day)
    fun summary(day: String) = db.dailySummaries().observe(day)
    fun focus(day: String) = db.focusSessions().observe(day)
    fun reflections() = db.doneRecords().reflections().map { rows -> rows.filter { it.feynmanReflection.isNotBlank() } }

    fun month(month: YearMonth) = db.dailySummaries()
        .activity(month.atDay(1).toString(), month.atEndOfMonth().toString())
        .map { HistoryStats.month(month, it) }

    val recentTags = db.tags().recent()
    val usedTags = db.tags().used()
    val journal = db.tags().journal()
    fun tagHistory(tag: String) = combine(db.tags().records(tag), db.tags().sessions(tag)) { records, sessions ->
        records to sessions
    }

    suspend fun hideTag(tag: String) = importMutex.withLock {
        require(tag.isNotBlank())
        db.tags().save(listOf(HiddenTag(tag.trim(), System.currentTimeMillis())))
        onDataChanged()
    }

    fun growth(today: LocalDate) = db.invalidationTracker.createFlow(
        "daily_summaries", "focus_sessions", "done_records", "unlocked_landmarks"
    ).map { db.withTransaction { growthSnapshot(today, db.landmarks().all()) } }.distinctUntilChanged().flowOn(Dispatchers.Default)

    private suspend fun growthSnapshot(today: LocalDate, unlocked: List<UnlockedLandmark>): GrowthHistory = with(db.landmarks()) {
        val day = today.toString()
        HistoryStats.growth(today, activity(day), unlocked, focusTotals(day), feynmanCount(day))
    }

    suspend fun unlockLandmark(nodeId: String): Boolean = importMutex.withLock {
        val saved = db.withTransaction {
            val unlocked = db.landmarks().all()
            val history = growthSnapshot(LogicalDay.today(cutoffHour()), unlocked)
            val node = history.map.stations.find { it.nodeId == nodeId && it.canUnlock }
                ?: return@withTransaction false
            val now = System.currentTimeMillis()
            val rows = buildList {
                if (unlocked.none { it.nodeId == "camp_start" })
                    add(UnlockedLandmark("camp_start", now, 0, 0, 0))
                add(UnlockedLandmark(nodeId, now, history.map.xp, history.achievements.focusMinutes, node.costStamps))
            }
            db.landmarks().save(rows)
            true
        }
        if (saved) onDataChanged()
        saved
    }

    fun trend(id: String, today: LocalDate) = db.doneRecords().forHabit(id)
        .map { HistoryStats.trend(today, it) }.flowOn(Dispatchers.Default)

    fun memories(today: LocalDate): Flow<List<MemoryDay>> {
        val dates = listOf(7, 30).associateWith { today.minusDays(it.toLong()).toString() }
        val keys = dates.values.toList()
        return combine(db.doneRecords().memories(keys), db.dailySummaries().memories(keys)) { rows, summaries ->
            dates.mapNotNull { (ago, key) ->
                val records = rows.filter { it.dateKey == key }
                val summary = summaries.find { it.dateKey == key }
                if (records.isEmpty() && (summary?.focusTotalSeconds ?: 0L) < 60L) null
                else MemoryDay(ago, LocalDate.parse(key), records, summary)
            }
        }
    }

    suspend fun saveHabit(habit: Habit) = importMutex.withLock {
        require(habit.name.isNotBlank() && habit.category.isNotBlank())
        require(habit.referenceQuantity.isFinite() && habit.referenceQuantity > 0)
        habit.minBaselineQuantity?.let { require(it.isFinite() && it > 0) }
        require(habit.defaultDifficulty in 0.6..2.0)
        db.habits().save(listOf(habit.copy(updatedAt = System.currentTimeMillis())))
        onDataChanged()
    }

    suspend fun moveHabit(id: String, offset: Int) = importMutex.withLock {
        val changed = db.withTransaction {
            val rows = db.habits().ordered().toMutableList()
            val index = rows.indexOfFirst { it.id == id }
            val target = index + offset
            if (index < 0 || target !in rows.indices || rows[index].isArchived != rows[target].isArchived)
                return@withTransaction false
            rows.add(target, rows.removeAt(index))
            val now = System.currentTimeMillis()
            db.habits().save(rows.mapIndexedNotNull { i, row ->
                if (row.sortOrder == i) null else row.copy(sortOrder = i, updatedAt = now)
            })
            true
        }
        if (changed) onDataChanged()
    }

    suspend fun archive(id: String, archived: Boolean = true) = importMutex.withLock {
        val changed = db.withTransaction {
            val habit = db.habits().find(id) ?: return@withTransaction false
            db.habits().save(listOf(habit.copy(isArchived = archived, updatedAt = System.currentTimeMillis())))
            true
        }
        if (changed) onDataChanged()
    }

    suspend fun add(record: DoneRecord, manual: Double? = null) = save(record, manual, editing = false)
    suspend fun edit(record: DoneRecord, manual: Double? = null) = save(record, manual, editing = true)

    private suspend fun save(record: DoneRecord, manual: Double?, editing: Boolean) = importMutex.withLock {
        require(record.title.isNotBlank() && LocalDate.parse(record.dateKey).toString() == record.dateKey)
        require(record.referenceQuantitySnapshot.isFinite() && record.referenceQuantitySnapshot > 0)
        require(manual == null || manual in 0.6..2.0)
        if (record.recordMode == RecordMode.MILESTONE) require(record.milestoneLevel != null && record.quantity == null)
        else require(record.milestoneLevel == null && record.quantity != null &&
            record.quantity.isFinite() && record.quantity > 0)
        val saved = db.withTransaction {
            val old = db.doneRecords().find(record.id)
            if (editing) {
                if (old == null || old.revision != record.revision) return@withTransaction null
                require(old.dateKey == record.dateKey)
            } else require(old == null)
            val habit = record.habitId?.let { requireNotNull(db.habits().find(it)) }
            val linked = old?.sourceFocusId != null
            val explicit = record.planMatchLocked || (record.planItemId != null && record.planItemId != old?.planItemId)
            val locked = !linked && (explicit || old?.planMatchLocked == true)
            val target = if (!linked && explicit) record.planItemId else old?.planItemId
            if (locked && target != null && target != old?.planItemId)
                require(db.plans().item(target)?.isArchived == false) { "计划项已删除或归档" }
            val input = db.plans().inputFor(record.copy(sourceFocusId = old?.sourceFocusId,
                planMatchLocked = locked, planItemId = target))
            val offline = OfflineAiEngine.evaluateTask(input)
            val initial = when {
                manual != null -> TaskEvaluation(manual, null, "手动调整", DifficultySource.USER_MANUAL)
                old?.difficultyLocked == true && old.habitId == record.habitId ->
                    TaskEvaluation(old.difficultyScore, null, old.difficultyReason, old.difficultySource)
                habit?.difficultyLocked == true -> TaskEvaluation(habit.defaultDifficulty, null,
                    habit.difficultyReason.limitChars(40), DifficultySource.HABIT_DEFAULT)
                else -> offline
            }
            val row = record.copy(
                sourceFocusId = old?.sourceFocusId,
                planMatchLocked = if (linked) old!!.planMatchLocked else locked,
                planItemId = if (linked || locked) target else offline.matchedPlanItemId,
                matchedSubstepsJson = if (linked) old!!.matchedSubstepsJson else Json.encodeToString(offline.matchedSubsteps),
                isAiExtracted = old?.isAiExtracted ?: false,
                userEdited = editing,
                revision = (old?.revision ?: 0L) + 1,
                completedAt = old?.completedAt ?: record.completedAt,
                difficultyLocked = initial.source != DifficultySource.AI_OFFLINE,
                difficultySource = initial.source, difficultyScore = initial.difficulty,
                difficultyReason = initial.reason, updatedAt = maxOf(System.currentTimeMillis(), (old?.updatedAt ?: 0) + 1)
            )
            val scored = row.copy(taskRawScore = ActionScoreEngine.taskScore(row))
            db.doneRecords().save(listOf(scored))
            db.recalculate(row.dateKey)
            scored
        } ?: return@withLock false
        pending.remove(saved.id)?.cancel()
        recordsChanged(saved.dateKey)
        if (!saved.difficultyLocked) evaluate(saved, manualRequest = false)
        true
    }

    suspend fun delete(id: String) = importMutex.withLock {
        val day = db.withTransaction {
            val old = db.doneRecords().find(id) ?: return@withTransaction null
            db.doneRecords().delete(id)
            db.recalculate(old.dateKey)
            old.dateKey
        }
        pending.remove(id)?.cancel()
        if (day != null) recordsChanged(day)
    }

    suspend fun reevaluate(id: String): Job? = importMutex.withLock {
        val row = db.withTransaction {
            val old = db.doneRecords().find(id) ?: return@withTransaction null
            val unlocked = old.copy(difficultyLocked = false, revision = old.revision + 1,
                updatedAt = System.currentTimeMillis())
            db.doneRecords().save(listOf(unlocked))
            unlocked
        } ?: return@withLock null
        onDataChanged()
        evaluate(row, manualRequest = true)
    }

    private suspend fun evaluate(row: DoneRecord, manualRequest: Boolean): Job {
        pending.remove(row.id)?.cancel()
        val input = db.withTransaction { db.plans().inputFor(row) }
        val job = evaluations.launch(start = CoroutineStart.LAZY) {
            if (!manualRequest && !ai.onlineEnabled()) return@launch
            val result = ai.evaluateTask(input).sanitize(input)
            ensureActive()
            importMutex.withLock {
                val changed = db.withTransaction {
                    val old = db.doneRecords().find(row.id) ?: return@withTransaction false
                    if (old.revision != row.revision || old.dateKey != row.dateKey || old.difficultyLocked ||
                        old.planItemId != row.planItemId || db.plans().inputFor(old) != input) return@withTransaction false
                    val independent = old.sourceFocusId == null
                    val level = result.milestone.takeIf { old.recordMode == RecordMode.MILESTONE }
                    val updated = old.copy(difficultyScore = result.difficulty, milestoneLevel = level ?: old.milestoneLevel,
                        difficultySource = result.source, difficultyReason = result.reason.limitChars(40),
                        planItemId = if (independent && !old.planMatchLocked) result.matchedPlanItemId else old.planItemId,
                        matchedSubstepsJson = if (independent) Json.encodeToString(result.matchedSubsteps) else old.matchedSubstepsJson,
                        updatedAt = maxOf(old.updatedAt + 1, System.currentTimeMillis()))
                    db.doneRecords().save(listOf(updated.copy(taskRawScore = ActionScoreEngine.taskScore(updated))))
                    db.recalculate(row.dateKey)
                    true
                }
                if (changed) recordsChanged(row.dateKey)
            }
        }
        pending[row.id] = job
        job.invokeOnCompletion { pending.remove(row.id, job) }
        job.start()
        return job
    }

    private fun recordsChanged(day: String) {
        onDataChanged()
        summaries.schedule(day)
    }

    suspend fun saveSummary(day: String, text: String) = importMutex.withLock {
        db.withTransaction {
            val now = System.currentTimeMillis()
            db.dailySummaries().ensure(DailySummary(day, updatedAt = now))
            db.dailySummaries().edit(day, text, now)
        }
        onDataChanged()
    }

    suspend fun acceptSuggestion(day: String, expected: String) =
        importMutex.withLock { summaries.accept(day, expected).also { if (it) onDataChanged() } }

    suspend fun refresh(day: String) = importMutex.withLock { summaries.schedule(day, immediate = true) }
    fun refreshing(day: String) = summaries.refreshing(day)

    internal fun hasPendingWork() = pending.isNotEmpty()

    /** Caller holds the import mutex and has already verified the emergency snapshot. */
    internal suspend fun recalculateAllHistory(): Int {
        val count = db.withTransaction {
            val days = db.dailySummaries().historyDays()
            for (day in days) {
                val records = db.doneRecords().forDay(day)
                for (row in records) db.doneRecords().updateTaskRawScore(row.id, ActionScoreEngine.taskScore(row))
                db.recalculate(day, records, db.focusSessions().forDay(day), preserveTimestamp = true)
            }
            days.size
        }
        onDataChanged()
        return count
    }

    suspend fun cancelPending() {
        val jobs = evaluations.coroutineContext.job.children.toList()
        jobs.forEach { it.cancel() }
        jobs.joinAll()
    }
}

internal suspend fun DoneListDatabase.sessionDifficulties(sessions: List<FocusSession>): Map<String, Double> =
    buildMap {
        for (session in sessions) plans().sessionDifficulty(session.id)?.let { put(session.id, it) }
    }

internal suspend fun DoneListDatabase.recalculateAfterLinkChange(day: String) {
    val old = dailySummaries().find(day)
    if (old == null || old.scoreRulesVersion >= 3) recalculate(day)
}

internal suspend fun DoneListDatabase.recalculate(day: String) =
    recalculate(day, doneRecords().forDay(day), focusSessions().forDay(day), preserveTimestamp = false)

internal suspend fun DoneListDatabase.recalculate(
    day: String, records: List<DoneRecord>, sessions: List<FocusSession>, preserveTimestamp: Boolean
) {
    val stats = ActionScoreEngine.calculate(records, sessions, sessionDifficulties(sessions))
    val summaries = dailySummaries()
    val version = ActionScoreConfig.SCORE_RULES_VERSION
    if (preserveTimestamp) {
        if (summaries.find(day) == null) {
            val timestamp = maxOf(records.maxOfOrNull { it.updatedAt } ?: 0L, sessions.maxOfOrNull { it.updatedAt } ?: 0L)
            summaries.ensure(DailySummary(day, updatedAt = timestamp))
        }
        summaries.updateStatsPreservingTimestamp(day, version, stats.actionScore, stats.taskRawTotal,
            stats.focusTotalSeconds, stats.focusEfficiency, stats.focusBaseScore, records.size)
    } else {
        val now = System.currentTimeMillis()
        summaries.ensure(DailySummary(day, updatedAt = now))
        summaries.updateStats(day, version, stats.actionScore, stats.taskRawTotal, stats.focusTotalSeconds,
            stats.focusEfficiency, stats.focusBaseScore, records.size, now)
    }
}
