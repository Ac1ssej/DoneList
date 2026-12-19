package com.donelist.app.data.repository

import androidx.room.withTransaction
import com.donelist.app.data.ai.*
import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.entity.DoneRecord
import com.donelist.app.data.local.entity.FocusSession
import com.donelist.app.data.local.prefs.*
import com.donelist.app.data.local.prefs.ActiveFocus.Phase
import com.donelist.app.domain.engine.*
import com.donelist.app.domain.model.*
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun normalizeTitle(s: String) = s.trim().lowercase().replace(Regex("\\s+"), " ")

class FocusRepository(
    private val db: DoneListDatabase,
    private val store: ActiveFocusStore,
    private val mutex: Mutex,
    private val summaries: RealtimeSummaryCoordinator,
    private val ai: HybridAiRouter,
    scope: CoroutineScope,
    private val clock: () -> FocusTime,
    private val onTimer: (ActiveFocus?, Boolean) -> Unit,
    private val onReminder: suspend (Phase) -> Unit,
    private val onDataChanged: () -> Unit
) {
    private val analyses = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
    val active = store.data
    val rating = MutableStateFlow<FocusSession?>(null)
    val offerBreak = MutableStateFlow(false)

    init {
        // Acquire the import gate before any new analysis can start on this process.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            mutex.withLock { db.focusSessions().settlePending() }
        }
    }

    suspend fun start(
        mode: FocusMode, minutes: Int, tag: String, phase: Phase = Phase.FOCUS,
        breakAfterFocus: Boolean = false
    ) = mutex.withLock {
        if (store.current() != null) return@withLock
        require(phase == Phase.FOCUS || mode == FocusMode.COUNTDOWN && offerBreak.value)
        val planned = if (mode == FocusMode.STOPWATCH) 0 else minutes.also { require(it in 1..240) } * 60
        val resets = if (phase == Phase.BREAK) 0 else store.pendingResets()
        val now = clock()
        val timer = ActiveFocus(UUID.randomUUID().toString(), phase, mode, tag.trim(), planned,
            0, now.elapsed, now.wall, now.boot, true, 0, resets, now.wall,
            breakAfterFocus = mode == FocusMode.COUNTDOWN && (phase == Phase.BREAK || breakAfterFocus))
        store.save(timer)
        offerBreak.value = false
        if (phase == Phase.FOCUS) rating.value = null
        onTimer(timer, true)
    }

    suspend fun recover(visible: Boolean = false) = change(visible, Action.RECOVER)
    suspend fun pause() = change(true, Action.PAUSE)
    suspend fun resume() = change(true, Action.RESUME)
    suspend fun reset() = change(true, Action.RESET)
    suspend fun finish() = change(true, Action.FINISH)

    private enum class Action { RECOVER, PAUSE, RESUME, RESET, FINISH }

    private suspend fun change(visible: Boolean, action: Action) = mutex.withLock {
        val timer = store.current() ?: return@withLock
        val now = clock()
        val elapsed = timer.elapsedMs(now)
        val seconds = (elapsed / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val due = timer.plannedSeconds > 0 && seconds >= timer.plannedSeconds
        when {
            due || action == Action.FINISH -> {
                if (!due && (seconds < 60 || timer.phase == Phase.BREAK)) return@withLock
                // A crash between Room commit and DataStore cleanup replays the same UUID.
                withContext(NonCancellable) {
                    val completed = if (timer.phase == Phase.BREAK) null else {
                        val end = (if (due) timer.expectedEndWallMs else now.wall).coerceAtLeast(timer.startedAtWallMs)
                        val row = FocusSession(timer.sessionId,
                            Instant.ofEpochMilli(end).atZone(ZoneId.systemDefault()).toLocalDate().toString(),
                            timer.mode, timer.tag, timer.plannedSeconds, if (due) timer.plannedSeconds else seconds,
                            timer.pauseCount, timer.resetCount, startedAt = timer.startedAtWallMs,
                            endedAt = end, updatedAt = now.wall)
                        db.withTransaction {
                            val id = timer.planItemId?.takeIf { db.plans().item(it) != null }
                            val scored = row.copy(efficiencyFactor = ActionScoreEngine.efficiency(row),
                                planItemId = id, planMatchLocked = id != null || timer.planItemId == null && timer.planMatchLocked)
                            if (db.focusSessions().insertOnce(scored) == -1L) return@withTransaction null
                            db.recalculate(row.dateKey)
                            scored
                        }
                    }
                    store.save(null)
                    onTimer(null, false)
                    if (completed != null) {
                        rating.value = completed
                        offerBreak.value = timer.breakAfterFocus
                        changed(completed.dateKey)
                    }
                    if (due && (timer.phase == Phase.BREAK || completed != null)) onReminder(timer.phase)
                }
            }
            action == Action.RESET -> {
                store.save(null, if (timer.phase == Phase.BREAK) 0 else timer.resetCount + 1)
                onTimer(null, false)
            }
            action == Action.PAUSE && timer.isRunning || action == Action.RESUME && !timer.isRunning ||
                    action == Action.RECOVER && timer.isRunning && timer.bootCount != now.boot -> {
                val updated = timer.copy(accumulatedSeconds = seconds, partialMs = (elapsed % 1000).toInt(),
                    anchorElapsedMs = now.elapsed, anchorWallMs = now.wall, bootCount = now.boot,
                    isRunning = action != Action.PAUSE, pauseCount = timer.pauseCount + if (action == Action.PAUSE) 1 else 0)
                store.save(updated)
                onTimer(updated, visible)
            }
            action == Action.RECOVER && timer.isRunning -> onTimer(timer, visible)
        }
    }

    suspend fun addManualSession(
        endDate: LocalDate, startTime: LocalTime, endTime: LocalTime, tag: String, reflection: String = ""
    ): FocusSession = mutex.withLock {
        val now = clock().wall
        val zone = ZoneId.systemDefault()
        require(endDate <= Instant.ofEpochMilli(now).atZone(zone).toLocalDate())
        val startDate = if (endTime < startTime) endDate.minusDays(1) else endDate
        val start = startDate.atTime(startTime).atZone(zone).toInstant().toEpochMilli()
        val end = endDate.atTime(endTime).atZone(zone).toInstant().toEpochMilli()
        require(start >= 0 && end <= now && end - start in 60_000L..28_800_000L)
        val seconds = ((end - start) / 1000).toInt()
        val row = FocusSession(dateKey = endDate.toString(), mode = FocusMode.COUNTDOWN,
            tag = tag.trim(), plannedSeconds = seconds, actualSeconds = seconds,
            startedAt = start, endedAt = end, updatedAt = now, source = FocusSource.MANUAL,
            reflection = reflection)
        val online = reflection.isNotBlank() && ai.onlineEnabled()
        val saved = db.withTransaction { initialAnalysis(row, online) }
        publish(saved)
        saved
    }

    suspend fun saveReflection(sessionId: String, reflection: String): Boolean = mutex.withLock {
        val online = reflection.isNotBlank() && ai.onlineEnabled()
        val saved = db.withTransaction {
            val old = db.focusSessions().find(sessionId) ?: return@withTransaction null
            initialAnalysis(old.copy(reflection = reflection, revision = old.revision + 1,
                updatedAt = nextUpdate(old)), online)
        } ?: return@withLock false
        publish(saved)
        true
    }

    private fun nextUpdate(row: FocusSession) = maxOf(clock().wall, row.updatedAt + 1)

    private suspend fun initialAnalysis(row: FocusSession, online: Boolean): FocusSession {
        val status = when {
            row.reflection.isBlank() -> ExtractionStatus.NONE
            online -> ExtractionStatus.PENDING
            else -> ExtractionStatus.DONE
        }
        val result = if (status == ExtractionStatus.NONE) null
            else OfflineAiEngine.analyzeFocusReflection(row.analysisInput())
        return applyAnalysis(row.copy(extractionStatus = status), result, DifficultySource.AI_OFFLINE)
    }

    // Both passes read protected titles inside the same transaction that replaces machine output.
    private suspend fun applyAnalysis(
        row: FocusSession, result: FocusAnalysisResult?, source: DifficultySource
    ): FocusSession {
        val session = if (row.intensityLocked) row else row.copy(
            aiIntensity = result?.intensity ?: 1.0, aiIntensityReason = result?.intensityReason.orEmpty())
        val records = db.doneRecords()
        records.deleteUneditedExtractions(session.id)
        if (result != null) {
            val titles = records.editedTitles(session.id).mapTo(mutableSetOf(), ::normalizeTitle)
            val tasks = result.extractedTasks.mapNotNull { item ->
                if (!titles.add(normalizeTitle(item.title))) return@mapNotNull null
                val task = DoneRecord(dateKey = session.dateKey, title = item.title, detailNote = item.detailNote,
                    recordMode = RecordMode.MILESTONE, milestoneLevel = item.milestoneLevel,
                    difficultyScore = item.difficulty, difficultySource = source, difficultyReason = item.reason,
                    completedAt = session.endedAt, updatedAt = session.updatedAt, tag = session.tag,
                    sourceFocusId = session.id, isAiExtracted = true, userEdited = false)
                task.copy(taskRawScore = ActionScoreEngine.taskScore(task))
            }
            records.save(tasks)
        }
        return saveScored(session)
    }

    private suspend fun saveScored(row: FocusSession): FocusSession {
        val scored = row.copy(efficiencyFactor = ActionScoreEngine.efficiency(row))
        db.focusSessions().save(listOf(scored))
        db.recalculate(scored.dateKey)
        return scored
    }

    private fun publish(saved: FocusSession) {
        changed(saved.dateKey)
        if (saved.extractionStatus != ExtractionStatus.PENDING) return
        analyses.launch {
            try {
                val result = ai.analyzeOnline(saved.analysisInput())
                ensureActive()
                // Waiting for the gate is cancellable: an import can cancel and join us while holding it.
                mutex.withLock {
                    val updated = db.withTransaction {
                        val current = db.focusSessions().find(saved.id) ?: return@withTransaction false
                        if (current.revision != saved.revision || current.extractionStatus != ExtractionStatus.PENDING)
                            return@withTransaction false
                        val row = current.copy(updatedAt = nextUpdate(current), extractionStatus = ExtractionStatus.DONE)
                        applyAnalysis(row, result, DifficultySource.AI_ONLINE)
                        true
                    }
                    if (updated) changed(saved.dateKey)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ensureActive()
                mutex.withLock {
                    if (db.focusSessions().failAnalysis(saved.id, saved.revision, clock().wall) == 1) onDataChanged()
                }
            }
        }
    }

    suspend fun retryAnalysis(sessionId: String): Boolean = mutex.withLock {
        if (!ai.onlineEnabled()) return@withLock false
        val saved = db.withTransaction {
            val old = db.focusSessions().find(sessionId) ?: return@withTransaction null
            if (old.extractionStatus != ExtractionStatus.FAILED || old.reflection.isBlank()) return@withTransaction null
            val row = old.copy(revision = old.revision + 1, extractionStatus = ExtractionStatus.PENDING,
                updatedAt = nextUpdate(old))
            db.focusSessions().save(listOf(row))
            row
        } ?: return@withLock false
        publish(saved)
        true
    }

    suspend fun updateIntensity(sessionId: String, intensity: Double, state: FlowState? = null): Boolean = mutex.withLock {
        require(intensity in ActionScoreConfig.EFFICIENCY_MIN..ActionScoreConfig.EFFICIENCY_MAX)
        val saved = db.withTransaction {
            val old = db.focusSessions().find(sessionId) ?: return@withTransaction null
            val status = if (old.extractionStatus == ExtractionStatus.PENDING) ExtractionStatus.DONE else old.extractionStatus
            saveScored(old.copy(flowState = state ?: old.flowState, aiIntensity = intensity, aiIntensityReason = "手动调整", intensityLocked = true,
                revision = old.revision + 1, extractionStatus = status, updatedAt = nextUpdate(old)))
        } ?: return@withLock false
        changed(saved.dateKey)
        true
    }

    suspend fun cancelPending() {
        val jobs = analyses.coroutineContext.job.children.toList()
        jobs.forEach { it.cancel() }
        jobs.joinAll()
        // An invalid import can abort after cancellation. Keep the committed offline results usable.
        db.focusSessions().settlePending()
    }

    suspend fun rate(id: String, state: FlowState) = edit(id, state)
    suspend fun delete(id: String) = edit(id, null)

    private suspend fun edit(id: String, state: FlowState?) = mutex.withLock {
        val day = db.withTransaction {
            val dao = db.focusSessions()
            val row = dao.find(id) ?: return@withTransaction null
            if (state == null) {
                db.doneRecords().deleteUneditedExtractions(id)
                db.doneRecords().detachRemaining(id, clock().wall)
                dao.delete(id)
            } else dao.rate(id, state, ActionScoreEngine.efficiency(row.copy(flowState = state)), nextUpdate(row))
            db.recalculate(row.dateKey)
            row.dateKey
        }
        if (rating.value?.id == id) rating.value = null
        if (day != null) changed(day)
    }

    private fun changed(day: String) {
        summaries.schedule(day)
        onDataChanged()
    }
}
