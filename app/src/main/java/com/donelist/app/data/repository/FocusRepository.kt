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
    private val onDataChanged: () -> Unit,
    private val cutoffHour: suspend () -> Int = { 0 }
) {
    private val analyses = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
    private val pending = ConcurrentHashMap<String, Job>()
    val active = store.data
    val rating = MutableStateFlow<FocusSession?>(null)
    private var lastBreakAfterFocus = false
    val offerBreak = MutableStateFlow(false)

    init {
        // Acquire the import gate before any new analysis can start on this process.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            mutex.withLock { db.focusSessions().settlePending() }
        }
    }

    suspend fun start(
        mode: FocusMode, minutes: Int, tag: String, phase: Phase = Phase.FOCUS,
        breakAfterFocus: Boolean = false, planItemId: String?, planMatchLocked: Boolean = false
    ) = start(mode, minutes, tag, phase, breakAfterFocus, listOfNotNull(planItemId), planMatchLocked)

    suspend fun start(
        mode: FocusMode, minutes: Int, tag: String, phase: Phase = Phase.FOCUS,
        breakAfterFocus: Boolean = false, planItemIds: List<String> = emptyList(), planMatchLocked: Boolean = false
    ) = mutex.withLock {
        if (store.current() != null) return@withLock
        require(phase == Phase.FOCUS || mode == FocusMode.COUNTDOWN && offerBreak.value)
        val ids = if (phase == Phase.FOCUS) planItemIds.distinct() else emptyList()
        require(validSelection(ids)) { "最多选择 5 个未归档的计划项" }
        val planned = if (mode == FocusMode.STOPWATCH) 0 else minutes.also { require(it in 1..240) } * 60
        val resets = if (phase == Phase.BREAK) 0 else store.pendingResets()
        val now = clock()
        val timer = ActiveFocus(UUID.randomUUID().toString(), phase, mode, tag.trim(), planned,
            0, now.elapsed, now.wall, now.boot, true, 0, resets, now.wall,
            planItemIds = ids, currentSegmentItemId = ids.firstOrNull(),
            currentSegmentStartElapsedSec = 0, switchedInSession = false,
            planItemId = ids.firstOrNull(), planMatchLocked = phase == Phase.FOCUS && (ids.isNotEmpty() || planMatchLocked),
            breakAfterFocus = mode == FocusMode.COUNTDOWN && (phase == Phase.BREAK || breakAfterFocus))
        store.save(timer)
        offerBreak.value = false
        if (phase == Phase.FOCUS) rating.value = null
        onTimer(timer, true)
    }

    private suspend fun validSelection(ids: List<String>) =
        ids.size <= 5 && ids.all { db.plans().item(it)?.isArchived == false }

    private suspend fun extending(id: String) =
        store.current()?.let { it.extendingExisting && it.sessionId == id } == true

    suspend fun switchCheckpoint(nextPlanItemId: String, markPreviousDone: Boolean = false): Boolean = mutex.withLock {
        val timer = store.current()?.takeIf { it.phase == Phase.FOCUS } ?: return@withLock false
        val now = clock()
        val elapsed = (timer.elapsedMs(now) / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (timer.plannedSeconds > 0 && elapsed >= timer.plannedSeconds) {
            complete(timer, now, timer.plannedSeconds, due = true)
            return@withLock false
        }
        val previous = timer.currentSegmentItemId
        if (previous == nextPlanItemId || db.plans().item(nextPlanItemId)?.isArchived != false) return@withLock false
        val ids = (timer.planItemIds + nextPlanItemId).distinct()
        if (ids.size > 5) return@withLock false
        store.save(timer.copy(planItemIds = ids, currentSegmentItemId = nextPlanItemId,
            currentSegmentStartElapsedSec = elapsed, checkpoints = timer.closeSegment(elapsed),
            switchedInSession = true, planMatchLocked = true))
        if (markPreviousDone && previous != null) {
            try {
                if (db.plans().markDone(previous, now.wall) > 0) onDataChanged()
            } catch (e: android.database.SQLException) {
                android.util.Log.w("FocusRepository", "已切换任务，上一项未能标记完成", e)
            }
        }
        true
    }

    private fun ActiveFocus.closeSegment(elapsed: Int): List<FocusCheckpoint> {
        val id = currentSegmentItemId ?: return checkpoints
        val delta = elapsed - currentSegmentStartElapsedSec
        if (delta <= 0) return checkpoints
        val previous = checkpoints.firstOrNull { it.planItemId == id }?.seconds ?: 0
        return checkpoints.filterNot { it.planItemId == id } + FocusCheckpoint(id, previous + delta)
    }

    suspend fun extendSession(sessionId: String, extraMinutes: Int): Boolean = mutex.withLock {
        if (extraMinutes !in 1..120 || store.current() != null) return@withLock false
        val timer = db.withTransaction {
            val row = db.focusSessions().find(sessionId) ?: return@withTransaction null
            if (row.source != FocusSource.TIMER || row.mode != FocusMode.COUNTDOWN ||
                row.actualSeconds > 28800 - extraMinutes * 60) return@withTransaction null
            val links = db.plans().linksForSession(sessionId)
            val now = clock()
            if (row.extractionStatus == ExtractionStatus.PENDING)
                db.focusSessions().save(listOf(row.copy(extractionStatus = ExtractionStatus.DONE)))
            ActiveFocus(row.id, Phase.FOCUS, row.mode, row.tag, row.actualSeconds + extraMinutes * 60,
                row.actualSeconds, now.elapsed, now.wall, now.boot, true, row.pauseCount, row.resetCount, row.startedAt,
                breakAfterFocus = lastBreakAfterFocus, planItemId = row.planItemId, planMatchLocked = row.planMatchLocked,
                planItemIds = links.map { it.planItemId }, currentSegmentItemId = links.firstOrNull()?.planItemId,
                currentSegmentStartElapsedSec = row.actualSeconds, extendingExisting = true,
                baseActualSeconds = row.actualSeconds, baseRevision = row.revision, baseLinks = links)
        } ?: return@withLock false
        pending.remove(sessionId)?.cancel()
        store.save(timer)
        rating.value = null
        offerBreak.value = false
        onTimer(timer, true)
        true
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
            timer.extendingExisting && action == Action.RECOVER && !timer.matchesBase(db.focusSessions().find(timer.sessionId)) -> {
                store.save(null)
                onTimer(null, false)
            }
            due || action == Action.FINISH -> {
                if (!due && (seconds < 60 || timer.phase == Phase.BREAK || seconds <= timer.baseActualSeconds)) return@withLock
                complete(timer, now, if (due) timer.plannedSeconds else seconds, due)
            }
            action == Action.RESET -> {
                store.save(null, if (timer.phase == Phase.BREAK || timer.extendingExisting) 0 else timer.resetCount + 1)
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

    private fun ActiveFocus.matchesBase(row: FocusSession?) =
        row != null && row.revision == baseRevision && row.actualSeconds == baseActualSeconds

    private suspend fun complete(timer: ActiveFocus, now: FocusTime, seconds: Int, due: Boolean) = withContext(NonCancellable) {
        val end = (if (due) timer.expectedEndWallMs else now.wall).coerceAtLeast(timer.startedAtWallMs)
        val day = LogicalDay.of(Instant.ofEpochMilli(end), cutoffHour()).toString()
        var previousDay: String? = null
        val completed = if (timer.phase == Phase.BREAK) null else db.withTransaction {
            // A crash between Room commit and DataStore cleanup must never add the same seconds twice.
            val original = db.focusSessions().find(timer.sessionId)
            val row = if (timer.extendingExisting) {
                if (original == null || !timer.matchesBase(original)) return@withTransaction null
                if (original.dateKey != day) previousDay = original.dateKey
                original.revised().copy(dateKey = day, endedAt = end, actualSeconds = seconds,
                    plannedSeconds = maxOf(timer.plannedSeconds, seconds), pauseCount = timer.pauseCount)
            } else {
                if (original != null) return@withTransaction null
                FocusSession(timer.sessionId, day, timer.mode, timer.tag, timer.plannedSeconds, seconds,
                    timer.pauseCount, timer.resetCount, startedAt = timer.startedAtWallMs, endedAt = end, updatedAt = now.wall)
            }
            val links = settleLinks(timer, seconds)
            val locked = timer.planMatchLocked && (links.isNotEmpty() || timer.planItemIds.isEmpty())
            val linked = row.withLinks(links).copy(planMatchLocked = locked)
            val scored = linked.copy(efficiencyFactor = ActionScoreEngine.efficiency(linked))
            if (timer.extendingExisting) {
                db.focusSessions().save(listOf(scored))
                db.plans().deleteLinks(row.id)
            } else if (db.focusSessions().insertOnce(scored) == -1L) return@withTransaction null
            db.plans().saveLinks(links)
            previousDay?.let {
                db.doneRecords().moveChildren(row.id, day)
                db.recalculate(it)
            }
            db.recalculate(day)
            scored
        }
        store.save(null)
        onTimer(null, false)
        if (completed != null) {
            rating.value = completed
            lastBreakAfterFocus = timer.breakAfterFocus
            offerBreak.value = timer.breakAfterFocus
            previousDay?.let { summaries.schedule(it) }
            changed(day)
        }
        if (due && (timer.phase == Phase.BREAK || completed != null)) onReminder(timer.phase)
    }

    private suspend fun settleLinks(timer: ActiveFocus, seconds: Int): List<FocusPlanLink> {
        val items = timer.planItemIds.mapNotNull { db.plans().item(it) }
        if (items.isEmpty()) return emptyList()
        val ids = items.map { it.id }
        val base = timer.baseLinks.filter { it.planItemId in ids }
        val byId = base.associateBy { it.planItemId }
        val added = seconds - timer.baseActualSeconds
        val weights = ids.map { byId[it]?.allocatedSeconds?.toDouble() ?: 0.0 }
        val baseline = if (base.size == timer.baseLinks.size) ids.map { byId[it]?.allocatedSeconds ?: 0 }
            else AllocationEngine.distribute(timer.baseActualSeconds, weights)
        val delta = if (timer.extendingExisting && !timer.switchedInSession) {
            val shares = AllocationEngine.distribute(added, weights)
            ids.mapIndexed { i, id -> AllocationEngine.Allocation(id, shares[i], AllocationSource.WEIGHTED) }
        } else {
            // The default first selection becomes timing evidence only after a switch.
            val checkpoints = if (!timer.switchedInSession && ids.size > 1) emptyList() else timer.closeSegment(seconds)
            AllocationEngine.settleTimer(added, ids, checkpoints, timer.switchedInSession,
                items.associateBy { it.id }, ids.associateWith { db.plans().seconds(it) })
        }
        // If every original link disappeared, the newly selected items also absorb the unbound baseline.
        val unbound = if (base.isEmpty() && timer.baseActualSeconds > 0)
            AllocationEngine.distribute(timer.baseActualSeconds, delta.map { it.allocatedSeconds.toDouble() }) else null
        return delta.mapIndexed { i, part ->
            val old = byId[part.planItemId]
            FocusPlanLink(timer.sessionId, part.planItemId, (unbound?.get(i) ?: baseline[i]) + part.allocatedSeconds,
                old?.matchedSubstepsJson ?: "[]", maxOf(old?.allocationSource ?: AllocationSource.WEIGHTED, part.allocationSource), i)
        }
    }

    private suspend fun weightedLinks(row: FocusSession, ids: List<String>): List<FocusPlanLink> {
        val items = ids.map { requireNotNull(db.plans().item(it)) }
        val seconds = AllocationEngine.weightedByRemaining(row.actualSeconds, items, ids.associateWith { db.plans().seconds(it) })
        return ids.mapIndexed { i, id -> FocusPlanLink(row.id, id, seconds[i], sortOrder = i) }
    }

    suspend fun addManualSession(
        endDate: LocalDate, startTime: LocalTime, endTime: LocalTime, tag: String, reflection: String = "",
        planItemId: String?, planMatchLocked: Boolean = false
    ) = addManualSession(endDate, startTime, endTime, tag, reflection, listOfNotNull(planItemId), planMatchLocked)

    suspend fun addManualSession(
        endDate: LocalDate, startTime: LocalTime, endTime: LocalTime, tag: String, reflection: String = "",
        planItemIds: List<String> = emptyList(), planMatchLocked: Boolean = false
    ): FocusSession = mutex.withLock {
        val now = clock().wall
        val zone = ZoneId.systemDefault()
        val cutoff = cutoffHour()
        require(endDate <= LogicalDay.of(Instant.ofEpochMilli(now), cutoff, zone))
        val (from, to) = LogicalDay.resolveManualWindow(endDate, startTime, endTime, cutoff, zone)
        val start = from.toInstant().toEpochMilli()
        val end = to.toInstant().toEpochMilli()
        val ids = planItemIds.distinct()
        require(start >= 0 && end <= now && end - start in 60_000L..28_800_000L)
        val seconds = ((end - start) / 1000).toInt()
        val row = FocusSession(dateKey = LogicalDay.of(to.toInstant(), cutoff, zone).toString(), mode = FocusMode.COUNTDOWN,
            tag = tag.trim(), plannedSeconds = seconds, actualSeconds = seconds,
            startedAt = start, endedAt = end, updatedAt = now, source = FocusSource.MANUAL,
            reflection = reflection, planItemId = ids.firstOrNull(), planMatchLocked = ids.isNotEmpty() || planMatchLocked)
        val online = reflection.isNotBlank() && ai.onlineEnabled()
        val saved = db.withTransaction {
            require(validSelection(ids)) { "最多选择 5 个未归档的计划项" }
            db.plans().saveLinks(weightedLinks(row, ids))
            initialAnalysis(row, online)
        }
        publish(saved)
        saved
    }

    suspend fun saveReflection(sessionId: String, reflection: String): Boolean = mutex.withLock {
        if (extending(sessionId)) return@withLock false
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

    private fun FocusSession.revised() = copy(revision = revision + 1, updatedAt = nextUpdate(this),
        extractionStatus = if (extractionStatus == ExtractionStatus.PENDING) ExtractionStatus.DONE else extractionStatus)

    private suspend fun initialAnalysis(row: FocusSession, online: Boolean): FocusSession {
        val status = when {
            row.reflection.isBlank() -> ExtractionStatus.NONE
            online -> ExtractionStatus.PENDING
            else -> ExtractionStatus.DONE
        }
        val result = if (status == ExtractionStatus.NONE) null
            else OfflineAiEngine.analyzeFocusReflection(db.plans().inputFor(row, includeProgress = true))
        return applyAnalysis(row.copy(extractionStatus = status), result, DifficultySource.AI_OFFLINE)
    }

    // Both passes read protected titles inside the same transaction that replaces machine output.
    private suspend fun applyAnalysis(
        row: FocusSession, result: FocusAnalysisResult?, source: DifficultySource
    ): FocusSession {
        val existing = db.plans().linksForSession(row.id)
        val bound = row.planMatchLocked || existing.size > 1 || existing.any { it.allocationSource >= AllocationSource.CHECKPOINT }
        val targets = if (bound) existing else listOfNotNull(result?.matchedPlanItemId?.let {
            FocusPlanLink(row.id, it, row.actualSeconds)
        })
        val weights = result?.itemAllocations.orEmpty()
        val shares = if (targets.isNotEmpty() && targets.all { it.allocationSource < AllocationSource.CHECKPOINT &&
                it.planItemId in weights }) AllocationEngine.distribute(row.actualSeconds, targets.map { weights.getValue(it.planItemId) })
            else null
        val links = targets.mapIndexed { i, link ->
            val steps = result?.matchedSubstepsByItem?.get(link.planItemId).orEmpty()
            link.copy(allocatedSeconds = shares?.get(i) ?: link.allocatedSeconds,
                allocationSource = if (shares == null) link.allocationSource else AllocationSource.AI,
                matchedSubstepsJson = Json.encodeToString(steps))
        }
        val linked = replaceLinks(row, links)
        val session = if (row.intensityLocked) linked else linked.copy(
            aiIntensity = result?.intensity ?: 1.0, aiIntensityReason = result?.intensityReason.orEmpty())
        val records = db.doneRecords()
        records.deleteUneditedExtractions(session.id)
        if (result != null) {
            val titles = records.editedTitles(session.id).mapTo(mutableSetOf(), ::normalizeTitle)
            val tasks = result.extractedTasks.mapNotNull { item ->
                if (!titles.add(normalizeTitle(item.title))) return@mapNotNull null
                val target = links.find { it.planItemId == item.planItemId } ?: links.firstOrNull()
                val task = DoneRecord(dateKey = session.dateKey, title = item.title, detailNote = item.detailNote,
                    recordMode = RecordMode.MILESTONE, milestoneLevel = item.milestoneLevel,
                    difficultyScore = item.difficulty, difficultySource = source, difficultyReason = item.reason,
                    completedAt = session.endedAt, updatedAt = session.updatedAt, tag = session.tag,
                    planItemId = target?.planItemId, matchedSubstepsJson = target?.matchedSubstepsJson ?: "[]",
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
                        val current = currentPending(saved, input) ?: return@withTransaction false
                        val row = current.copy(updatedAt = nextUpdate(current), extractionStatus = ExtractionStatus.DONE)
                        applyAnalysis(row, result, DifficultySource.AI_ONLINE)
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
                        val current = currentPending(saved, input) ?: return@withTransaction false
                        db.focusSessions().save(listOf(current.copy(extractionStatus = ExtractionStatus.FAILED,
                            updatedAt = nextUpdate(current))))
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

    private suspend fun currentPending(saved: FocusSession, input: FocusReflectionInput? = null): FocusSession? {
        val current = db.focusSessions().find(saved.id) ?: return null
        if (current.revision != saved.revision || current.extractionStatus != ExtractionStatus.PENDING) return null
        // Prompt equality includes the ordered binding set and each item's updatedAt version.
        if (input != null && (current.planMatchLocked != saved.planMatchLocked || current.planItemId != saved.planItemId ||
                db.plans().inputFor(current) != input)) {
            db.focusSessions().save(listOf(current.copy(extractionStatus = ExtractionStatus.DONE)))
            return null
        }
        return current
    }

    suspend fun bindPlanItem(sessionId: String, planItemId: String?) = bindPlanItems(sessionId, listOfNotNull(planItemId))

    suspend fun bindPlanItems(sessionId: String, planItemIds: List<String>): Boolean = mutex.withLock {
        if (extending(sessionId)) return@withLock false
        val ids = planItemIds.distinct()
        val row = db.withTransaction {
            val old = db.focusSessions().find(sessionId) ?: return@withTransaction null
            if (!validSelection(ids)) return@withTransaction null
            db.plans().deleteLinks(sessionId)
            val links = weightedLinks(old, ids)
            db.plans().saveLinks(links)
            val updated = old.revised().withLinks(links).copy(planMatchLocked = true)
            db.focusSessions().save(listOf(updated))
            db.doneRecords().rebind(sessionId, updated.planItemId, updated.updatedAt, ids)
            db.recalculateAfterLinkChange(updated.dateKey)
            updated
        } ?: return@withLock false
        bindingsChanged(row)
        true
    }

    suspend fun updateAllocations(sessionId: String, expectedRevision: Long, allocations: Map<String, Int>): Boolean =
        commitReflectionPrompt(sessionId, expectedRevision, allocations)

    suspend fun commitReflectionPrompt(
        sessionId: String, expectedRevision: Long, allocations: Map<String, Int>? = null,
        markDoneIds: List<String> = emptyList(), flowChoice: FlowState? = null, reflection: String? = null
    ): Boolean = mutex.withLock {
        if (extending(sessionId)) return@withLock false
        val online = !reflection.isNullOrBlank() && ai.onlineEnabled()
        val saved = try {
            db.withTransaction {
                val current = db.focusSessions().find(sessionId) ?: return@withTransaction null
                if (current.revision != expectedRevision) return@withTransaction null
                val links = db.plans().linksForSession(sessionId)
                if (allocations != null) {
                    if (allocations.keys != links.map { it.planItemId }.toSet() || allocations.values.any { it < 0 } ||
                        allocations.values.sumOf { it.toLong() } != current.actualSeconds.toLong()) return@withTransaction null
                    db.plans().saveLinks(links.map { it.copy(allocatedSeconds = allocations.getValue(it.planItemId),
                        allocationSource = AllocationSource.MANUAL) })
                }
                var row = current.revised()
                for (link in links) {
                    if (link.planItemId in markDoneIds) db.plans().markDone(link.planItemId, row.updatedAt)
                }
                if (flowChoice != null) {
                    val intensity = ActionScoreEngine.intensity(row.copy(flowState = flowChoice, intensityLocked = false,
                        extractionStatus = ExtractionStatus.NONE))
                    row = row.copy(flowState = flowChoice, aiIntensity = intensity,
                        aiIntensityReason = "手动调整", intensityLocked = true)
                }
                when {
                    reflection != null -> initialAnalysis(row.copy(reflection = reflection), online)
                    flowChoice != null -> saveScored(row)
                    else -> {
                        db.focusSessions().save(listOf(row))
                        db.recalculateAfterLinkChange(row.dateKey)
                        row
                    }
                }
            }
        } catch (e: android.database.SQLException) {
            android.util.Log.w("FocusRepository", "保存专注状态失败", e)
            return@withLock false
        } ?: return@withLock false
        if (rating.value?.id == saved.id) rating.value = saved
        publish(saved)
        true
    }

    private fun bindingsChanged(row: FocusSession) {
        pending.remove(row.id)?.cancel()
        if (rating.value?.id == row.id) rating.value = row
        changed(row.dateKey)
    }

    suspend fun retryAnalysis(sessionId: String): Boolean = mutex.withLock {
        if (extending(sessionId) || !ai.onlineEnabled()) return@withLock false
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
        if (extending(sessionId)) return@withLock false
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

    internal fun hasPendingWork() = pending.isNotEmpty()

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
        if (extending(id)) return@withLock false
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
        day != null
    }

    private fun changed(day: String) {
        summaries.schedule(day)
        onDataChanged()
    }
}
