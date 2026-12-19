package com.donelist.app.data.backup

import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.entity.*
import com.donelist.app.data.local.prefs.UserPreferencesStore
import com.donelist.app.domain.engine.ActionScoreConfig
import com.donelist.app.domain.engine.ActionScoreEngine
import com.donelist.app.domain.engine.StreakEngine
import androidx.room.withTransaction
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*
import java.time.Clock
import java.time.LocalDate
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString

class BackupImportCoordinator(
    val focusActive: suspend () -> Boolean,
    val cancelPendingTasks: suspend () -> Unit = {}
) {
    internal val mutex = Mutex()
}

class BackupRepository(
    private val db: DoneListDatabase,
    private val prefs: UserPreferencesStore,
    filesDir: File,
    private val scope: CoroutineScope,
    private val coordinator: BackupImportCoordinator,
    private val appVersionName: String,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val onImported: () -> Unit = {}
) {
    private val directory = File(filesDir, "auto_backups")
    private var scheduled: Job? = null
    val snapshotRevision = MutableStateFlow(0)

    suspend fun exportJson(): String = withContext(Dispatchers.IO) {
        coordinator.mutex.withLock { encode(readData()) }
    }

    private suspend fun readData(): BackupData {
        val preferences = prefs.current().copy(aiApiKey = "")
        return db.withTransaction {
            BackupData(db.habits().all(), db.doneRecords().all(), db.focusSessions().all(),
                db.dailySummaries().all(), db.shieldLogs().all(), preferences,
                db.landmarks().all(), db.tags().all(), db.plans().all(), db.plans().items())
        }
    }

    private fun encode(data: BackupData) = backupJson.encodeToString(
        Backup(BACKUP_SCHEMA_VERSION, APP_PACKAGE, appVersionName, clock.millis(), data)
    )

    /** Returns true when the endpoint changed and the user must re-enter the API key. */
    suspend fun importJson(text: String, mode: ImportMode): Boolean = withContext(Dispatchers.IO) {
        coordinator.mutex.withLock {
            check(!coordinator.focusActive()) { "请先结束或重置当前专注后再导入" }
            coordinator.cancelPendingTasks()
            val merging = mode == ImportMode.MERGE_BY_UUID
            val before = readData()
            val local = before.takeIf { merging }
            val records = local?.doneRecords.orEmpty().associateBy { it.id }
            val sessions = local?.focusSessions.orEmpty().associateBy { it.id }
            val data = BackupValidator.parse(text, local?.habits.orEmpty().associate { it.id to it.name },
                sessions, records, local?.unlockedLandmarks.orEmpty().map { it.nodeId }.toSet()).data
            synchronized(this@BackupRepository) { scheduled?.cancel() }
            var stamp = clock.millis()
            while (File(directory, "pre_import_$stamp.json").exists()) stamp++
            writeSnapshot("pre_import_$stamp.json", 3, encode(before))
            db.withTransaction { applyData(data, local, records, sessions) }
            withContext(NonCancellable) {
                prefs.restore(data.preferences).also {
                    scheduleAutoBackup()
                    onImported()
                }
            }
        }
    }

    private fun <T> mergePlans(
        rows: List<T>, remap: MutableMap<String, String>, key: (T) -> Pair<String, String>,
        id: (T) -> String, time: (T) -> Long
    ): List<T> {
        require(rows.distinctBy { id(it) to key(it) }.size == rows.distinctBy(id).size) {
            "同一 ID 对应多个蓝图条目"
        }
        return rows.groupBy(key).values.map { group ->
            val winner = group.maxWith(compareBy(time, id))
            group.forEach { remap[id(it)] = id(winner) }
            winner
        }
    }

    private suspend fun applyData(
        data: BackupData, local: BackupData?,
        localRecords: Map<String, DoneRecord>, localFocus: Map<String, FocusSession>
    ) = with(db) {
        val planIds = mutableMapOf<String, String>()
        val itemIds = mutableMapOf<String, String>()
        val tracks = mergePlans(local?.weeklyPlans.orEmpty() + data.weeklyPlans, planIds,
            { it.sourceKey to it.weekStart }, WeeklyPlan::id, WeeklyPlan::updatedAt)
        val items = mergePlans((local?.planItems.orEmpty() + data.planItems).map {
            it.copy(planId = planIds.getValue(it.planId))
        }, itemIds, { it.planId to it.code }, PlanItem::id, PlanItem::updatedAt)
        // Compute both maps before changing any row. Room rolls back the entire replacement on failure.
        plans().clearItems()
        plans().clearPlans()
        plans().save(tracks)
        plans().saveItems(items)
        shieldLogs().clear()
        if (local == null) {
            dailySummaries().clear()
            focusSessions().clear()
            doneRecords().clear()
            habits().clear()
            landmarks().clear()
            tags().clear()
        }
        val localHabits = local?.habits.orEmpty().associateBy { it.id }
        habits().save(data.habits.filter { it.updatedAt > (localHabits[it.id]?.updatedAt ?: -1) })
        val changed = mutableSetOf<String>()
        val newRecords = data.doneRecords.filter { it.updatedAt > (localRecords[it.id]?.updatedAt ?: -1) }
        val newFocus = data.focusSessions.filter { it.updatedAt > (localFocus[it.id]?.updatedAt ?: -1) }
        for (row in newRecords) {
            val old = localRecords[row.id]
            if (old != null && old.dateKey == row.dateKey && old.sourceFocusId == row.sourceFocusId &&
                old.habitId == row.habitId && old.recordMode == row.recordMode && old.quantity == row.quantity &&
                old.difficultyScore == row.difficultyScore && old.referenceQuantitySnapshot == row.referenceQuantitySnapshot &&
                old.milestoneLevel == row.milestoneLevel) continue
            changed += row.dateKey
            localRecords[row.id]?.let { changed += it.dateKey }
        }
        for (row in newFocus) {
            val old = localFocus[row.id]
            if (old != null && old.dateKey == row.dateKey && old.actualSeconds == row.actualSeconds &&
                ActionScoreEngine.efficiency(old) == ActionScoreEngine.efficiency(row)) continue
            changed += row.dateKey
            localFocus[row.id]?.let { changed += it.dateKey }
        }
        val records = localRecords + newRecords.associateBy { it.id }
        val focus = localFocus + newFocus.associateBy { it.id }
        doneRecords().save(records.values.map { row ->
            row.copy(planItemId = row.planItemId?.let(itemIds::getValue))
        }.filter { it != localRecords[it.id] })
        focusSessions().save(focus.values.map { row ->
            row.copy(planItemId = row.planItemId?.let(itemIds::getValue))
        }.filter { it != localFocus[it.id] })
        focusSessions().settlePending()

        val nodes = local?.unlockedLandmarks.orEmpty().associateBy { it.nodeId }.toMutableMap()
        for (row in data.unlockedLandmarks) {
            val old = nodes[row.nodeId]
            if (old == null || row.unlockedAt < old.unlockedAt) nodes[row.nodeId] = row
        }
        if (local != null) nodes.putIfAbsent("camp_start", UnlockedLandmark("camp_start", clock.millis(), 0, 0, 0))
        landmarks().save(nodes.values.toList())
        val hidden = local?.hiddenTags.orEmpty().associateBy { it.tag }
        tags().save(data.hiddenTags.map { it.copy(tag = it.tag.trim()) }
            .filter { it.hiddenAt > (hidden[it.tag]?.hiddenAt ?: -1) })

        // Resolve text conflicts independently of statistics, including on unchanged v1 days.
        val summaries = local?.dailySummaries.orEmpty().associateBy { it.dateKey }.toMutableMap()
        val winners = data.dailySummaries.mapNotNull { incoming ->
            val old = summaries[incoming.dateKey] ?: return@mapNotNull incoming
            val wins = if (old.isUserLocked != incoming.isUserLocked) incoming.isUserLocked
                else incoming.updatedAt > old.updatedAt
            if (!wins) return@mapNotNull null
            old.copy(summaryText = incoming.summaryText, summarySource = incoming.summarySource,
                isUserLocked = incoming.isUserLocked, pendingAiSuggestion = incoming.pendingAiSuggestion,
                lastRecordFingerprint = incoming.lastRecordFingerprint, updatedAt = incoming.updatedAt)
        }
        dailySummaries().save(winners)
        winners.forEach { summaries[it.dateKey] = it }

        restoreStatsAndShields(summaries, changed.takeIf { local != null },
            data.streakShieldLogs + local?.streakShieldLogs.orEmpty())
    }

    private suspend fun restoreStatsAndShields(
        summaries: Map<String, DailySummary>, changed: Set<String>?, logs: List<StreakShieldLog>
    ) = with(db) {
        val records = doneRecords().all().groupBy { it.dateKey }
        val sessions = focusSessions().all().groupBy { it.dateKey }
        val active = mutableSetOf<LocalDate>()
        for (day in summaries.keys + records.keys + sessions.keys) {
            val tasks = records[day].orEmpty()
            val focus = sessions[day].orEmpty()
            val seconds = focus.sumOf { it.actualSeconds.toLong() }
            if (StreakEngine.isActive(tasks.size, seconds)) active += LocalDate.parse(day)
            val old = summaries[day]
            if (changed != null) {
                if (day !in changed) continue
            } else if (old?.doneCount == tasks.size && old.focusTotalSeconds == seconds) continue
            val stats = ActionScoreEngine.calculate(tasks, focus)
            // Keep the winning text timestamp stable across repeated imports.
            val updatedAt = old?.updatedAt ?: maxOf(
                tasks.maxOfOrNull { it.updatedAt } ?: 0L, focus.maxOfOrNull { it.updatedAt } ?: 0L
            )
            if (old == null) dailySummaries().ensure(DailySummary(day, updatedAt = updatedAt))
            dailySummaries().updateStats(day, ActionScoreConfig.SCORE_RULES_VERSION, stats.actionScore,
                stats.taskRawTotal, stats.focusTotalSeconds, stats.focusEfficiency, stats.focusBaseScore,
                tasks.size, updatedAt)
        }
        val previous = logs.associateBy { it.dateKey }
        val streak = StreakEngine.calculate(active, LocalDate.now(clock))
        shieldLogs().save(streak.protectedDates.map {
            val key = it.toString()
            StreakShieldLog(key, createdAt = previous[key]?.createdAt ?: clock.millis())
        })
    }

    suspend fun snapshots(): List<File> = withContext(Dispatchers.IO) {
        val files = directory.listFiles().orEmpty().filter { it.isFile && it.extension == "json" }
            .sortedByDescending { it.name }
        files.filter { it.name.startsWith("auto_") }.take(7) +
            files.filter { it.name.startsWith("pre_import_") }.take(3)
    }

    @Synchronized
    fun scheduleAutoBackup() {
        scheduled?.cancel()
        scheduled = scope.launch {
            delay(5_000)
            try {
                saveAutoBackup()
            } catch (_: IOException) {
                // Retain the previous verified snapshot and date on storage failure.
            } catch (_: IllegalArgumentException) {
                // Never replace a valid snapshot with invalid data.
            }
        }
    }

    internal suspend fun saveAutoBackup() = withContext(Dispatchers.IO) {
        coordinator.mutex.withLock {
            val day = LocalDate.now(clock).toString()
            writeSnapshot("auto_$day.json", 7, encode(readData()))
            prefs.update { it.copy(lastAutoBackupDate = day) }
        }
    }

    private suspend fun writeSnapshot(name: String, keep: Int, json: String) {
        directory.mkdirs()
        val temp = File(directory, "$name.tmp")
        val target = File(directory, name)
        try {
            temp.outputStream().use {
                it.write(json.toByteArray())
                it.fd.sync()
            }
            BackupValidator.parse(temp.readText())
            currentCoroutineContext().ensureActive()
            Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
        val pattern = if (name.startsWith("auto_")) Regex("""auto_\d{4}-\d{2}-\d{2}\.json""")
            else Regex("""pre_import_\d+\.json""")
        directory.listFiles().orEmpty().filter { it != target && pattern.matches(it.name) }
            .sortedByDescending { it.name }.drop(keep - 1).forEach { it.delete() }
        snapshotRevision.update { it + 1 }
    }
}
