package com.donelist.app.data.backup

import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.entity.*
import com.donelist.app.data.local.prefs.UserPreferencesStore
import com.donelist.app.data.repository.recalculate
import com.donelist.app.domain.engine.ActionScoreEngine
import com.donelist.app.domain.engine.StreakEngine
import com.donelist.app.domain.engine.LogicalDay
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
                db.landmarks().all(), db.tags().all(), db.plans().all(), db.plans().items(), db.plans().links())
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
                sessions, local?.unlockedLandmarks.orEmpty().map { it.nodeId }.toSet()).data
            synchronized(this@BackupRepository) { scheduled?.cancel() }
            writePreActionSnapshot("pre_import_", 3, before)
            db.withTransaction { applyData(data, local, records, sessions) }
            withContext(NonCancellable) {
                prefs.restore(data.preferences).also {
                    scheduleAutoBackup()
                    onImported()
                }
            }
        }
    }

    private fun mergeItems(
        local: List<PlanItem>, incoming: List<PlanItem>, planIds: Map<String, String>, itemIds: MutableMap<String, String>
    ): List<PlanItem> {
        val renamed = mutableSetOf<String>()
        val byId = (local + incoming).map { it.copy(planId = planIds.getValue(it.planId)) }
            .groupBy { it.id }.map { (id, rows) ->
                require(rows.all { it.planId == rows.first().planId }) { "同一任务 ID 对应多个轨道" }
                if (rows.any { it.code != rows.first().code }) renamed += id
                rows.maxWith(compareBy(PlanItem::updatedAt, PlanItem::code))
            }
        val localIds = local.map { it.id }.toSet()
        val incomingIds = incoming.map { it.id }.toSet()
        return byId.groupBy { it.planId to it.code }.values.map { group ->
            if (group.size > 1) {
                require(group.none { it.id in renamed } && group.count { it.id in localIds } == 1 &&
                    group.count { it.id in incomingIds } == 1) { "改号后与已有任务编号冲突" }
            }
            val winner = group.maxWith(compareBy(PlanItem::updatedAt, PlanItem::id))
            group.forEach { itemIds[it.id] = winner.id }
            winner
        }
    }

    internal fun remapLinks(links: List<FocusPlanLink>, itemIds: Map<String, String>): List<FocusPlanLink> =
        links.sortedWith(linkOrder).groupBy { itemIds.getValue(it.planItemId) }.map { (id, group) ->
            val first = group.first().copy(planItemId = id)
            if (group.size == 1) first else first.copy(
                allocatedSeconds = group.sumOf { it.allocatedSeconds.toLong() }.toInt(),
                matchedSubstepsJson = backupJson.encodeToString(group.mergedSteps()),
                allocationSource = group.maxOf { it.allocationSource })
        }

    private suspend fun applyData(
        data: BackupData, local: BackupData?,
        localRecords: Map<String, DoneRecord>, localFocus: Map<String, FocusSession>
    ) = with(db) {
        val planIds = mutableMapOf<String, String>()
        val itemIds = mutableMapOf<String, String>()
        val allPlans = local?.weeklyPlans.orEmpty() + data.weeklyPlans
        require(allPlans.groupBy { it.id }.values.all { rows ->
            rows.distinctBy { it.sourceKey to it.weekStart }.size == 1
        }) { "同一轨道 ID 对应多个来源或周次" }
        val tracks = allPlans.groupBy { it.sourceKey to it.weekStart }.values.map { group ->
            val winner = group.maxWith(compareBy(WeeklyPlan::updatedAt, WeeklyPlan::id))
            group.forEach { planIds[it.id] = winner.id }
            winner
        }
        val items = mergeItems(local?.planItems.orEmpty(), data.planItems, planIds, itemIds)
        val newFocus = data.focusSessions.filter { it.updatedAt > (localFocus[it.id]?.updatedAt ?: -1) }
            .associateBy { it.id }
        val links = (local?.focusPlanLinks.orEmpty().filterNot { it.sessionId in newFocus } +
            data.focusPlanLinks.filter { it.sessionId in newFocus }).groupBy { it.sessionId }
            .mapValues { remapLinks(it.value, itemIds) }
        val focus = (localFocus + newFocus).mapValues { (id, session) -> session.withLinks(links[id].orEmpty()) }

        // Filter machine outputs by origin before UUID arbitration. Edited records survive either way.
        fun DoneRecord.machineChild() = isAiExtracted && !userEdited && sourceFocusId != null
        // An old backup may be the only source of a summary for a day the winning focus left.
        val discardedDays = data.focusSessions.filter { focus.getValue(it.id).dateKey != it.dateKey }
            .mapTo(mutableSetOf()) { it.dateKey }
        val records = localRecords.filterValues { !it.machineChild() || it.sourceFocusId !in newFocus }.toMutableMap()
        for (row in data.doneRecords) {
            if (row.machineChild() && row.sourceFocusId !in newFocus) {
                if (row.id !in records) discardedDays += row.dateKey
                continue
            }
            if (row.winsMergeAgainst(records[row.id])) records[row.id] = row
        }
        val changed = mutableSetOf<String>()
        val aligned = records.values.map { row ->
            val day = row.sourceFocusId?.let { focus.getValue(it).dateKey } ?: row.dateKey
            if (day != row.dateKey) {
                changed += row.dateKey
                changed += day
            }
            row.copy(dateKey = day, planItemId = row.planItemId?.let(itemIds::getValue))
        }
        val allLinks = links.values.flatten()
        BackupValidator.checkLinks(focus, aligned, allLinks, items.map { it.id }.toSet())

        // All references now point to the winners. Replace the groups in the same Room transaction.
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
        for (id in localRecords.keys - records.keys) {
            changed += localRecords.getValue(id).dateKey
            doneRecords().delete(id)
        }
        for (row in aligned) {
            val old = localRecords[row.id]
            if (old != null && old.dateKey == row.dateKey && old.sourceFocusId == row.sourceFocusId &&
                old.habitId == row.habitId && old.recordMode == row.recordMode && old.quantity == row.quantity &&
                old.difficultyScore == row.difficultyScore && old.referenceQuantitySnapshot == row.referenceQuantitySnapshot &&
                old.milestoneLevel == row.milestoneLevel) continue
            changed += row.dateKey
            localRecords[row.id]?.let { changed += it.dateKey }
        }
        for (row in newFocus.values) {
            val old = localFocus[row.id]
            if (old != null && old.dateKey == row.dateKey && old.actualSeconds == row.actualSeconds &&
                ActionScoreEngine.efficiency(old) == ActionScoreEngine.efficiency(row)) continue
            changed += row.dateKey
            localFocus[row.id]?.let { changed += it.dateKey }
        }
        doneRecords().save(aligned.filter { it != localRecords[it.id] })
        focusSessions().save(focus.values.filter { it != localFocus[it.id] })
        plans().clearLinks()
        plans().saveLinks(allLinks)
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
            val old = summaries[incoming.dateKey]
            if (old == null) {
                if (incoming.dateKey in discardedDays) changed += incoming.dateKey
                return@mapNotNull incoming
            }
            val wins = if (old.isUserLocked != incoming.isUserLocked) incoming.isUserLocked
                else incoming.updatedAt > old.updatedAt
            if (!wins) return@mapNotNull null
            old.copy(summaryText = incoming.summaryText, summarySource = incoming.summarySource,
                isUserLocked = incoming.isUserLocked, pendingAiSuggestion = incoming.pendingAiSuggestion,
                lastRecordFingerprint = incoming.lastRecordFingerprint, updatedAt = incoming.updatedAt)
        }
        dailySummaries().save(winners)
        winners.forEach { summaries[it.dateKey] = it }

        if (local != null) {
            // Only locally scored v3 days depend on plan links. Pure imports have no local day.
            val scoredDays = local.dailySummaries.filter { it.scoreRulesVersion >= 3 }.mapTo(hashSetOf()) { it.dateKey }
            val oldLinks = local.focusPlanLinks.groupBy { it.sessionId }
            val oldAnchors = local.planItems.associate { it.id to it.difficultyAnchor }
            val anchors = items.associate { it.id to it.difficultyAnchor }
            fun inputs(rows: List<FocusPlanLink>?, difficulty: Map<String, Double>) = rows.orEmpty().associate {
                it.planItemId to Triple(it.allocatedSeconds, it.allocationSource, difficulty[it.planItemId])
            }
            for ((id, row) in localFocus) {
                if (row.dateKey in scoredDays && inputs(oldLinks[id], oldAnchors) != inputs(links[id], anchors))
                    changed += row.dateKey
            }
            val localDays = local.dailySummaries.mapTo(mutableSetOf()) { it.dateKey }.apply {
                localRecords.values.forEach { add(it.dateKey) }
                localFocus.values.forEach { add(it.dateKey) }
            }
            val incomingRecords = data.doneRecords.groupBy { it.dateKey }
            val incomingFocus = data.focusSessions.groupBy { it.dateKey }
            val finalRecords = aligned.groupBy { it.dateKey }
            val finalFocus = focus.values.groupBy { it.dateKey }
            for (summary in data.dailySummaries) {
                val day = summary.dateKey
                if (day in localDays || day in discardedDays) continue
                val incR = incomingRecords[day].orEmpty()
                val finR = finalRecords[day].orEmpty()
                val incF = incomingFocus[day].orEmpty()
                val finF = finalFocus[day].orEmpty()
                val incRIds = incR.mapTo(mutableSetOf()) { it.id }
                val incFIds = incF.mapTo(mutableSetOf()) { it.id }
                val untouchedRecords = finR.size == incR.size && finR.all { it.id in incRIds && it.id !in localRecords }
                val untouchedFocus = finF.size == incF.size && finF.all { it.id in incFIds && it.id !in localFocus }
                val countsMatch = summary.doneCount == finR.size &&
                    summary.focusTotalSeconds == finF.sumOf { it.actualSeconds.toLong() }
                if (untouchedRecords && untouchedFocus && countsMatch) changed -= day
            }
        }

        restoreStatsAndShields(summaries, changed.takeIf { local != null },
            data.streakShieldLogs + local?.streakShieldLogs.orEmpty(), data.preferences.dayCutoffHour)
    }

    private suspend fun restoreStatsAndShields(
        summaries: Map<String, DailySummary>, changed: Set<String>?, logs: List<StreakShieldLog>, cutoffHour: Int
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
            recalculate(day, tasks, focus, preserveTimestamp = true)
        }
        val previous = logs.associateBy { it.dateKey }
        val streak = StreakEngine.calculate(active, LogicalDay.today(cutoffHour, clock))
        shieldLogs().save(streak.protectedDates.map {
            val key = it.toString()
            StreakShieldLog(key, createdAt = previous[key]?.createdAt ?: clock.millis())
        })
    }

    /** Only for callers already holding coordinator.mutex. */
    internal suspend fun writePreActionSnapshotUnlocked(prefix: String, keep: Int) {
        writePreActionSnapshot(prefix, keep, readData())
    }

    private suspend fun writePreActionSnapshot(prefix: String, keep: Int, data: BackupData) {
        val last = snapshotFiles(prefix).firstOrNull()?.nameWithoutExtension?.removePrefix(prefix)?.toLongOrNull()
        val stamp = maxOf(clock.millis(), (last ?: -1L) + 1)
        writeSnapshot(prefix, "$prefix$stamp.json", keep, encode(data))
    }

    private fun snapshotFiles(prefix: String): List<File> {
        val pattern = when (prefix) {
            "auto_" -> Regex("""auto_\d{4}-\d{2}-\d{2}\.json""")
            "pre_import_", "pre_recalc_" -> Regex("""$prefix\d+\.json""")
            else -> error("未知快照类型")
        }
        return directory.listFiles().orEmpty().filter { it.isFile && pattern.matches(it.name) }
            .sortedWith(compareByDescending<File> { it.name.length }.thenByDescending { it.name })
    }

    suspend fun snapshots(): List<File> = withContext(Dispatchers.IO) {
        snapshotFiles("auto_").take(7) + snapshotFiles("pre_import_").take(3) + snapshotFiles("pre_recalc_").take(3)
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
            val data = readData()
            val day = LogicalDay.today(data.preferences.dayCutoffHour, clock).toString()
            writeSnapshot("auto_", "auto_$day.json", 7, encode(data))
            prefs.update { it.copy(lastAutoBackupDate = day) }
        }
    }

    private suspend fun writeSnapshot(prefix: String, name: String, keep: Int, json: String) {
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
        snapshotFiles(prefix).filter { it != target }.drop(keep - 1).forEach { it.delete() }
        snapshotRevision.update { it + 1 }
    }
}
