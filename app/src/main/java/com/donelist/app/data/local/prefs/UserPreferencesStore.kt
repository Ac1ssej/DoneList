package com.donelist.app.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.donelist.app.domain.model.AiMode
import com.donelist.app.domain.model.ColorPalette
import com.donelist.app.domain.model.ThemeMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.preferences by preferencesDataStore("user_preferences")

@Serializable
data class UserPreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val aiMode: AiMode = AiMode.ONLINE_WITH_FALLBACK,
    val aiBaseUrl: String = "https://api.deepseek.com",
    val aiModel: String = "deepseek-flash",
    @Transient val aiApiKey: String = "",
    val defaultFocusMinutes: Int = 25,
    val pomodoroBreakMinutes: Int = 5,
    val focusSoundEnabled: Boolean = true,
    val focusVibrateEnabled: Boolean = true,
    val lastAutoBackupDate: String? = null,
    val colorPalette: ColorPalette = ColorPalette.EMERALD,
    val countdownBreakReminder: Boolean = false,
    val dayCutoffHour: Int = 0,
    val hideCompletedBlueprint: Boolean = false,
    val skipCompletedOnImport: Boolean = false
)

class UserPreferencesStore(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.preferences)

    private val settings = stringPreferencesKey("settings")
    private val apiKey = stringPreferencesKey("ai_api_key")
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    private fun read(row: Preferences): UserPreferences {
        val prefs = row[settings]?.let { json.decodeFromString<UserPreferences>(it) } ?: UserPreferences()
        return prefs.copy(aiApiKey = row[apiKey].orEmpty())
    }

    val data = store.data.map(::read)
    suspend fun current() = data.first()

    suspend fun update(transform: (UserPreferences) -> UserPreferences) {
        store.edit { row ->
            val value = transform(read(row))
            row[settings] = json.encodeToString(value)
            if (value.aiApiKey.isEmpty()) row.remove(apiKey) else row[apiKey] = value.aiApiKey
        }
    }

    suspend fun restore(imported: UserPreferences): Boolean {
        var endpointChanged = false
        update { current ->
            endpointChanged = current.aiBaseUrl != imported.aiBaseUrl
            imported.copy(aiApiKey = if (endpointChanged) "" else current.aiApiKey)
        }
        return endpointChanged
    }
}
