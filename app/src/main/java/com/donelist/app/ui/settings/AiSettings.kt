package com.donelist.app.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.donelist.app.data.local.prefs.UserPreferences
import com.donelist.app.domain.model.AiMode
import com.donelist.app.ui.today.*
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
fun AiSettings(current: UserPreferences, vm: TodayViewModel) {
    var online by remember { mutableStateOf(current.aiMode == AiMode.ONLINE_WITH_FALLBACK) }
    var url by remember { mutableStateOf(current.aiBaseUrl) }
    var model by remember { mutableStateOf(current.aiModel) }
    var key by remember { mutableStateOf(current.aiApiKey) }
    var result by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    val defaults = UserPreferences()
    var custom by remember { mutableStateOf(url != defaults.aiBaseUrl || model != defaults.aiModel) }
    val scope = rememberCoroutineScope()
    val valid = url.trim().toHttpUrlOrNull()?.isHttps == true && model.isNotBlank()
    fun draft() = current.copy(aiBaseUrl = url.trim(), aiModel = model.trim(), aiApiKey = key.trim(),
        aiMode = if (online) AiMode.ONLINE_WITH_FALLBACK else AiMode.OFFLINE_ONLY)
    Panel {
        Text("DeepSeek 与在线 AI", style = type.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("优先使用在线 AI", Modifier.weight(1f), style = type.titleMedium)
            Switch(online, { online = it })
        }
        Text("未填 Key 或连接失败时，自动使用离线评估。", style = type.bodyMedium, color = palette.onSurfaceVariant)
        if (!testing) Choices(listOf("DeepSeek 默认", "自定义 OpenAI 兼容"), if (custom) 1 else 0) {
            custom = it == 1
            if (!custom) {
                if (url != defaults.aiBaseUrl) key = ""
                url = defaults.aiBaseUrl
                model = defaults.aiModel
                result = ""
            }
        }
        OutlinedTextField(url, {
            if (url != it) key = ""
            custom = true
            url = it
            result = ""
        }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("接口地址（HTTPS）") }, enabled = !testing)
        if (url != current.aiBaseUrl) Text("接口地址已变更，旧 Key 已清除，请重新填写。", style = type.bodyMedium)
        OutlinedTextField(model, { model = it; custom = true; result = "" }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("模型") }, enabled = !testing)
        OutlinedTextField(key, { key = it; result = "" }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("API Key") }, visualTransformation = PasswordVisualTransformation(), enabled = !testing)
        val latest by vm.deepSeek.lastCall.collectAsState()
        latest?.let {
            val fallback = if (it.result != "成功" && it.type != "测试") "，已回退" else ""
            Text("最近一次 · ${it.type} · ${it.elapsedMs} ms · ${it.attempts} 次 · ${it.result}$fallback",
                color = palette.onSurfaceVariant, style = type.bodySmall)
        }
        if (result.isNotEmpty()) Text(result, style = type.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = {
                val config = draft()
                testing = true
                scope.launch {
                    try { result = vm.deepSeek.probe(config).message }
                    finally { testing = false }
                }
            }, enabled = valid && key.isNotBlank() && !testing) { Text(if (testing) "测试中…" else "测试连接") }
            Button(onClick = { vm.savePreferences(draft()) }, enabled = valid && !testing) { Text("保存设置") }
        }
    }
}
