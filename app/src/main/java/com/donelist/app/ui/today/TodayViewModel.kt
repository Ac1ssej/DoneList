package com.donelist.app.ui.today

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.donelist.app.DoneListApplication
import com.donelist.app.data.local.prefs.UserPreferences
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

class TodayViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as DoneListApplication).container
    val done = container.done
    val preferences = container.preferences.data.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val habits = done.habits.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val messages = Channel<String>(Channel.BUFFERED)
    val notices = messages.receiveAsFlow()

    fun savePreferences(value: UserPreferences) = submit {
        container.preferences.update { current ->
            current.copy(aiMode = value.aiMode, aiBaseUrl = value.aiBaseUrl,
                aiModel = value.aiModel, aiApiKey = value.aiApiKey)
        }
    }

    fun submit(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                messages.send("操作未完成，请检查输入或存储空间")
            }
        }
    }
}
