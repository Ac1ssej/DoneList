package com.donelist.app.data.local.prefs

import android.content.Context
import com.donelist.app.data.local.entity.FocusPlanLink
import android.os.SystemClock
import android.provider.Settings
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.donelist.app.domain.model.FocusMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

private val Context.activeFocus by preferencesDataStore("active_focus")

data class FocusTime(val elapsed: Long, val wall: Long, val boot: Int) {
    companion object {
        fun now(context: Context) = FocusTime(SystemClock.elapsedRealtime(), System.currentTimeMillis(),
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1))
    }
}

@Serializable
data class FocusCheckpoint(val planItemId: String, val seconds: Int)

@Serializable
data class ActiveFocus(
    val sessionId: String,
    val phase: Phase,
    val mode: FocusMode,
    val tag: String,
    val plannedSeconds: Int,
    val accumulatedSeconds: Int,
    val anchorElapsedMs: Long,
    val anchorWallMs: Long,
    val bootCount: Int,
    val isRunning: Boolean,
    val pauseCount: Int,
    val resetCount: Int,
    val startedAtWallMs: Long,
    val partialMs: Int = 0,
    val breakAfterFocus: Boolean = false,
    val planItemId: String? = null,
    val planMatchLocked: Boolean = false,
    val planItemIds: List<String> = emptyList(),
    val currentSegmentItemId: String? = null,
    val currentSegmentStartElapsedSec: Int = 0,
    val checkpoints: List<FocusCheckpoint> = emptyList(),
    val switchedInSession: Boolean = false,
    val extendingExisting: Boolean = false,
    val baseActualSeconds: Int = 0,
    val baseRevision: Long = 0,
    val baseLinks: List<FocusPlanLink> = emptyList()
) {
    fun referencedPlanItemIds() = (planItemIds + listOfNotNull(planItemId, currentSegmentItemId) +
        checkpoints.map { it.planItemId } + baseLinks.map { it.planItemId }).toSet()

    enum class Phase { FOCUS, BREAK }

    val expectedEndWallMs get() = anchorWallMs + (plannedSeconds - accumulatedSeconds) * 1000L - partialMs
    fun elapsedMs(now: FocusTime): Long {
        val delta = when {
            !isRunning -> 0L
            now.boot == bootCount && bootCount >= 0 -> now.elapsed - anchorElapsedMs
            else -> now.wall - anchorWallMs
        }
        return accumulatedSeconds * 1000L + partialMs + delta.coerceAtLeast(0)
    }
}

class ActiveFocusStore(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.activeFocus)
    private val session = stringPreferencesKey("session")
    private val resets = intPreferencesKey("resets")

    val data = store.data.map { row ->
        val raw = row[session] ?: return@map null
        val timer = Json.parseToJsonElement(raw).jsonObject
        val migrated = if (timer["mode"] == JsonPrimitive("POMODORO")) buildJsonObject {
            timer.forEach { (key, value) -> put(key, value) }
            put("mode", "COUNTDOWN")
            if ("breakAfterFocus" !in timer) put("breakAfterFocus", true)
        } else timer
        val value = Json.decodeFromJsonElement<ActiveFocus>(migrated)
        val id = value.planItemId
        if (id != null && value.planItemIds.isEmpty()) value.copy(planItemIds = listOf(id),
            currentSegmentItemId = id, currentSegmentStartElapsedSec = 0) else value
    }
    suspend fun current() = data.first()
    suspend fun pendingResets() = store.data.first()[resets] ?: 0

    suspend fun save(value: ActiveFocus?, pending: Int = 0) {
        store.edit {
            if (value == null) it.remove(session) else it[session] = Json.encodeToString(value)
            if (pending == 0) it.remove(resets) else it[resets] = pending
        }
    }
}
