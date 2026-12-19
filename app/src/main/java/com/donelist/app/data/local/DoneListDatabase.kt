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
        DailySummary::class, StreakShieldLog::class, UnlockedLandmark::class, HiddenTag::class],
    version = 2,
    exportSchema = true
)
abstract class DoneListDatabase : RoomDatabase() {
    abstract fun habits(): HabitDao
    abstract fun doneRecords(): DoneRecordDao
    abstract fun focusSessions(): FocusSessionDao
    abstract fun dailySummaries(): DailySummaryDao
    abstract fun shieldLogs(): StreakShieldLogDao
    abstract fun landmarks(): LandmarkDao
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
