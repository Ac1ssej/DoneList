package com.donelist.app.data.local

import androidx.room.Database
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.RoomDatabase
import com.donelist.app.data.local.dao.*
import com.donelist.app.data.local.entity.*

// Room's built-in enum converters persist the enum names as TEXT.
@Database(
    entities = [Habit::class, DoneRecord::class, FocusSession::class,
        DailySummary::class, StreakShieldLog::class, UnlockedLandmark::class, HiddenTag::class,
        WeeklyPlan::class, PlanItem::class, FocusPlanLink::class],
    version = 4,
    exportSchema = true
)
abstract class DoneListDatabase : RoomDatabase() {
    abstract fun habits(): HabitDao
    abstract fun doneRecords(): DoneRecordDao
    abstract fun focusSessions(): FocusSessionDao
    abstract fun dailySummaries(): DailySummaryDao
    abstract fun shieldLogs(): StreakShieldLogDao
    abstract fun landmarks(): LandmarkDao
    abstract fun plans(): PlanDao
    abstract fun tags(): TagHistoryDao
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) = with(db) {
        execSQL("ALTER TABLE focus_sessions ADD COLUMN reflection TEXT NOT NULL DEFAULT ''")
        execSQL("ALTER TABLE focus_sessions ADD COLUMN ai_intensity REAL NOT NULL DEFAULT 1.0")
        execSQL("ALTER TABLE focus_sessions ADD COLUMN ai_intensity_reason TEXT NOT NULL DEFAULT ''")
        execSQL("ALTER TABLE focus_sessions ADD COLUMN intensity_locked INTEGER NOT NULL DEFAULT 0")
        execSQL("ALTER TABLE focus_sessions ADD COLUMN source TEXT NOT NULL DEFAULT 'TIMER'")
        execSQL("ALTER TABLE focus_sessions ADD COLUMN extraction_status TEXT NOT NULL DEFAULT 'NONE'")
        execSQL("ALTER TABLE focus_sessions ADD COLUMN revision INTEGER NOT NULL DEFAULT 1")
        execSQL("UPDATE focus_sessions SET mode = 'COUNTDOWN' WHERE mode = 'POMODORO'")
        execSQL("ALTER TABLE done_records ADD COLUMN tag TEXT NOT NULL DEFAULT ''")
        execSQL("ALTER TABLE done_records ADD COLUMN source_focus_id TEXT DEFAULT NULL")
        execSQL("ALTER TABLE done_records ADD COLUMN is_ai_extracted INTEGER NOT NULL DEFAULT 0")
        execSQL("ALTER TABLE done_records ADD COLUMN user_edited INTEGER NOT NULL DEFAULT 0")
        execSQL("""UPDATE done_records SET tag = COALESCE(
            (SELECT name FROM habits WHERE id = done_records.habit_id), '') WHERE habit_id IS NOT NULL""")
        execSQL("CREATE INDEX IF NOT EXISTS idx_done_source_focus ON done_records(source_focus_id)")
        execSQL("""CREATE TABLE IF NOT EXISTS unlocked_landmarks (
            node_id TEXT NOT NULL PRIMARY KEY, unlocked_at INTEGER NOT NULL,
            xp_snapshot INTEGER NOT NULL, focus_minutes_snapshot INTEGER NOT NULL, cost_stamps INTEGER NOT NULL)""")
        execSQL("CREATE TABLE IF NOT EXISTS hidden_tags (tag TEXT NOT NULL PRIMARY KEY, hidden_at INTEGER NOT NULL)")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) = with(db) {
        execSQL("""
            CREATE TABLE IF NOT EXISTS weekly_plans (
                id TEXT NOT NULL PRIMARY KEY,
                source_key TEXT NOT NULL,
                source_label TEXT NOT NULL,
                week_start TEXT NOT NULL,
                week_end TEXT NOT NULL,
                week_theme TEXT NOT NULL DEFAULT '',
                weekly_context TEXT NOT NULL DEFAULT '',
                total_budget_minutes INTEGER DEFAULT NULL,
                raw_json TEXT NOT NULL DEFAULT '',
                is_manual INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )""")
        execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_plan_source_week ON weekly_plans(source_key, week_start)")
        execSQL("CREATE INDEX IF NOT EXISTS idx_plan_week_range ON weekly_plans(week_start, week_end)")
        execSQL("""
            CREATE TABLE IF NOT EXISTS plan_items (
                id TEXT NOT NULL PRIMARY KEY,
                plan_id TEXT NOT NULL,
                code TEXT NOT NULL,
                group_name TEXT NOT NULL DEFAULT '',
                title TEXT NOT NULL,
                tag TEXT NOT NULL DEFAULT '',
                priority TEXT NOT NULL DEFAULT 'NORMAL',
                energy_level TEXT NOT NULL DEFAULT 'MEDIUM',
                estimated_minutes INTEGER NOT NULL DEFAULT 60,
                difficulty_anchor REAL NOT NULL DEFAULT 1.0,
                difficulty_context TEXT NOT NULL DEFAULT '',
                substeps_json TEXT NOT NULL DEFAULT '[]',
                done_criteria TEXT NOT NULL DEFAULT '',
                suggested_window TEXT NOT NULL DEFAULT '',
                external_status TEXT NOT NULL DEFAULT 'PENDING',
                external_note TEXT NOT NULL DEFAULT '',
                is_archived INTEGER NOT NULL DEFAULT 0,
                sort_order INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )""")
        execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_plan_item_plan_code ON plan_items(plan_id, code)")
        execSQL("CREATE INDEX IF NOT EXISTS idx_plan_item_plan_order ON plan_items(plan_id, sort_order)")
        execSQL("ALTER TABLE focus_sessions ADD COLUMN plan_item_id TEXT DEFAULT NULL")
        execSQL("ALTER TABLE focus_sessions ADD COLUMN matched_substeps_json TEXT NOT NULL DEFAULT '[]'")
        execSQL("ALTER TABLE focus_sessions ADD COLUMN plan_match_locked INTEGER NOT NULL DEFAULT 0")
        execSQL("CREATE INDEX IF NOT EXISTS idx_focus_plan_item ON focus_sessions(plan_item_id)")
        execSQL("ALTER TABLE done_records ADD COLUMN plan_item_id TEXT DEFAULT NULL")
        execSQL("ALTER TABLE done_records ADD COLUMN matched_substeps_json TEXT NOT NULL DEFAULT '[]'")
        execSQL("CREATE INDEX IF NOT EXISTS idx_done_plan_item ON done_records(plan_item_id)")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) = with(db) {
        execSQL("""CREATE TABLE IF NOT EXISTS focus_plan_links (
                session_id TEXT NOT NULL,
                plan_item_id TEXT NOT NULL,
                allocated_seconds INTEGER NOT NULL,
                matched_substeps_json TEXT NOT NULL DEFAULT '[]',
                allocation_source TEXT NOT NULL DEFAULT 'WEIGHTED',
                sort_order INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (session_id, plan_item_id)
            )""")
        execSQL("""CREATE INDEX IF NOT EXISTS idx_focus_plan_links_item ON focus_plan_links(plan_item_id)""")
        execSQL("""ALTER TABLE done_records ADD COLUMN plan_match_locked INTEGER NOT NULL DEFAULT 0""")
        execSQL("""INSERT OR IGNORE INTO focus_plan_links (
                session_id, plan_item_id, allocated_seconds, matched_substeps_json, allocation_source, sort_order
            )
            SELECT id, plan_item_id, actual_seconds, matched_substeps_json, 'WEIGHTED', 0
            FROM focus_sessions
            WHERE plan_item_id IS NOT NULL""")
    }
}
