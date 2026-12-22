package com.donelist.app.data.local.dao

import androidx.room.*
import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.engine.ActivityDay
import com.donelist.app.domain.engine.FocusTotals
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

    @Query("SELECT * FROM done_records WHERE date_key = :day ORDER BY completed_at ASC, id ASC")
    suspend fun forDay(day: String): List<DoneRecord>

    @Query("SELECT * FROM done_records WHERE id = :id")
    suspend fun find(id: String): DoneRecord?

    @Query("DELETE FROM done_records WHERE source_focus_id = :id AND is_ai_extracted = 1 AND user_edited = 0")
    suspend fun deleteUneditedExtractions(id: String)

    @Query("""UPDATE done_records SET plan_item_id=:target, matched_substeps_json='[]',
        revision=revision+1, updated_at=max(updated_at+1,:now)
        WHERE source_focus_id=:id AND is_ai_extracted=1 AND user_edited=0
        AND (plan_item_id IS NULL OR plan_item_id NOT IN (:keep))""")
    suspend fun rebind(id: String, target: String?, now: Long, keep: List<String> = emptyList())

    @Query("UPDATE done_records SET date_key=:day WHERE source_focus_id=:id")
    suspend fun moveChildren(id: String, day: String)

    @Query("SELECT title FROM done_records WHERE source_focus_id = :id AND user_edited = 1")
    suspend fun editedTitles(id: String): List<String>

    @Query("""
        UPDATE done_records SET source_focus_id = NULL, is_ai_extracted = 0,
            revision = revision + 1, updated_at = max(updated_at + 1, :now)
        WHERE source_focus_id = :id
    """)
    suspend fun detachRemaining(id: String, now: Long)

    @Query("DELETE FROM done_records WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM done_records ORDER BY id")
    suspend fun all(): List<DoneRecord>

    @Upsert
    suspend fun save(rows: List<DoneRecord>)

    @Query("UPDATE done_records SET task_raw_score = :rawScore WHERE id = :id")
    suspend fun updateTaskRawScore(id: String, rawScore: Double)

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

    @Query("UPDATE focus_sessions SET extraction_status = 'DONE' WHERE extraction_status = 'PENDING'")
    suspend fun settlePending()

    @Query("""
        UPDATE focus_sessions SET extraction_status = 'FAILED', updated_at = max(updated_at + 1, :now)
        WHERE id = :id AND revision = :revision AND extraction_status = 'PENDING'
    """)
    suspend fun failAnalysis(id: String, revision: Long, now: Long): Int

    @Query("DELETE FROM focus_sessions WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM focus_sessions WHERE date_key = :day AND actual_seconds >= 60 ORDER BY started_at ASC, ended_at ASC, id ASC")
    fun observe(day: String): Flow<List<FocusSession>>

    @Query("SELECT * FROM focus_sessions WHERE date_key = :day AND actual_seconds >= 60 ORDER BY started_at ASC, ended_at ASC, id ASC")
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
            last_record_fingerprint = :fingerprint,
            updated_at = CASE WHEN is_user_locked THEN updated_at ELSE :now END
        WHERE date_key = :day
    """)
    suspend fun publish(day: String, text: String, source: SummarySource, fingerprint: String, now: Long)

    @Query("""SELECT date_key FROM daily_summaries UNION SELECT date_key FROM done_records
        UNION SELECT date_key FROM focus_sessions""")
    suspend fun historyDays(): List<String>

    @Query("SELECT * FROM daily_summaries ORDER BY date_key")
    suspend fun all(): List<DailySummary>

    @Upsert
    suspend fun save(rows: List<DailySummary>)

    @Query("DELETE FROM daily_summaries")
    suspend fun clear()

    @Query("""
        UPDATE daily_summaries SET score_rules_version = :version, action_score = :score,
            task_raw_total = :taskTotal, focus_total_seconds = :seconds,
            focus_efficiency = :efficiency, focus_base_score = :base, done_count = :count
        WHERE date_key = :dateKey
    """)
    suspend fun updateStatsPreservingTimestamp(
        dateKey: String, version: Int, score: Int, taskTotal: Double, seconds: Long,
        efficiency: Double, base: Double, count: Int
    )

    @Query("""
        UPDATE daily_summaries SET score_rules_version = :version, action_score = :score,
            task_raw_total = :taskTotal, focus_total_seconds = :seconds,
            focus_efficiency = :efficiency, focus_base_score = :base,
            done_count = :count,
            updated_at = CASE WHEN is_user_locked THEN updated_at ELSE :updatedAt END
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

// SQLite trim(x) alone only strips ASCII spaces. Match Kotlin trim() for imported labels and notes.
private const val WHITESPACE = "char(9,10,11,12,13,28,29,30,31,32,160,5760,8192,8193,8194,8195,8196," +
    "8197,8198,8199,8200,8201,8202,8232,8233,8239,8287,12288)"

@Dao
interface LandmarkDao {
    @Query("SELECT * FROM unlocked_landmarks ORDER BY node_id")
    suspend fun all(): List<UnlockedLandmark>

    @Query("""
        SELECT date_key AS dateKey, action_score AS actionScore, done_count AS doneCount,
            focus_total_seconds AS focusSeconds FROM daily_summaries WHERE date_key <= :today
    """)
    suspend fun activity(today: String): List<ActivityDay>

    @Query("""
        SELECT trim(tag, $WHITESPACE) AS tag, sum(actual_seconds) AS seconds, count(*) AS sessions,
            sum(trim(reflection, $WHITESPACE) != '') AS reflections FROM focus_sessions
        WHERE date_key <= :today AND actual_seconds >= 60 GROUP BY trim(tag, $WHITESPACE)
    """)
    suspend fun focusTotals(today: String): List<FocusTotals>

    @Query("SELECT count(*) FROM done_records WHERE date_key <= :today AND trim(feynman_reflection, $WHITESPACE) != ''")
    suspend fun feynmanCount(today: String): Int

    @Upsert
    suspend fun save(rows: List<UnlockedLandmark>)

    @Query("DELETE FROM unlocked_landmarks")
    suspend fun clear()
}

@Dao
interface TagHistoryDao {
    @Query("""
        SELECT label FROM (
            SELECT trim(tag, $WHITESPACE) AS label, ended_at AS used FROM focus_sessions
            UNION ALL SELECT trim(tag, $WHITESPACE), completed_at FROM done_records
        )
        WHERE label != '' AND label NOT IN (SELECT tag FROM hidden_tags)
        GROUP BY label ORDER BY max(used) DESC, label
    """)
    fun recent(): Flow<List<String>>

    @Query("""
        SELECT label FROM (
            SELECT trim(tag, $WHITESPACE) AS label, ended_at AS used FROM focus_sessions
            UNION ALL SELECT trim(tag, $WHITESPACE), completed_at FROM done_records
        ) WHERE label != '' GROUP BY label ORDER BY max(used) DESC, label
    """)
    fun used(): Flow<List<String>>

    @Query("SELECT * FROM done_records WHERE trim(tag, $WHITESPACE) = :label ORDER BY completed_at DESC, id")
    fun records(label: String): Flow<List<DoneRecord>>

    @Query("SELECT * FROM focus_sessions WHERE trim(tag, $WHITESPACE) = :label ORDER BY started_at DESC, ended_at DESC, id DESC")
    fun sessions(label: String): Flow<List<FocusSession>>

    @Query("""
        SELECT date_key AS dateKey, started_at AS start, ended_at AS time, tag, reflection AS text
        FROM focus_sessions WHERE trim(reflection, $WHITESPACE) != ''
        UNION ALL
        SELECT date_key, NULL, completed_at, CASE WHEN tag = '' THEN title ELSE tag END, feynman_reflection
        FROM done_records WHERE trim(feynman_reflection, $WHITESPACE) != ''
        ORDER BY time DESC
    """)
    fun journal(): Flow<List<JournalEntry>>

    @Query("SELECT * FROM hidden_tags ORDER BY tag")
    suspend fun all(): List<HiddenTag>

    @Upsert
    suspend fun save(rows: List<HiddenTag>)

    @Query("DELETE FROM hidden_tags")
    suspend fun clear()
}

data class JournalEntry(val dateKey: String, val start: Long?, val time: Long, val tag: String, val text: String)
