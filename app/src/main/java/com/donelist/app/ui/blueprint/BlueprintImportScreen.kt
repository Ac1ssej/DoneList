package com.donelist.app.ui.blueprint

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.donelist.app.data.local.entity.*
import com.donelist.app.data.repository.*
import com.donelist.app.domain.model.*
import com.donelist.app.ui.today.*
import java.time.LocalDate
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.*

private data class ImportEntry(val name: String, val preview: PlanPreview? = null, val error: String = "")

@Composable
fun BlueprintImportScreen(vm: TodayViewModel, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val queue = remember { mutableStateListOf<ImportEntry>() }
    var busy by remember { mutableStateOf(false) }
    var paste by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val prefs = vm.preferences.collectAsState().value ?: return
    var skip by remember { mutableStateOf(prefs.skipCompletedOnImport) }
    var version by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    val blocked = busy || refreshing
    val valid = queue.mapNotNull { it.preview }.filterNot { it.noOp }
    fun refresh(value: Boolean, message: String = "") {
        val request = ++version
        refreshing = true
        error = ""
        val entries = queue.toList()
        scope.launch {
            try {
                val updated = entries.map { entry ->
                    val doc = entry.preview?.document
                    if (doc == null) entry else entry.copy(preview = vm.plans.preview(doc, value))
                }
                if (version == request) {
                    queue.clear()
                    queue.addAll(updated)
                    error = message
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (request == version) error = "刷新失败，请重新切换开关后确认。"
            } finally {
                if (version == request) refreshing = false
            }
        }
    }
    val duplicates = valid.groupingBy { it.document.key }.eachCount().filterValues { it > 1 }.keys
    fun append(files: List<Uri?>, text: String = "") {
        busy = true
        scope.launch {
            try {
                for (uri in files) {
                    val index = queue.size + 1
                    queue += withContext(Dispatchers.IO) {
                        var name = uri?.lastPathSegment ?: "粘贴文本 $index"
                        try {
                            val raw = if (uri == null) text else {
                                val resolver = context.contentResolver
                                if (uri.scheme == "content") {
                                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                                        if (it.moveToFirst()) name = it.getString(0) ?: name
                                    }
                                }
                                requireNotNull(resolver.openInputStream(uri)) { "文件无法读取" }
                                    .bufferedReader().use { it.readText() }
                            }
                            ImportEntry(name, vm.plans.preview(PlanJsonParser.parse(raw), skip))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            ImportEntry(name, error = if (e is IllegalArgumentException) e.message ?: "内容格式无效" else "无法读取文件，请检查权限")
                        }
                    }
                }
            } finally { busy = false }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        if (files.isNotEmpty()) append(files)
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("不导入已完成任务", Modifier.weight(1f))
            Switch(skip, { value ->
                skip = value
                vm.updatePreferences { it.copy(skipCompletedOnImport = value) }
                refresh(value)
            }, Modifier.testTag("skipCompleted"), enabled = !busy)
        }
        OutlinedButton(onClick = { picker.launch(arrayOf("application/json","text/plain","*/*")) },
            enabled = !blocked, modifier = Modifier.fillMaxWidth()) { Text("选择 JSON 文件（可多选）") }
        Row {
            TextButton({ paste = true }, enabled = !blocked) { Text("粘贴文本") }
            TextButton({ context.copyPrompt() }) { Text("复制伴生提示词") }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (queue.isEmpty()) Text("每份文件对应一条轨道的一周。可以连续添加，核对后一起导入。", color = palette.onSurfaceVariant)
            queue.forEachIndexed { index, entry ->
                key(entry) {
                    var expanded by remember { mutableStateOf(false) }
                    Panel {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(entry.name, Modifier.weight(1f), style = type.titleSmall)
                            TextButton({ queue.removeAt(index) }, enabled = !blocked) { Text("移除") }
                        }
                        if (entry.error.isNotEmpty()) Text(entry.error, color = palette.error)
                        entry.preview?.let { preview ->
                            val doc = preview.document
                            val plan = doc.plan
                            if (doc.key in duplicates) Surface(color = androidx.compose.ui.graphics.Color(0xffffe7a8),
                                contentColor = androidx.compose.ui.graphics.Color(0xff594000), shape = MaterialTheme.shapes.small) {
                                Text("同轨同周重复，请移除一份", Modifier.padding(8.dp))
                            }
                            Text(plan.sourceLabel + " · " + if (preview.original == null) "新建轨道" else "更新已有轨道",
                                style = type.titleMedium)
                            Text("${plan.weekStart} – ${plan.weekEnd}  ${plan.weekTheme}")
                            Text("新增 ${preview.insert} · 原地更新 ${preview.update} · 跳过已完成 ${preview.skippedCompleted} · 归档 ${preview.archive.size} · 移除 ${preview.remove.size}",
                                color = palette.primary, style = type.bodyMedium)
                            if (preview.noOp) Text("无有效任务，无需导入此轨道", style = type.labelMedium)
                            TextButton({ expanded = !expanded }) { Text(if (expanded) "收起任务" else "查看全部任务（${doc.items.size}）") }
                            if (expanded) doc.items.forEach {
                                Text(it.label, style = type.titleSmall)
                                Text("${it.statusText} · ${energyNames[it.energyLevel.ordinal]} · 难度 ${it.difficultyAnchor} · ${it.substeps.size} 步",
                                    style = type.bodySmall)
                            }
                        }
                    }
                }
            }
        }
        if (blocked) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (queue.any { it.preview == null }) Text("仅导入有效文件，错误项将跳过。", style = type.bodySmall)
        if (error.isNotBlank()) Text(error, color = palette.error)
        val upToDate = queue.all { it.preview == null || it.preview.skipCompleted == skip }
        Button(onClick = {
            if (busy || refreshing || valid.any { it.skipCompleted != skip }) return@Button
            busy = true
            scope.launch {
                try {
                    vm.plans.commit(valid)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    refresh(skip, "导入未完成，已刷新预览。请核对差异和可用空间后再确认。")
                    return@launch
                } finally { busy = false }
                withContext(Dispatchers.Main.immediate) { close() }
            }
        }, enabled = !blocked && upToDate && valid.isNotEmpty() && duplicates.isEmpty(), modifier = Modifier.fillMaxWidth()) {
            Text("确认导入（${valid.size} 份轨道）")
        }
    }
    if (paste) {
        var text by remember { mutableStateOf("") }
        Sheet("粘贴伴生 JSON", { paste = false }) {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().testTag("planJson"), minLines = 5, maxLines = 10)
            Button({ append(listOf(null), text); paste = false }, enabled = text.isNotBlank()) { Text("加入队列") }
        }
    }
}
