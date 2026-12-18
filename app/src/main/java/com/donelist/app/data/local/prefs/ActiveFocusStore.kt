package com.donelist.app.data.local.prefs

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.donelist.app.domain.model.FocusMode
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.activeFocus by preferencesDataStore("active_focus")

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
    val startedAtWallMs: Long
) {
    enum class Phase { FOCUS, BREAK }
}

class ActiveFocusStore(context: Context) {
    private val store = context.activeFocus
    private val session = stringPreferencesKey("session")

    suspend fun current(): ActiveFocus? =
        store.data.first()[session]?.let { Json.decodeFromString<ActiveFocus>(it) }

    suspend fun save(value: ActiveFocus?) {
        store.edit {
            if (value == null) it.remove(session) else it[session] = Json.encodeToString(value)
        }
    }
}
