package com.donelist.app.di

import android.content.Context
import androidx.room.Room
import androidx.glance.appwidget.updateAll
import com.donelist.app.data.local.prefs.FocusTime
import com.donelist.app.data.repository.FocusRepository
import com.donelist.app.service.remind
import com.donelist.app.service.updateTimer
import com.donelist.app.widget.DoneListWidget
import com.donelist.app.domain.engine.LogicalDay
import com.donelist.app.widget.DayCutoffReceiver
import com.donelist.app.data.ai.HybridAiRouter
import com.donelist.app.data.repository.DoneRepository
import com.donelist.app.domain.engine.RealtimeSummaryCoordinator
import com.donelist.app.data.backup.BackupImportCoordinator
import com.donelist.app.data.backup.BackupRepository
import com.donelist.app.data.local.DoneListDatabase
import com.donelist.app.data.local.MIGRATION_1_2
import com.donelist.app.data.local.MIGRATION_2_3
import com.donelist.app.data.local.MIGRATION_3_4
import com.donelist.app.data.repository.PlanRepository
import com.donelist.app.data.local.prefs.ActiveFocusStore
import com.donelist.app.data.local.prefs.UserPreferencesStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock

class AppContainer(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val database = Room.databaseBuilder(context, DoneListDatabase::class.java, "donelist.db")
        .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).build()
    val preferences = UserPreferencesStore(context)
    val activeFocus = ActiveFocusStore(context)
    val deepSeek = com.donelist.app.data.ai.DeepSeekAiClient(preferences::current)
    private val ai = HybridAiRouter(preferences::current, deepSeek)
    private val summaries = RealtimeSummaryCoordinator(database, ai, scope, ::onDataChanged)
    private val imports = BackupImportCoordinator(
        focusActive = { activeFocus.current() != null },
        cancelPendingTasks = ::cancelPendingTasks
    )
    val plans = PlanRepository(database, imports.mutex, { activeFocus.current()?.referencedPlanItemIds().orEmpty() },
        extendingSession = { activeFocus.current()?.takeIf { it.extendingExisting }?.sessionId }, onDataChanged = ::onDataChanged)
    val done = DoneRepository(database, ai, summaries, scope, imports.mutex, ::onDataChanged,
        cutoffHour = { preferences.current().dayCutoffHour })

    val focus = FocusRepository(database, activeFocus, imports.mutex, summaries, ai, scope,
        { FocusTime.now(context) }, context::updateTimer, { context.remind(it, preferences.current()) }, ::onDataChanged,
        cutoffHour = { preferences.current().dayCutoffHour })

    fun recoverTimer(visible: Boolean = false) = scope.launch { focus.recover(visible) }

    val widgetDay = MutableStateFlow("")

    fun refreshWidget() = scope.launch {
        val cutoff = preferences.current().dayCutoffHour
        widgetDay.value = LogicalDay.today(cutoff).toString()
        DayCutoffReceiver.schedule(context, cutoff)
        try {
            DoneListWidget().updateAll(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A missing or unavailable widget host must not interrupt a database write.
        }
    }

    private fun onDataChanged() {
        backup.scheduleAutoBackup()
        refreshWidget()
    }

    suspend fun recalculateAllHistory(): Int = withContext(Dispatchers.IO) {
        imports.mutex.withLock {
            check(!imports.focusActive()) { "请先结束或重置当前专注后再重算" }
            check(!focus.hasPendingWork() && !done.hasPendingWork()) { "AI 正在整理分析中，请稍候再试" }
            backup.writePreActionSnapshotUnlocked("pre_recalc_", 3)
            done.recalculateAllHistory()
        }
    }

    private suspend fun cancelPendingTasks() {
        done.cancelPending()
        focus.cancelPending()
        summaries.cancelPending()
    }

    internal suspend fun close() {
        scope.coroutineContext.job.cancelAndJoin()
        database.close()
    }

    val backup = BackupRepository(
        database, preferences, context.filesDir, scope,
        imports,
        appVersionName = requireNotNull(context.packageManager.getPackageInfo(context.packageName, 0).versionName),
        onImported = {
            focus.rating.value = null
            focus.offerBreak.value = false
            refreshWidget()
        }
    )

    init {
        preferences.data.map { it.copy(aiApiKey = "", lastAutoBackupDate = null) }
            .distinctUntilChanged().drop(1).onEach { onDataChanged() }.launchIn(scope)
    }
}
