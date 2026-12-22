package com.donelist.app.data.backup

import com.donelist.app.domain.engine.ActionScoreConfig as C
import com.donelist.app.data.local.entity.*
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
        localLandmarks: Set<String> = emptySet()
    ): Backup {
        val root = BackupSchemaMigrator.migrate(backupJson.parseToJsonElement(text).jsonObject, localHabitNames)
        val backup = backupJson.decodeFromJsonElement<Backup>(root)
        require(backup.appPackage == APP_PACKAGE && backup.appVersionName.isNotBlank())
        require(backup.exportedAt >= 0)
        // Reject missing row fields (especially generated IDs) and quoted numeric/boolean values.
        checkShape(root, backupJson.encodeToJsonElement(backup))
        validate(backup.data, localHabitNames.keys)
        with(backup.data) {
            val sessions = focusSessions.associateBy { it.id }
            checkLinks(sessions, doneRecords, focusPlanLinks, planItems.map { it.id }.toSet(), localFocus)
        }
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

    internal fun checkLinks(
        sessions: Map<String, FocusSession>, records: Collection<DoneRecord>, links: List<FocusPlanLink>,
        itemIds: Set<String>, fallback: Map<String, FocusSession> = emptyMap()
    ) {
        for (record in records) {
            val id = record.sourceFocusId ?: continue
            require((sessions[id] ?: fallback[id])?.dateKey == record.dateKey) { "完成记录与来源专注必须存在且同日" }
        }
        val groups = links.groupBy { it.sessionId }
        require(groups.keys.all { it in sessions })
        for (session in sessions.values) {
            val rows = groups[session.id].orEmpty()
            require(rows.size <= 5 && rows.distinctBy { it.planItemId }.size == rows.size)
            if (rows.isEmpty()) {
                require(session.planItemId == null)
                continue
            }
            for (link in rows) {
                require(link.planItemId in itemIds && link.allocatedSeconds >= 0 && link.sortOrder >= 0)
                steps(link.matchedSubstepsJson)
            }
            require(rows.sumOf { it.allocatedSeconds.toLong() } == session.actualSeconds.toLong())
            val ordered = rows.sortedWith(linkOrder)
            require(session.planItemId == ordered.first().planItemId)
            require(steps(session.matchedSubstepsJson).map { it.jsonPrimitive.content } == ordered.mergedSteps())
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

    private fun steps(raw: String) = Json.parseToJsonElement(raw).jsonArray.also { array ->
        require(array.all { it is JsonPrimitive && it.isString })
    }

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
            require(taskRawScore in 0.0..66.0)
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
            require(scoreRulesVersion in 1..3 && actionScore in 0..100 && doneCount >= 0)
            require(taskRawTotal.isFinite() && taskRawTotal >= 0 && focusTotalSeconds >= 0)
            require(focusEfficiency in C.DAILY_EFFICIENCY_MIN..C.DAILY_EFFICIENCY_MAX)
            require(focusBaseScore.isFinite() && focusBaseScore >= 0.0 && updatedAt >= 0)
            if (scoreRulesVersion <= 2) require(focusBaseScore <= 30.0)
            require(lastRecordFingerprint.isEmpty() || fingerprint.matches(lastRecordFingerprint))
        }
        for (log in streakShieldLogs) {
            date(log.dateKey)
            require(log.createdAt >= 0)
        }
        require(hiddenTags.distinctBy { it.tag.trim() }.size == hiddenTags.size)
        require(hiddenTags.all { it.tag.isNotBlank() && it.hiddenAt >= 0 })
        with(preferences) {
            require(dayCutoffHour in 0..4)
            require(aiModel.isNotBlank() && aiBaseUrl.isNotBlank())
            require(defaultFocusMinutes > 0 && pomodoroBreakMinutes > 0)
            lastAutoBackupDate?.let(::date)
        }
    }
}
