package com.donelist.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.donelist.app.domain.engine.ActionScoreConfig
import com.donelist.app.domain.model.*
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
@Entity(tableName = "habits")
data class Habit(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val category: String,
    @ColumnInfo(name = "record_mode") val recordMode: RecordMode,
    @ColumnInfo(name = "unit_label") val unitLabel: String = if (recordMode == RecordMode.DURATION) "分钟" else "",
    @ColumnInfo(name = "reference_quantity") val referenceQuantity: Double =
        if (recordMode == RecordMode.DURATION) ActionScoreConfig.DEFAULT_DURATION_REF_MINUTES else 1.0,
    @ColumnInfo(name = "default_difficulty") val defaultDifficulty: Double = 1.0,
    @ColumnInfo(name = "difficulty_locked") val difficultyLocked: Boolean = false,
    @ColumnInfo(name = "difficulty_reason") val difficultyReason: String = "",
    @ColumnInfo(name = "min_baseline_quantity") val minBaselineQuantity: Double? = null,
    @ColumnInfo(name = "accent_color_key") val accentColorKey: String = "emerald",
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "is_archived") val isArchived: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = createdAt
)

@Serializable
@Entity(
    tableName = "done_records",
    indices = [Index("date_key", name = "idx_done_date"),
        Index("habit_id", "date_key", name = "idx_done_habit_date"),
        Index("source_focus_id", name = "idx_done_source_focus"), Index("plan_item_id", name = "idx_done_plan_item")]
)
data class DoneRecord(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    @ColumnInfo(name = "date_key") val dateKey: String,
    @ColumnInfo(name = "habit_id") val habitId: String? = null,
    val title: String,
    @ColumnInfo(name = "detail_note") val detailNote: String = "",
    @ColumnInfo(name = "feynman_reflection") val feynmanReflection: String = "",
    @ColumnInfo(name = "record_mode") val recordMode: RecordMode,
    val quantity: Double? = null,
    @ColumnInfo(name = "unit_label") val unitLabel: String = "",
    @ColumnInfo(name = "reference_quantity_snapshot") val referenceQuantitySnapshot: Double =
        if (recordMode == RecordMode.DURATION) ActionScoreConfig.DEFAULT_DURATION_REF_MINUTES else 1.0,
    @ColumnInfo(name = "milestone_level") val milestoneLevel: MilestoneLevel? = null,
    @ColumnInfo(name = "difficulty_score") val difficultyScore: Double = 1.0,
    @ColumnInfo(name = "difficulty_locked") val difficultyLocked: Boolean = false,
    @ColumnInfo(name = "difficulty_source") val difficultySource: DifficultySource = DifficultySource.HABIT_DEFAULT,
    @ColumnInfo(name = "difficulty_reason") val difficultyReason: String = "",
    @ColumnInfo(name = "task_raw_score") val taskRawScore: Double = 0.0,
    val revision: Long = 1,
    @ColumnInfo(name = "completed_at") val completedAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = completedAt,
    @ColumnInfo(defaultValue = "''") val tag: String = "",
    @ColumnInfo(name = "source_focus_id") val sourceFocusId: String? = null,
    @ColumnInfo(name = "is_ai_extracted", defaultValue = "0") val isAiExtracted: Boolean = false,
    @ColumnInfo(name = "user_edited", defaultValue = "0") val userEdited: Boolean = false,
    @ColumnInfo(name = "plan_item_id") val planItemId: String? = null,
    @ColumnInfo(name = "matched_substeps_json", defaultValue = "'[]'") val matchedSubstepsJson: String = "[]",
    @ColumnInfo(name = "plan_match_locked", defaultValue = "0") val planMatchLocked: Boolean = false
)

@Serializable
@Entity(tableName = "focus_sessions", indices = [Index("date_key", name = "idx_focus_date"),
    Index("plan_item_id", name = "idx_focus_plan_item")])
data class FocusSession(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    @ColumnInfo(name = "date_key") val dateKey: String,
    val mode: FocusMode,
    val tag: String = "",
    @ColumnInfo(name = "planned_seconds") val plannedSeconds: Int,
    @ColumnInfo(name = "actual_seconds") val actualSeconds: Int,
    @ColumnInfo(name = "pause_count") val pauseCount: Int = 0,
    @ColumnInfo(name = "reset_count") val resetCount: Int = 0,
    @ColumnInfo(name = "flow_state") val flowState: FlowState = FlowState.STEADY,
    @ColumnInfo(name = "efficiency_factor") val efficiencyFactor: Double = 1.0,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "ended_at") val endedAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = endedAt,
    @ColumnInfo(defaultValue = "''") val reflection: String = "",
    @ColumnInfo(name = "ai_intensity", defaultValue = "1.0") val aiIntensity: Double = 1.0,
    @ColumnInfo(name = "ai_intensity_reason", defaultValue = "''") val aiIntensityReason: String = "",
    @ColumnInfo(name = "intensity_locked", defaultValue = "0") val intensityLocked: Boolean = false,
    @ColumnInfo(defaultValue = "'TIMER'") val source: FocusSource = FocusSource.TIMER,
    @ColumnInfo(name = "extraction_status", defaultValue = "'NONE'") val extractionStatus: ExtractionStatus = ExtractionStatus.NONE,
    @ColumnInfo(defaultValue = "1") val revision: Long = 1,
    @ColumnInfo(name = "plan_item_id") val planItemId: String? = null,
    @ColumnInfo(name = "matched_substeps_json", defaultValue = "'[]'") val matchedSubstepsJson: String = "[]",
    @ColumnInfo(name = "plan_match_locked", defaultValue = "0") val planMatchLocked: Boolean = false
)

@Serializable
@Entity(tableName = "daily_summaries")
data class DailySummary(
    @PrimaryKey @ColumnInfo(name = "date_key") val dateKey: String,
    @ColumnInfo(name = "score_rules_version") val scoreRulesVersion: Int = ActionScoreConfig.SCORE_RULES_VERSION,
    @ColumnInfo(name = "action_score") val actionScore: Int = 0,
    @ColumnInfo(name = "task_raw_total") val taskRawTotal: Double = 0.0,
    @ColumnInfo(name = "focus_total_seconds") val focusTotalSeconds: Long = 0,
    @ColumnInfo(name = "focus_efficiency") val focusEfficiency: Double = 1.0,
    @ColumnInfo(name = "focus_base_score") val focusBaseScore: Double = 0.0,
    @ColumnInfo(name = "done_count") val doneCount: Int = 0,
    @ColumnInfo(name = "summary_text") val summaryText: String = "",
    @ColumnInfo(name = "summary_source") val summarySource: SummarySource = SummarySource.EMPTY,
    @ColumnInfo(name = "is_user_locked") val isUserLocked: Boolean = false,
    @ColumnInfo(name = "pending_ai_suggestion") val pendingAiSuggestion: String? = null,
    @ColumnInfo(name = "last_record_fingerprint") val lastRecordFingerprint: String = "",
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)

@Serializable
@Entity(tableName = "streak_shield_logs")
data class StreakShieldLog(
    @PrimaryKey @ColumnInfo(name = "date_key") val dateKey: String,
    @ColumnInfo(name = "auto_applied") val autoApplied: Boolean = true,
    @ColumnInfo(name = "created_at") val createdAt: Long
)

@Serializable
@Entity(tableName = "unlocked_landmarks")
data class UnlockedLandmark(
    @PrimaryKey @ColumnInfo(name = "node_id") val nodeId: String,
    @ColumnInfo(name = "unlocked_at") val unlockedAt: Long,
    @ColumnInfo(name = "xp_snapshot") val xpSnapshot: Long,
    @ColumnInfo(name = "focus_minutes_snapshot") val focusMinutesSnapshot: Long,
    @ColumnInfo(name = "cost_stamps") val costStamps: Int
)

@Serializable
@Entity(tableName = "hidden_tags")
data class HiddenTag(
    @PrimaryKey val tag: String,
    @ColumnInfo(name = "hidden_at") val hiddenAt: Long
)

@Serializable
@Entity(tableName = "weekly_plans", indices = [
    Index("source_key", "week_start", name = "idx_plan_source_week", unique = true),
    Index("week_start", "week_end", name = "idx_plan_week_range")])
data class WeeklyPlan(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    @ColumnInfo(name = "source_key") val sourceKey: String,
    @ColumnInfo(name = "source_label") val sourceLabel: String,
    @ColumnInfo(name = "week_start") val weekStart: String,
    @ColumnInfo(name = "week_end") val weekEnd: String,
    @ColumnInfo(name = "week_theme", defaultValue = "''") val weekTheme: String = "",
    @ColumnInfo(name = "weekly_context", defaultValue = "''") val weeklyContext: String = "",
    @ColumnInfo(name = "total_budget_minutes") val totalBudgetMinutes: Int? = null,
    @ColumnInfo(name = "raw_json", defaultValue = "''") val rawJson: String = "",
    @ColumnInfo(name = "is_manual", defaultValue = "0") val isManual: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = createdAt
)

@Serializable
@Entity(tableName = "plan_items", indices = [
    Index("plan_id", "code", name = "idx_plan_item_plan_code", unique = true),
    Index("plan_id", "sort_order", name = "idx_plan_item_plan_order")])
data class PlanItem(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    @ColumnInfo(name = "plan_id") val planId: String,
    val code: String,
    @ColumnInfo(name = "group_name", defaultValue = "''") val groupName: String = "",
    val title: String,
    @ColumnInfo(defaultValue = "''") val tag: String = "",
    @ColumnInfo(defaultValue = "'NORMAL'") val priority: PlanPriority = PlanPriority.NORMAL,
    @ColumnInfo(name = "energy_level", defaultValue = "'MEDIUM'") val energyLevel: EnergyLevel = EnergyLevel.MEDIUM,
    @ColumnInfo(name = "estimated_minutes", defaultValue = "60") val estimatedMinutes: Int = 60,
    @ColumnInfo(name = "difficulty_anchor", defaultValue = "1.0") val difficultyAnchor: Double = 1.0,
    @ColumnInfo(name = "difficulty_context", defaultValue = "''") val difficultyContext: String = "",
    @ColumnInfo(name = "substeps_json", defaultValue = "'[]'") val substepsJson: String = "[]",
    @ColumnInfo(name = "done_criteria", defaultValue = "''") val doneCriteria: String = "",
    @ColumnInfo(name = "suggested_window", defaultValue = "''") val suggestedWindow: String = "",
    @ColumnInfo(name = "external_status", defaultValue = "'PENDING'") val externalStatus: PlanItemStatus = PlanItemStatus.PENDING,
    @ColumnInfo(name = "external_note", defaultValue = "''") val externalNote: String = "",
    @ColumnInfo(name = "is_archived", defaultValue = "0") val isArchived: Boolean = false,
    @ColumnInfo(name = "sort_order", defaultValue = "0") val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = createdAt
) {
    @get:androidx.room.Ignore
    val substeps: List<String> get() = kotlinx.serialization.json.Json.decodeFromString(substepsJson)
}

@Serializable
@Entity(
    tableName = "focus_plan_links",
    primaryKeys = ["session_id", "plan_item_id"],
    indices = [Index("plan_item_id", name = "idx_focus_plan_links_item")]
)
data class FocusPlanLink(
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "plan_item_id") val planItemId: String,
    @ColumnInfo(name = "allocated_seconds") val allocatedSeconds: Int,
    @ColumnInfo(name = "matched_substeps_json", defaultValue = "'[]'") val matchedSubstepsJson: String = "[]",
    @ColumnInfo(name = "allocation_source", defaultValue = "'WEIGHTED'") val allocationSource: AllocationSource = AllocationSource.WEIGHTED,
    @ColumnInfo(name = "sort_order", defaultValue = "0") val sortOrder: Int = 0
)

private val AUTO_CODE_REGEX = Regex("^M-[a-z0-9]{10,}$")
val PlanItem.isAutoCode: Boolean get() = AUTO_CODE_REGEX.matches(code)
val PlanItem.displayCode: String get() = if (isAutoCode) "" else code
val PlanItem.label: String get() = if (isAutoCode) title else "$code · $title"

internal val linkOrder = compareBy(FocusPlanLink::sortOrder, FocusPlanLink::planItemId)

internal fun List<FocusPlanLink>.mergedSteps() =
    flatMap { Json.decodeFromString<List<String>>(it.matchedSubstepsJson) }.distinct()

internal fun FocusSession.withLinks(links: List<FocusPlanLink>): FocusSession {
    val ordered = links.sortedWith(linkOrder)
    return copy(planItemId = ordered.firstOrNull()?.planItemId,
        matchedSubstepsJson = Json.encodeToString(ordered.mergedSteps()))
}
