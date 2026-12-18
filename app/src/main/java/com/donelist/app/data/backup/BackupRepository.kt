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
        coordinator.mutex.withLock { snapshot() }
    }

    private suspend fun snapshot(): String {
        val preferences = prefs.current().copy(aiApiKey = "")
        val data = db.withTransaction {
            BackupData(db.habits().all(), db.doneRecords().all(), db.focusSessions().all(),
                db.dailySummaries().all(), db.shieldLogs().all(), preferences)
        }
        return backupJson.encodeToString(
            Backup(BACKUP_SCHEMA_VERSION, APP_PACKAGE, appVersionName, clock.millis(), data)
        )
    }

    /** Returns true when the endpoint changed and the user must re-enter the API key. */
    suspend fun importJson(text: String, mode: ImportMode): Boolean = withContext(Dispatchers.IO) {
        coordinator.mutex.withLock {
            check(!coordinator.focusActive()) { "请先结束或重置当前专注后再导入" }
            coordinator.cancelPendingTasks()
            val merging = mode == ImportMode.MERGE_BY_UUID
            val localIds = if (merging) db.habits().all().mapTo(mutableSetOf()) { it.id } else emptySet()
            val data = BackupValidator.parse(text, localIds).data
            synchronized(this@BackupRepository) { scheduled?.cancel() }
            var stamp = clock.millis()
            while (File(directory, "pre_import_$stamp.json").exists()) stamp++
            writeSnapshot("pre_import_$stamp.json", 3)
            db.withTransaction { applyData(data, merging) }
            withContext(NonCancellable) {
                prefs.restore(data.preferences).also {
                    scheduleAutoBackup()
                    onImported()
                }
            }
        }
    }

    private suspend fun applyData(data: BackupData, merging: Boolean) = with(db) {
        val oldLogs = if (merging) shieldLogs().all() else emptyList()
        shieldLogs().clear()
        if (!merging) {
            dailySummaries().clear()
            focusSessions().clear()
            doneRecords().clear()
            habits().clear()
        }
        val localHabits = habits().all().associateBy { it.id }
        val localRecords = doneRecords().all().associateBy { it.id }
        val localFocus = focusSessions().all().associateBy { it.id }
        val localSummaries = dailySummaries().all().associateBy { it.dateKey }
        habits().save(data.habits.filter { it.updatedAt > (localHabits[it.id]?.updatedAt ?: -1) })
        doneRecords().save(data.doneRecords.filter { it.updatedAt > (localRecords[it.id]?.updatedAt ?: -1) })
        focusSessions().save(data.focusSessions.filter { it.updatedAt > (localFocus[it.id]?.updatedAt ?: -1) })
        dailySummaries().save(data.dailySummaries.filter { incoming ->
            val local = localSummaries[incoming.dateKey] ?: return@filter true
            if (local.isUserLocked != incoming.isUserLocked) incoming.isUserLocked
            else incoming.updatedAt > local.updatedAt
        })

        val records = doneRecords().all().groupBy { it.dateKey }
        val sessions = focusSessions().all().groupBy { it.dateKey }
        val summaries = dailySummaries().all().associateBy { it.dateKey }
        val active = mutableSetOf<LocalDate>()
        for (day in summaries.keys + records.keys + sessions.keys) {
            val tasks = records[day].orEmpty()
            val focus = sessions[day].orEmpty()
            val stats = ActionScoreEngine.calculate(tasks, focus)
            // Preserve the winning text's timestamp so re-import cannot change conflict resolution.
            val updatedAt = summaries[day]?.updatedAt ?: maxOf(
                tasks.maxOfOrNull { it.updatedAt } ?: 0L, focus.maxOfOrNull { it.updatedAt } ?: 0L
            )
            if (day !in summaries) dailySummaries().save(listOf(DailySummary(day, updatedAt = updatedAt)))
            dailySummaries().updateStats(day, ActionScoreConfig.SCORE_RULES_VERSION, stats.actionScore,
                stats.taskRawTotal, stats.focusTotalSeconds, stats.focusEfficiency, stats.focusBaseScore,
                tasks.size, updatedAt)
            if (StreakEngine.isActive(tasks.size, stats.focusTotalSeconds)) active += LocalDate.parse(day)
        }
        val previous = (data.streakShieldLogs + oldLogs).associateBy { it.dateKey }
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
            writeSnapshot("auto_$day.json", 7)
            prefs.update { it.copy(lastAutoBackupDate = day) }
        }
    }

    private suspend fun writeSnapshot(name: String, keep: Int) {
        directory.mkdirs()
        val temp = File(directory, "$name.tmp")
        val target = File(directory, name)
        try {
            val json = snapshot()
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
