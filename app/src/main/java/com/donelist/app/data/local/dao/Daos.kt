package com.donelist.app.data.local.dao

import androidx.room.*
import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.engine.ActivityDay
import com.donelist.app.domain.model.*
import kotlinx.coroutines.flow.Flow

@Dao
interface HabitDao {
    @Query("SELECT * FROM habits ORDER BY is_archived, sort_order, created_at, id")
    fun observe(): Flow<List<Habit>>

    @Query("SELECT * FROM habits ORDER BY is_archived, sort_order, created_at, id")
    suspend fun ordered(): List<Habit>

    @Query("SELECT * FROM habits WHERE id = :id")
    suspend fun find(id: String): Habit?

    @Query("SELECT * FROM habits ORDER BY id")
    suspend fun all(): List<Habit>

    @Upsert
    suspend fun save(rows: List<Habit>)

    @Query("DELETE FROM habits")
    suspend fun clear()
}

@Dao
interface DoneRecordDao {
    @Query("SELECT * FROM done_records WHERE habit_id = :id ORDER BY date_key DESC, completed_at DESC, id")
    fun forHabit(id: String): Flow<List<DoneRecord>>

    @Query("SELECT * FROM done_records WHERE TRIM(feynman_reflection) != '' ORDER BY date_key DESC, completed_at DESC, id")
    fun reflections(): Flow<List<DoneRecord>>

    @Query("SELECT * FROM done_records WHERE date_key IN (:dates) ORDER BY completed_at DESC, id")
    fun memories(dates: List<String>): Flow<List<DoneRecord>>

    @Query("SELECT * FROM done_records WHERE date_key = :day ORDER BY completed_at DESC, id")
    fun observe(day: String): Flow<List<DoneRecord>>

    @Query("SELECT * FROM done_records WHERE date_key = :day ORDER BY id")
    suspend fun forDay(day: String): List<DoneRecord>

    @Query("SELECT * FROM done_records WHERE id = :id")
    suspend fun find(id: String): DoneRecord?

    @Query("DELETE FROM done_records WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM done_records ORDER BY id")
    suspend fun all(): List<DoneRecord>

    @Upsert
    suspend fun save(rows: List<DoneRecord>)

    @Query("DELETE FROM done_records")
    suspend fun clear()

    @Query("""
        UPDATE done_records SET difficulty_score = :difficulty, difficulty_source = :source,
            difficulty_reason = :reason, milestone_level = COALESCE(:milestone, milestone_level),
            task_raw_score = :rawScore, updated_at = :now
        WHERE id = :id AND revision = :revision AND difficulty_locked = 0
    """)
    suspend fun updateDifficulty(
        id: String, revision: Long, difficulty: Double, source: DifficultySource,
        reason: String, rawScore: Double, now: Long, milestone: MilestoneLevel? = null
    ): Int
}

@Dao
interface FocusSessionDao {
    @Query("SELECT * FROM focus_sessions WHERE id = :id")
    suspend fun find(id: String): FocusSession?

    @Query("UPDATE focus_sessions SET flow_state = :state, efficiency_factor = :eff, updated_at = :now WHERE id = :id")
    suspend fun rate(id: String, state: FlowState, eff: Double, now: Long)

    @Query("DELETE FROM focus_sessions WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM focus_sessions WHERE date_key = :day AND actual_seconds >= 60 ORDER BY ended_at DESC, id")
    fun observe(day: String): Flow<List<FocusSession>>

    @Query("SELECT * FROM focus_sessions WHERE date_key = :day AND actual_seconds >= 60 ORDER BY id")
    suspend fun forDay(day: String): List<FocusSession>

    @Query("SELECT * FROM focus_sessions ORDER BY id")
    suspend fun all(): List<FocusSession>

    @Upsert
    suspend fun save(rows: List<FocusSession>)

    @Query("DELETE FROM focus_sessions")
    suspend fun clear()

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOnce(session: FocusSession): Long
}

@Dao
interface DailySummaryDao {
    @Query("""
        SELECT date_key AS dateKey, action_score AS actionScore, done_count AS doneCount,
            focus_total_seconds AS focusSeconds FROM daily_summaries WHERE date_key BETWEEN :start AND :end
    """)
    fun activity(start: String, end: String): Flow<List<ActivityDay>>

    @Query("SELECT * FROM daily_summaries WHERE date_key IN (:dates)")
    fun memories(dates: List<String>): Flow<List<DailySummary>>

    @Query("SELECT * FROM daily_summaries WHERE date_key = :day")
    fun observe(day: String): Flow<DailySummary?>

    @Query("SELECT * FROM daily_summaries WHERE date_key = :day")
    suspend fun find(day: String): DailySummary?

    @Query("SELECT * FROM daily_summaries WHERE date_key BETWEEN :start AND :end")
    suspend fun range(start: String, end: String): List<DailySummary>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun ensure(row: DailySummary)

    @Query("""
        UPDATE daily_summaries SET summary_text = :text, summary_source = 'USER_EDITED',
            is_user_locked = 1, pending_ai_suggestion = NULL, updated_at = :now WHERE date_key = :day
    """)
    suspend fun edit(day: String, text: String, now: Long)

    @Query("""
        UPDATE daily_summaries SET summary_text = pending_ai_suggestion, summary_source = :source,
            is_user_locked = 0, pending_ai_suggestion = NULL, updated_at = :now
        WHERE date_key = :day AND pending_ai_suggestion = :expected AND is_user_locked = 1
    """)
    suspend fun accept(day: String, expected: String, source: SummarySource, now: Long): Int

    @Query("""
        UPDATE daily_summaries SET
            summary_text = CASE WHEN is_user_locked THEN summary_text ELSE :text END,
            summary_source = CASE WHEN is_user_locked THEN summary_source ELSE :source END,
            pending_ai_suggestion = CASE WHEN is_user_locked THEN NULLIF(:text, '') ELSE NULL END,
            last_record_fingerprint = :fingerprint, updated_at = :now WHERE date_key = :day
    """)
    suspend fun publish(day: String, text: String, source: SummarySource, fingerprint: String, now: Long)

    @Query("SELECT * FROM daily_summaries ORDER BY date_key")
    suspend fun all(): List<DailySummary>

    @Upsert
    suspend fun save(rows: List<DailySummary>)

    @Query("DELETE FROM daily_summaries")
    suspend fun clear()

    @Query("""
        UPDATE daily_summaries SET score_rules_version = :version, action_score = :score,
            task_raw_total = :taskTotal, focus_total_seconds = :seconds,
            focus_efficiency = :efficiency, focus_base_score = :base,
            done_count = :count, updated_at = :updatedAt
        WHERE date_key = :dateKey
    """)
    suspend fun updateStats(
        dateKey: String, version: Int, score: Int, taskTotal: Double, seconds: Long,
        efficiency: Double, base: Double, count: Int, updatedAt: Long
    ): Int
}

@Dao
interface StreakShieldLogDao {
    @Query("SELECT * FROM streak_shield_logs ORDER BY date_key")
    suspend fun all(): List<StreakShieldLog>

    @Upsert
    suspend fun save(rows: List<StreakShieldLog>)

    @Query("DELETE FROM streak_shield_logs")
    suspend fun clear()
}
