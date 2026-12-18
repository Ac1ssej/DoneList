package com.donelist.app.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.donelist.app.data.ai.DeepSeekAiClient
import com.donelist.app.data.local.entity.Habit
import com.donelist.app.data.local.prefs.UserPreferences
import com.donelist.app.domain.model.AiMode
import com.donelist.app.ui.today.*
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun AiSettings(current: UserPreferences, vm: TodayViewModel, close: () -> Unit) {
    var online by remember { mutableStateOf(current.aiMode == AiMode.ONLINE_WITH_FALLBACK) }
    var url by remember { mutableStateOf(current.aiBaseUrl) }
    var model by remember { mutableStateOf(current.aiModel) }
    var key by remember { mutableStateOf(current.aiApiKey) }
    var result by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Habit?>(null) }
    val habits by vm.habits.collectAsState()
    val scope = rememberCoroutineScope()
    if (edit) {
        HabitEditor(selected, vm) { edit = false }
        return
    }
    val valid = url.trim().toHttpUrlOrNull()?.isHttps == true && model.isNotBlank()
    fun draft() = current.copy(aiBaseUrl = url.trim(), aiModel = model.trim(), aiApiKey = key.trim(),
        aiMode = if (online) AiMode.ONLINE_WITH_FALLBACK else AiMode.OFFLINE_ONLY)
    Sheet("设置与数据", close) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("优先使用在线 AI", Modifier.weight(1f), style = type.titleMedium)
            Switch(online, { online = it })
        }
        Text("未填 Key 或连接失败时，自动使用离线评估。", style = type.bodyMedium, color = palette.onSurfaceVariant)
        OutlinedTextField(url, {
            if (url.trimEnd('/') != it.trimEnd('/')) key = ""
            url = it
            result = ""
        }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("接口地址（HTTPS）") }, enabled = !testing)
        OutlinedTextField(model, { model = it; result = "" }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("模型") }, enabled = !testing)
        OutlinedTextField(key, { key = it; result = "" }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("API Key") }, visualTransformation = PasswordVisualTransformation(), enabled = !testing)
        if (result.isNotEmpty()) Text(result, style = type.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = {
                val config = draft()
                testing = true
                scope.launch {
                    try { result = DeepSeekAiClient({ config }).testConnection().message }
                    finally { testing = false }
                }
            }, enabled = valid && key.isNotBlank() && !testing) { Text(if (testing) "测试中…" else "测试连接") }
            Button(onClick = { vm.savePreferences(draft()); close() }, enabled = valid && !testing) { Text("保存设置") }
        }
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("长期习惯", Modifier.weight(1f), style = type.titleMedium)
            TextButton(onClick = { selected = null; edit = true }) { Text("新建习惯") }
        }
        habits.filterNot { it.isArchived }.forEach { habit ->
            OutlinedButton(onClick = { selected = habit; edit = true }, modifier = Modifier.fillMaxWidth()) {
                Text(habit.name, Modifier.weight(1f))
                Text("编辑")
            }
        }
    }
}
