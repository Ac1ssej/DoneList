package com.donelist.app.data.backup

import com.donelist.app.domain.engine.ActionScoreConfig as C
import com.donelist.app.domain.model.FocusMode
import com.donelist.app.domain.model.RecordMode
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID
import kotlinx.serialization.json.*

object BackupValidator {
    private val colors = setOf("emerald", "amber", "slate", "indigo", "terracotta")
    private val fingerprint = Regex("[0-9a-fA-F]{32}")
    private val number = Regex("-?(0|[1-9][0-9]*)([.][0-9]+)?([eE][+-]?[0-9]+)?")

    fun parse(text: String, localHabitIds: Set<String> = emptySet()): Backup {
        val root = BackupSchemaMigrator.migrate(backupJson.parseToJsonElement(text).jsonObject)
        val backup = backupJson.decodeFromJsonElement<Backup>(root)
        require(backup.appPackage == APP_PACKAGE && backup.appVersionName.isNotBlank())
        require(backup.exportedAt >= 0)
        // Reject missing row fields (especially generated IDs) and quoted numeric/boolean values.
        checkShape(root, backupJson.encodeToJsonElement(backup))
        validate(backup.data, localHabitIds)
        return backup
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
            require(actualSeconds >= C.MIN_VALID_FOCUS_SECONDS && pauseCount >= 0 && resetCount >= 0)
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
        with(preferences) {
            require(aiModel.isNotBlank() && aiBaseUrl.isNotBlank())
            require(defaultFocusMinutes > 0 && pomodoroBreakMinutes > 0)
            lastAutoBackupDate?.let(::date)
        }
    }
}
