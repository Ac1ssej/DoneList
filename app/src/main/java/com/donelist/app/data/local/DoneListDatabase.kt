package com.donelist.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import com.donelist.app.data.local.dao.*
import com.donelist.app.data.local.entity.*

// Room's built-in enum converters persist the enum names as TEXT.
@Database(
    entities = [Habit::class, DoneRecord::class, FocusSession::class,
        DailySummary::class, StreakShieldLog::class],
    version = 1,
    exportSchema = true
)
abstract class DoneListDatabase : RoomDatabase() {
    abstract fun habits(): HabitDao
    abstract fun doneRecords(): DoneRecordDao
    abstract fun focusSessions(): FocusSessionDao
    abstract fun dailySummaries(): DailySummaryDao
    abstract fun shieldLogs(): StreakShieldLogDao
}
