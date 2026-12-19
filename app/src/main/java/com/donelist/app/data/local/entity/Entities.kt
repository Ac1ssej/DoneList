package com.donelist.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.donelist.app.domain.engine.ActionScoreConfig
import com.donelist.app.domain.model.*
import java.util.UUID
import kotlinx.serialization.Serializable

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
        Index("source_focus_id", name = "idx_done_source_focus")]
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
    @ColumnInfo(name = "user_edited", defaultValue = "0") val userEdited: Boolean = false
)

@Serializable
@Entity(tableName = "focus_sessions", indices = [Index("date_key", name = "idx_focus_date")])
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
    @ColumnInfo(defaultValue = "1") val revision: Long = 1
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
