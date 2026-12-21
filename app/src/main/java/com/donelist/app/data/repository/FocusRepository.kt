package com.donelist.app.data.repository

import androidx.room.withTransaction
import com.donelist.app.data.ai.*
import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.entity.*
import com.donelist.app.data.local.prefs.*
import com.donelist.app.data.local.prefs.ActiveFocus.Phase
import com.donelist.app.domain.engine.*
import com.donelist.app.domain.model.*
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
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
    private val pending = ConcurrentHashMap<String, Job>()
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
        breakAfterFocus: Boolean = false, planItemId: String? = null, planMatchLocked: Boolean = false
    ) = mutex.withLock {
        if (store.current() != null) return@withLock
        require(phase == Phase.FOCUS || mode == FocusMode.COUNTDOWN && offerBreak.value)
        val target = planItemId.takeIf { phase == Phase.FOCUS }
        require(target == null || db.plans().item(target)?.isArchived == false) { "计划项已删除或归档" }
        val planned = if (mode == FocusMode.STOPWATCH) 0 else minutes.also { require(it in 1..240) } * 60
        val resets = if (phase == Phase.BREAK) 0 else store.pendingResets()
        val now = clock()
        val timer = ActiveFocus(UUID.randomUUID().toString(), phase, mode, tag.trim(), planned,
            0, now.elapsed, now.wall, now.boot, true, 0, resets, now.wall,
            planItemIds = listOfNotNull(target), currentSegmentItemId = target,
            planItemId = target, planMatchLocked = phase == Phase.FOCUS && (target != null || planMatchLocked),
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
                            if (id != null) db.plans().saveLinks(listOf(FocusPlanLink(row.id, id, scored.actualSeconds)))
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
        endDate: LocalDate, startTime: LocalTime, endTime: LocalTime, tag: String, reflection: String = "",
        planItemId: String? = null, planMatchLocked: Boolean = false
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
            reflection = reflection, planItemId = planItemId, planMatchLocked = planItemId != null || planMatchLocked)
        val online = reflection.isNotBlank() && ai.onlineEnabled()
        val saved = db.withTransaction {
            require(planItemId == null || db.plans().item(planItemId)?.isArchived == false) { "计划项已删除或归档" }
            initialAnalysis(row, online)
        }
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
            else OfflineAiEngine.analyzeFocusReflection(db.plans().inputFor(row))
        return applyAnalysis(row.copy(extractionStatus = status), result, DifficultySource.AI_OFFLINE)
    }

    // Both passes read protected titles inside the same transaction that replaces machine output.
    private suspend fun applyAnalysis(
        row: FocusSession, result: FocusAnalysisResult?, source: DifficultySource
    ): FocusSession {
        val existing = db.plans().linksForSession(row.id)
        // The single-item analyser must not collapse a multi-item group restored from backup.
        val linked = if (existing.size > 1) row else {
            val previous = existing.singleOrNull()
            val protected = previous != null && previous.allocationSource >= AllocationSource.CHECKPOINT
            val id = if (row.planMatchLocked || protected) row.planItemId else result?.matchedPlanItemId
            val steps = Json.encodeToString(result?.matchedSubsteps.orEmpty().distinct())
            val link = id?.let {
                (previous?.takeIf { it.planItemId == id } ?: FocusPlanLink(row.id, id, row.actualSeconds))
                    .copy(matchedSubstepsJson = steps)
            }
            replaceLinks(row, listOfNotNull(link))
        }
        val session = if (row.intensityLocked) linked else linked.copy(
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
                    planItemId = session.planItemId, matchedSubstepsJson = session.matchedSubstepsJson,
                    sourceFocusId = session.id, isAiExtracted = true, userEdited = false)
                task.copy(taskRawScore = ActionScoreEngine.taskScore(task))
            }
            records.save(tasks)
        }
        return saveScored(session)
    }

    private suspend fun replaceLinks(row: FocusSession, links: List<FocusPlanLink>): FocusSession {
        db.plans().deleteLinks(row.id)
        db.plans().saveLinks(links)
        return row.withLinks(links)
    }

    private suspend fun saveScored(row: FocusSession): FocusSession {
        val scored = row.copy(efficiencyFactor = ActionScoreEngine.efficiency(row))
        db.focusSessions().save(listOf(scored))
        db.recalculate(scored.dateKey)
        return scored
    }

    private suspend fun publish(saved: FocusSession) {
        pending.remove(saved.id)?.cancel()
        changed(saved.dateKey)
        if (saved.extractionStatus != ExtractionStatus.PENDING) return
        val input = db.withTransaction { db.plans().inputFor(saved) }
        val job = analyses.launch(start = CoroutineStart.LAZY) {
            try {
                val result = ai.analyzeOnline(input).sanitize(input)
                ensureActive()
                mutex.withLock {
                    val updated = db.withTransaction {
                        val current = currentPending(saved) ?: return@withTransaction false
                        val row = current.copy(updatedAt = nextUpdate(current), extractionStatus = ExtractionStatus.DONE)
                        if (db.plans().inputFor(current) != input) db.focusSessions().save(listOf(row))
                        else applyAnalysis(row, result, DifficultySource.AI_ONLINE)
                        true
                    }
                    if (updated) changed(saved.dateKey)
                }
            } catch (e: CancellationException) {
                // Import may already hold the gate while joining us. Never wait on it in cleanup.
                withContext(NonCancellable) {
                    db.withTransaction { currentPending(saved)?.let {
                        db.focusSessions().save(listOf(it.copy(extractionStatus = ExtractionStatus.DONE)))
                    } }
                }
                throw e
            } catch (_: Exception) {
                ensureActive()
                mutex.withLock {
                    val updated = db.withTransaction {
                        val current = currentPending(saved) ?: return@withTransaction false
                        val status = if (db.plans().inputFor(current) == input) ExtractionStatus.FAILED else ExtractionStatus.DONE
                        db.focusSessions().save(listOf(current.copy(extractionStatus = status, updatedAt = nextUpdate(current))))
                        true
                    }
                    if (updated) onDataChanged()
                }
            }
        }
        pending[saved.id] = job
        job.invokeOnCompletion { pending.remove(saved.id, job) }
        job.start()
    }

    private suspend fun currentPending(saved: FocusSession) = db.focusSessions().find(saved.id)?.takeIf {
        it.revision == saved.revision && it.extractionStatus == ExtractionStatus.PENDING &&
            it.planMatchLocked == saved.planMatchLocked && it.planItemId == saved.planItemId
    }

    suspend fun bindPlanItem(sessionId: String, planItemId: String?) = mutex.withLock {
        val row = db.withTransaction {
            val old = requireNotNull(db.focusSessions().find(sessionId))
            require(planItemId == null || db.plans().item(planItemId) != null) { "计划项已删除" }
            val link = planItemId?.let { FocusPlanLink(sessionId, it, old.actualSeconds) }
            val updated = replaceLinks(old, listOfNotNull(link)).copy(planMatchLocked = true,
                revision = old.revision + 1, updatedAt = nextUpdate(old),
                extractionStatus = if (old.extractionStatus == ExtractionStatus.PENDING) ExtractionStatus.DONE else old.extractionStatus)
            db.focusSessions().save(listOf(updated))
            db.doneRecords().rebind(sessionId, planItemId, updated.updatedAt)
            updated
        }
        pending.remove(sessionId)?.cancel()
        if (rating.value?.id == sessionId) rating.value = row
        changed(row.dateKey)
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
        pending.remove(sessionId)?.cancel()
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
                db.plans().deleteLinks(id)
                dao.delete(id)
            } else dao.rate(id, state, ActionScoreEngine.efficiency(row.copy(flowState = state)), nextUpdate(row))
            db.recalculate(row.dateKey)
            row.dateKey
        }
        if (state == null) pending.remove(id)?.cancel()
        if (rating.value?.id == id) rating.value = null
        if (day != null) changed(day)
    }

    private fun changed(day: String) {
        summaries.schedule(day)
        onDataChanged()
    }
}
