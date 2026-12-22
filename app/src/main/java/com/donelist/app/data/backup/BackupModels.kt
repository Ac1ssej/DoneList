package com.donelist.app.data.backup

import com.donelist.app.data.local.entity.*
import com.donelist.app.data.local.prefs.UserPreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val BACKUP_SCHEMA_VERSION = 4
const val APP_PACKAGE = "com.donelist.app"
internal val backupJson = Json { encodeDefaults = true }

enum class ImportMode { REPLACE_ALL, MERGE_BY_UUID }

// Rebinding an untouched extraction advances its timestamp without editing its content.
internal fun DoneRecord.winsMergeAgainst(local: DoneRecord?): Boolean = when {
    local == null -> true
    (isAiExtracted || local.isAiExtracted) && userEdited != local.userEdited -> userEdited
    else -> updatedAt > local.updatedAt
}

@Serializable
data class Backup(
    val backupSchemaVersion: Int,
    val appPackage: String,
    val appVersionName: String,
    val exportedAt: Long,
    val data: BackupData
)

@Serializable
data class BackupData(
    val habits: List<Habit>,
    val doneRecords: List<DoneRecord>,
    val focusSessions: List<FocusSession>,
    val dailySummaries: List<DailySummary>,
    val streakShieldLogs: List<StreakShieldLog>,
    val preferences: UserPreferences,
    val unlockedLandmarks: List<UnlockedLandmark> = emptyList(),
    val hiddenTags: List<HiddenTag> = emptyList(),
    val weeklyPlans: List<WeeklyPlan> = emptyList(),
    val planItems: List<PlanItem> = emptyList(),
    val focusPlanLinks: List<FocusPlanLink> = emptyList()
)
