package com.donelist.app.data.repository

import androidx.room.withTransaction
import com.donelist.app.data.ai.*
import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.engine.*
import com.donelist.app.domain.model.*
import java.time.LocalDate
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class DoneRepository(
    private val db: DoneListDatabase,
    private val ai: HybridAiRouter,
    private val summaries: RealtimeSummaryCoordinator,
    scope: CoroutineScope,
    private val importMutex: Mutex
) {
    private val evaluations = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
    val habits = db.habits().observe()
    fun records(day: String) = db.doneRecords().observe(day)
    fun summary(day: String) = db.dailySummaries().observe(day)

    suspend fun saveHabit(habit: Habit) = importMutex.withLock {
        require(habit.name.isNotBlank() && habit.category.isNotBlank())
        require(habit.referenceQuantity.isFinite() && habit.referenceQuantity > 0)
        habit.minBaselineQuantity?.let { require(it.isFinite() && it > 0) }
        require(habit.defaultDifficulty in 0.6..2.0)
        db.habits().save(listOf(habit.copy(updatedAt = System.currentTimeMillis())))
    }

    suspend fun archive(id: String) = importMutex.withLock {
        db.withTransaction {
            val habit = db.habits().find(id) ?: return@withTransaction
            db.habits().save(listOf(habit.copy(isArchived = true, updatedAt = System.currentTimeMillis())))
        }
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
            val initial = when {
                manual != null -> TaskEvaluation(manual, null, "手动调整", DifficultySource.USER_MANUAL)
                old?.difficultyLocked == true && old.habitId == record.habitId ->
                    TaskEvaluation(old.difficultyScore, null, old.difficultyReason, old.difficultySource)
                habit?.difficultyLocked == true -> TaskEvaluation(habit.defaultDifficulty, null,
                    habit.difficultyReason.limitChars(40), DifficultySource.HABIT_DEFAULT)
                else -> OfflineAiEngine.evaluateTask(record.input())
            }
            val row = record.copy(
                revision = (old?.revision ?: 0L) + 1,
                completedAt = old?.completedAt ?: record.completedAt,
                difficultyLocked = initial.source != DifficultySource.AI_OFFLINE,
                difficultySource = initial.source, difficultyScore = initial.difficulty,
                difficultyReason = initial.reason, updatedAt = System.currentTimeMillis()
            )
            val scored = row.copy(taskRawScore = ActionScoreEngine.taskScore(row))
            db.doneRecords().save(listOf(scored))
            recalculate(row.dateKey)
            scored
        } ?: return@withLock false
        summaries.schedule(saved.dateKey)
        if (!saved.difficultyLocked) evaluate(saved, manualRequest = false)
        true
    }

    suspend fun delete(id: String) = importMutex.withLock {
        val day = db.withTransaction {
            val old = db.doneRecords().find(id) ?: return@withTransaction null
            db.doneRecords().delete(id)
            recalculate(old.dateKey)
            old.dateKey
        }
        if (day != null) summaries.schedule(day)
    }

    suspend fun reevaluate(id: String) = importMutex.withLock {
        val row = db.withTransaction {
            val old = db.doneRecords().find(id) ?: return@withTransaction null
            val unlocked = old.copy(difficultyLocked = false, revision = old.revision + 1,
                updatedAt = System.currentTimeMillis())
            db.doneRecords().save(listOf(unlocked))
            unlocked
        } ?: return@withLock
        evaluate(row, manualRequest = true)
    }

    private fun evaluate(row: DoneRecord, manualRequest: Boolean) {
        evaluations.launch {
            if (!manualRequest && !ai.onlineEnabled()) return@launch
            val result = ai.evaluateTask(row.input())
            ensureActive()
            val level = result.milestone.takeIf { row.recordMode == RecordMode.MILESTONE }
            val updated = row.copy(difficultyScore = result.difficulty, milestoneLevel = level ?: row.milestoneLevel)
            val changed = db.withTransaction {
                val count = db.doneRecords().updateDifficulty(row.id, row.revision, updated.difficultyScore,
                    result.source, result.reason.limitChars(40), ActionScoreEngine.taskScore(updated),
                    System.currentTimeMillis(), level)
                if (count == 1) recalculate(row.dateKey)
                count == 1
            }
            if (changed) summaries.schedule(row.dateKey)
        }
    }

    private suspend fun recalculate(day: String) {
        val records = db.doneRecords().forDay(day)
        val stats = ActionScoreEngine.calculate(records, db.focusSessions().forDay(day))
        val now = System.currentTimeMillis()
        db.dailySummaries().ensure(DailySummary(day, updatedAt = now))
        db.dailySummaries().updateStats(day, ActionScoreConfig.SCORE_RULES_VERSION, stats.actionScore,
            stats.taskRawTotal, stats.focusTotalSeconds, stats.focusEfficiency, stats.focusBaseScore,
            records.size, now)
    }

    suspend fun saveSummary(day: String, text: String) = importMutex.withLock {
        db.withTransaction {
            val now = System.currentTimeMillis()
            db.dailySummaries().ensure(DailySummary(day, updatedAt = now))
            db.dailySummaries().edit(day, text, now)
        }
    }

    suspend fun acceptSuggestion(day: String, expected: String) =
        importMutex.withLock { summaries.accept(day, expected) }

    suspend fun refresh(day: String) = importMutex.withLock { summaries.schedule(day, immediate = true) }
    fun refreshing(day: String) = summaries.refreshing(day)

    suspend fun cancelPending() {
        val jobs = evaluations.coroutineContext.job.children.toList()
        jobs.forEach { it.cancel() }
        jobs.joinAll()
    }
}
