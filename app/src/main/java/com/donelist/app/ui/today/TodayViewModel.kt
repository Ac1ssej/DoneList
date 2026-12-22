package com.donelist.app.ui.today

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.donelist.app.DoneListApplication
import com.donelist.app.data.backup.ImportMode
import com.donelist.app.data.local.prefs.UserPreferences
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

class TodayViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as DoneListApplication).container
    val plans = container.plans
    val catalog = plans.catalog.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val links = container.database.plans().observeLinks().map { rows -> rows.groupBy { it.sessionId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())
    fun weekSummaries(start: java.time.LocalDate) =
        container.database.dailySummaries().memories((0L..6L).map { start.plusDays(it).toString() })
    val deepSeek = container.deepSeek
    val done = container.done
    val focus = container.focus
    val backup = container.backup
    fun refreshWidget() = container.refreshWidget()
    fun updatePreferences(change: (UserPreferences) -> UserPreferences) = submit {
        container.preferences.update(change)
    }
    val preferences = container.preferences.data.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val habits = done.habits.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val messages = Channel<String>(Channel.BUFFERED)
    val notices = messages.receiveAsFlow()
    val transferring = MutableStateFlow(false)

    fun recalculateAllHistory() {
        if (!transferring.compareAndSet(false, true)) return
        submit {
            try {
                val days = container.recalculateAllHistory()
                messages.send("已按 v3 重算 $days 天行动力")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                messages.send(when (e.message) {
                    "请先结束或重置当前专注后再重算", "AI 正在整理分析中，请稍候再试" -> e.message!!
                    else -> "重算失败，请检查快照与存储空间"
                })
            } finally {
                transferring.value = false
            }
        }
    }

    fun transfer(uri: Uri, mode: ImportMode? = null) {
        if (!transferring.compareAndSet(false, true)) return
        submit {
            try {
                val message = withContext(Dispatchers.IO) {
                    val resolver = getApplication<Application>().contentResolver
                    if (mode == null) {
                        val json = backup.exportJson()
                        requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(json.toByteArray()) }
                        "备份已导出"
                    } else {
                        val json = requireNotNull(resolver.openInputStream(uri)).bufferedReader().use { it.readText() }
                        if (backup.importJson(json, mode)) "已导入，接口地址已变化，请重新填写 API Key" else "备份已导入"
                    }
                }
                messages.send(message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = when (e.message) {
                    "请先结束或重置当前专注后再导入", "请先升级新版 App 后再导入" -> e.message!!
                    else -> if (mode == null) "导出失败，请检查文件权限与存储空间" else "导入失败，请检查文件内容与读取权限"
                }
                messages.send(reason)
            } finally {
                transferring.value = false
            }
        }
    }

    fun savePreferences(value: UserPreferences) = submit {
        container.preferences.update { current ->
            current.copy(aiMode = value.aiMode, aiBaseUrl = value.aiBaseUrl,
                aiModel = value.aiModel, aiApiKey = value.aiApiKey)
        }
        messages.send("AI 设置已保存")
    }

    fun submit(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                messages.send(when (e.message) {
                    "请先结束或重置当前续时后再删除关联任务" -> e.message!!
                    else -> "操作未完成，请检查输入或存储空间"
                })
            }
        }
    }
}
