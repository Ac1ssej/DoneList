package com.donelist.app.di

import android.content.Context
import androidx.room.InvalidationTracker
import androidx.room.Room
import com.donelist.app.data.ai.HybridAiRouter
import com.donelist.app.data.repository.DoneRepository
import com.donelist.app.domain.engine.RealtimeSummaryCoordinator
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
    private val ai = HybridAiRouter(preferences::current)
    private val summaries = RealtimeSummaryCoordinator(database, ai, scope)
    private val imports = BackupImportCoordinator(
        focusActive = { activeFocus.current() != null },
        cancelPendingTasks = ::cancelPendingTasks
    )
    val done = DoneRepository(database, ai, summaries, scope, imports.mutex)

    private suspend fun cancelPendingTasks() {
        done.cancelPending()
        summaries.cancelPending()
    }

    internal suspend fun close() {
        scope.coroutineContext.job.cancelAndJoin()
        database.close()
    }

    val backup = BackupRepository(
        database, preferences, context.filesDir, scope,
        imports,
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
