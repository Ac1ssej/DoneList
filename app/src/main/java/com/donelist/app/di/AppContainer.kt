package com.donelist.app.di

import android.content.Context
import androidx.room.InvalidationTracker
import androidx.room.Room
import com.donelist.app.data.backup.BackupImportCoordinator
import com.donelist.app.data.backup.BackupRepository
import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.prefs.ActiveFocusStore
import com.donelist.app.data.local.prefs.UserPreferencesStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class AppContainer(context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val database = Room.databaseBuilder(context, DoneListDatabase::class.java, "donelist.db").build()
    val preferences = UserPreferencesStore(context)
    val activeFocus = ActiveFocusStore(context)
    val backup = BackupRepository(
        database, preferences, context.filesDir, scope,
        BackupImportCoordinator(focusActive = { activeFocus.current() != null }),
        appVersionName = requireNotNull(context.packageManager.getPackageInfo(context.packageName, 0).versionName)
    )

    init {
        database.invalidationTracker.addObserver(object : InvalidationTracker.Observer(
            "habits", "done_records", "focus_sessions", "daily_summaries", "streak_shield_logs"
        ) {
            override fun onInvalidated(tables: Set<String>) = backup.scheduleAutoBackup()
        })
        preferences.data.map { it.copy(aiApiKey = "", lastAutoBackupDate = null) }
            .distinctUntilChanged().drop(1).onEach { backup.scheduleAutoBackup() }.launchIn(scope)
    }
}
