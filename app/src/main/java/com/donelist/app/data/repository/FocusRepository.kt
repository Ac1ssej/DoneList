package com.donelist.app.data.repository

import androidx.room.withTransaction
import com.donelist.app.data.local.DoneListDatabase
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class FocusRepository(
    private val db: DoneListDatabase,
    private val store: ActiveFocusStore,
    private val mutex: Mutex,
    private val summaries: RealtimeSummaryCoordinator,
    private val clock: () -> FocusTime,
    private val onTimer: (ActiveFocus?, Boolean) -> Unit,
    private val onReminder: suspend (Phase) -> Unit,
    private val onDataChanged: () -> Unit
) {
    val active = store.data
    val rating = MutableStateFlow<FocusSession?>(null)
    val offerBreak = MutableStateFlow(false)

    suspend fun start(
        mode: FocusMode, minutes: Int, tag: String, phase: Phase = Phase.FOCUS,
        breakAfterFocus: Boolean = mode == FocusMode.POMODORO
    ) = mutex.withLock {
        if (store.current() != null) return@withLock
        // The v1 screen still offers a Pomodoro preset. Persist only the two v2 modes.
        val normalized = if (mode == FocusMode.POMODORO) FocusMode.COUNTDOWN else mode
        require(phase == Phase.FOCUS || normalized == FocusMode.COUNTDOWN && offerBreak.value)
        val planned = if (mode == FocusMode.STOPWATCH) 0 else minutes.also { require(it in 1..240) } * 60
        val resets = if (phase == Phase.BREAK) 0 else store.pendingResets()
        val now = clock()
        val timer = ActiveFocus(UUID.randomUUID().toString(), phase, normalized, tag.trim(), planned,
            0, now.elapsed, now.wall, now.boot, true, 0, resets, now.wall,
            breakAfterFocus = normalized == FocusMode.COUNTDOWN && (phase == Phase.BREAK || breakAfterFocus))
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
                        val scored = row.copy(efficiencyFactor = ActionScoreEngine.efficiency(row))
                        val inserted = db.withTransaction {
                            val added = db.focusSessions().insertOnce(scored) != -1L
                            if (added) db.recalculate(row.dateKey)
                            added
                        }
                        scored.takeIf { inserted }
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
        db.withTransaction {
            db.focusSessions().save(listOf(row))
            db.recalculate(row.dateKey)
        }
        changed(row.dateKey)
        row
    }

    suspend fun rate(id: String, state: FlowState) = edit(id, state)
    suspend fun delete(id: String) = edit(id, null)

    private suspend fun edit(id: String, state: FlowState?) = mutex.withLock {
        val day = db.withTransaction {
            val dao = db.focusSessions()
            val row = dao.find(id) ?: return@withTransaction null
            if (state == null) dao.delete(id)
            else dao.rate(id, state, ActionScoreEngine.efficiency(row.copy(flowState = state)),
                maxOf(clock().wall, row.updatedAt + 1))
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
