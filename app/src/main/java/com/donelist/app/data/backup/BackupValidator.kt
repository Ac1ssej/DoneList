package com.donelist.app.data.backup

import com.donelist.app.domain.engine.ActionScoreConfig as C
import com.donelist.app.data.local.entity.DoneRecord
import com.donelist.app.data.local.entity.FocusSession
import com.donelist.app.domain.engine.GrowthMapEngine
import com.donelist.app.domain.model.FocusMode
import com.donelist.app.domain.model.FocusSource
import com.donelist.app.domain.model.RecordMode
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID
import kotlinx.serialization.json.*

object BackupValidator {
    private val colors = setOf("emerald", "amber", "slate", "indigo", "terracotta")
    private val fingerprint = Regex("[0-9a-fA-F]{32}")
    private val number = Regex("-?(0|[1-9][0-9]*)([.][0-9]+)?([eE][+-]?[0-9]+)?")

    fun parse(
        text: String,
        localHabitNames: Map<String, String> = emptyMap(),
        localFocus: Map<String, FocusSession> = emptyMap(),
        localRecords: Map<String, DoneRecord> = emptyMap(),
        localLandmarks: Set<String> = emptySet()
    ): Backup {
        val root = BackupSchemaMigrator.migrate(backupJson.parseToJsonElement(text).jsonObject, localHabitNames)
        val backup = backupJson.decodeFromJsonElement<Backup>(root)
        require(backup.appPackage == APP_PACKAGE && backup.appVersionName.isNotBlank())
        require(backup.exportedAt >= 0)
        // Reject missing row fields (especially generated IDs) and quoted numeric/boolean values.
        checkShape(root, backupJson.encodeToJsonElement(backup))
        validate(backup.data, localHabitNames.keys)
        checkLinks(backup.data, localFocus, localRecords)
        val nodes = backup.data.unlockedLandmarks
        val ids = nodes.map { it.nodeId }.toSet()
        require(ids.size == nodes.size)
        val unlocked = ids + localLandmarks
        for (row in nodes) {
            val node = requireNotNull(GrowthMapEngine.nodes[row.nodeId])
            require(row.costStamps == node.costStamps && row.unlockedAt >= 0 &&
                row.xpSnapshot >= 0 && row.focusMinutesSnapshot >= 0)
            // The fixed graph is acyclic. Every paid node needs a path back to camp.
            require(node.parents.isEmpty() || node.parents.any { it in unlocked })
        }
        return backup
    }

    private fun checkLinks(
        data: BackupData, localFocus: Map<String, FocusSession>, localRecords: Map<String, DoneRecord>
    ) {
        val sessions = localFocus.toMutableMap()
        for (row in data.focusSessions) {
            if (row.updatedAt > (sessions[row.id]?.updatedAt ?: -1)) sessions[row.id] = row
        }
        fun check(record: DoneRecord) {
            val id = record.sourceFocusId ?: return
            require(sessions[id]?.dateKey == record.dateKey) { "完成记录与来源专注必须存在且同日" }
        }
        val incoming = data.doneRecords.associateBy { it.id }
        data.doneRecords.forEach(::check)
        // A winning focus move must not strand a local child that survives this merge.
        localRecords.values.forEach {
            if (it.updatedAt >= (incoming[it.id]?.updatedAt ?: -1)) check(it)
        }
    }

    private fun checkShape(input: JsonElement, encoded: JsonElement) {
        when (encoded) {
            is JsonObject -> {
                require(input.jsonObject.keys == encoded.keys)
                encoded.forEach { (key, value) -> checkShape(input.jsonObject.getValue(key), value) }
            }
            is JsonArray -> encoded.forEachIndexed { i, value -> checkShape(input.jsonArray[i], value) }
            is JsonPrimitive -> {
                val actual = input.jsonPrimitive
                if (encoded.isString || encoded == JsonNull || encoded.booleanOrNull != null) {
                    require(actual == encoded)
                } else {
                    require(!actual.isString && number.matches(actual.content))
                }
            }
        }
    }

    private fun date(key: String) {
        require(key.length == 10)
        try {
            require(LocalDate.parse(key).year > 0)
        } catch (e: DateTimeParseException) {
            throw IllegalArgumentException("无效日期", e)
        }
    }

    private fun ids(keys: List<String>): Set<String> {
        val unique = keys.toSet()
        require(unique.size == keys.size) { "备份包含重复主键" }
        unique.forEach { require(UUID.fromString(it).toString() == it) }
        return unique
    }

    private fun Double.positive() = isFinite() && this > 0.0

    private fun validate(data: BackupData, localHabitIds: Set<String>) = with(data) {
        val planIds = weeklyPlans.map { it.id }.toSet()
        require(planIds.size == weeklyPlans.size && weeklyPlans.distinctBy { it.sourceKey to it.weekStart }.size == weeklyPlans.size)
        for (p in weeklyPlans) with(p) {
            date(weekStart)
            date(weekEnd)
            require(id.isNotBlank() && sourceKey.isNotBlank() && sourceLabel.isNotBlank())
            require(weekEnd >= weekStart && (totalBudgetMinutes ?: 0) >= 0)
        }
        val itemIds = planItems.map { it.id }.toSet()
        require(itemIds.size == planItems.size && planItems.distinctBy { it.planId to it.code }.size == planItems.size)
        fun steps(raw: String) = Json.parseToJsonElement(raw).jsonArray.also { array ->
            require(array.all { it is JsonPrimitive && it.isString })
        }
        for (i in planItems) with(i) {
            require(id.isNotBlank() && planId in planIds && code.isNotBlank() && title.isNotBlank())
            require(estimatedMinutes in 1..2880 && difficultyAnchor in 0.6..2.0 && steps(substepsJson).size <= 10)
        }
        val habitsById = ids(habits.map { it.id }) + localHabitIds
        ids(doneRecords.map { it.id })
        ids(focusSessions.map { it.id })
        require(dailySummaries.distinctBy { it.dateKey }.size == dailySummaries.size)
        require(streakShieldLogs.distinctBy { it.dateKey }.size == streakShieldLogs.size)
        for (habit in habits) with(habit) {
            require(name.isNotBlank() && category.isNotBlank() && accentColorKey in colors)
            require(referenceQuantity.positive() && minBaselineQuantity?.positive() != false)
            require(defaultDifficulty in C.DIFFICULTY_MIN..C.DIFFICULTY_MAX)
            require(createdAt >= 0 && updatedAt >= 0)
        }
        for (record in doneRecords) with(record) {
            date(dateKey)
            require(planItemId == null || planItemId in itemIds)
            steps(matchedSubstepsJson)
            require(habitId == null || habitId in habitsById) { "完成记录引用了不存在的习惯" }
            require(title.isNotBlank() && referenceQuantitySnapshot.positive())
            require(quantity?.positive() != false)
            if (recordMode == RecordMode.MILESTONE) require(milestoneLevel != null)
            else require(quantity != null && milestoneLevel == null)
            require(difficultyScore in C.DIFFICULTY_MIN..C.DIFFICULTY_MAX)
            require(difficultyReason.codePointCount(0, difficultyReason.length) <= 40)
            require(taskRawScore in 0.0..(C.TASK_UNIT_WEIGHT * C.DIFFICULTY_MAX * C.QUANT_CAP))
            require(revision > 0 && completedAt >= 0 && updatedAt >= 0)
        }
        for (session in focusSessions) with(session) {
            date(dateKey)
            require(planItemId == null || planItemId in itemIds)
            steps(matchedSubstepsJson)
            require(revision > 0)
            require(aiIntensity in C.EFFICIENCY_MIN..C.EFFICIENCY_MAX)
            require(aiIntensityReason.codePointCount(0, aiIntensityReason.length) <= 40)
            require(actualSeconds >= C.MIN_VALID_FOCUS_SECONDS && pauseCount >= 0 && resetCount >= 0)
            if (source == FocusSource.MANUAL) require(actualSeconds <= 28800)
            if (mode == FocusMode.STOPWATCH) require(plannedSeconds == 0)
            else require(plannedSeconds >= actualSeconds)
            require(efficiencyFactor in C.EFFICIENCY_MIN..C.EFFICIENCY_MAX)
            require(startedAt >= 0 && endedAt >= startedAt && updatedAt >= 0)
        }
        for (summary in dailySummaries) with(summary) {
            date(dateKey)
            require(scoreRulesVersion > 0 && actionScore in 0..100 && doneCount >= 0)
            require(taskRawTotal.isFinite() && taskRawTotal >= 0 && focusTotalSeconds >= 0)
            require(focusEfficiency in C.DAILY_EFFICIENCY_MIN..C.DAILY_EFFICIENCY_MAX)
            require(focusBaseScore in 0.0..C.FOCUS_BASE_CAP && updatedAt >= 0)
            require(lastRecordFingerprint.isEmpty() || fingerprint.matches(lastRecordFingerprint))
        }
        for (log in streakShieldLogs) {
            date(log.dateKey)
            require(log.createdAt >= 0)
        }
        require(hiddenTags.distinctBy { it.tag.trim() }.size == hiddenTags.size)
        require(hiddenTags.all { it.tag.isNotBlank() && it.hiddenAt >= 0 })
        with(preferences) {
            require(aiModel.isNotBlank() && aiBaseUrl.isNotBlank())
            require(defaultFocusMinutes > 0 && pomodoroBreakMinutes > 0)
            lastAutoBackupDate?.let(::date)
        }
    }
}
