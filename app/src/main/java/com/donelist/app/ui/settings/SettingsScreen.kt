package com.donelist.app.ui.settings

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.donelist.app.data.backup.ImportMode
import com.donelist.app.data.local.entity.Habit
import com.donelist.app.data.local.prefs.UserPreferences
import com.donelist.app.ui.theme.PalettePicker
import com.donelist.app.ui.focus.MinutesDialog
import com.donelist.app.ui.today.*
import java.io.File
import java.time.*
import java.time.format.DateTimeFormatter

@Composable
fun SettingsScreen(prefs: UserPreferences, vm: TodayViewModel) {
    val context = LocalContext.current
    val info = remember { context.packageManager.getPackageInfo(context.packageName, 0) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        key(prefs.aiBaseUrl, prefs.aiModel, prefs.aiMode, prefs.aiApiKey) { AiSettings(prefs, vm) }
        Appearance(prefs, vm)
        Habits(vm)
        Backups(vm)
        Panel {
            Text("关于 DoneList", style = type.titleMedium)
            Text("${info.versionName}  ·  版本号 ${info.longVersionCode}\n${info.packageName}", style = type.bodyMedium)
            Text("相同包名、相同签名的新版可覆盖安装并保留数据。卸载会清除本地快照，换机或卸载前请导出 JSON 并妥善保留。",
                style = type.bodyMedium, color = palette.onSurfaceVariant)
        }
    }
}

@Composable
private fun Appearance(prefs: UserPreferences, vm: TodayViewModel) {
    var editing by remember { mutableStateOf<String?>(null) }
    Panel {
        Text("外观与专注", style = type.titleMedium)
        PalettePicker(prefs, vm)
        Text("日切时间（熬夜模式）", style = type.titleSmall)
        Choices(listOf("00:00（标准）", "01:00", "02:00", "03:00", "04:00"), prefs.dayCutoffHour) { hour ->
            vm.updatePreferences { it.copy(dayCutoffHour = hour) }
        }
        Text("午夜到日切前的记录算在前一天，专注以结束时间为准。修改后不影响历史记录。",
            style = type.bodySmall, color = palette.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("倒计时结束后提示休息", Modifier.weight(1f))
            Switch(prefs.countdownBreakReminder, { enabled -> vm.updatePreferences { it.copy(countdownBreakReminder = enabled) } })
        }
        listOf("默认专注时长" to prefs.defaultFocusMinutes, "休息时长" to prefs.pomodoroBreakMinutes).forEach { (name, value) ->
            Row(Modifier.fillMaxWidth().clickable { editing = name }.padding(vertical = 8.dp)) {
                Text(name, Modifier.weight(1f))
                Text("$value 分钟  ›", color = palette.primary, style = type.labelLarge)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("提醒声音", Modifier.weight(1f))
            Switch(prefs.focusSoundEnabled, { enabled -> vm.updatePreferences { it.copy(focusSoundEnabled = enabled) } })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("提醒震动", Modifier.weight(1f))
            Switch(prefs.focusVibrateEnabled, { enabled -> vm.updatePreferences { it.copy(focusVibrateEnabled = enabled) } })
        }
    }
    editing?.let { title ->
        val rest = title == "休息时长"
        MinutesDialog(title, if (rest) prefs.pomodoroBreakMinutes else prefs.defaultFocusMinutes, { editing = null }) { n ->
            vm.updatePreferences { if (rest) it.copy(pomodoroBreakMinutes = n) else it.copy(defaultFocusMinutes = n) }
        }
    }
}

@Composable
private fun Habits(vm: TodayViewModel) {
    val habits by vm.habits.collectAsState()
    var selected by remember { mutableStateOf<Habit?>(null) }
    if (habits.isEmpty()) return
    Panel {
        Text("历史习惯", style = type.titleMedium)
        habits.forEachIndexed { index, habit ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(habit.name + if (habit.isArchived) " · 已归档" else "", Modifier.weight(1f))
                listOf(-1, 1).forEach { offset ->
                    IconButton(onClick = { vm.submit { vm.done.moveHabit(habit.id, offset) } },
                        enabled = habits.getOrNull(index + offset)?.isArchived == habit.isArchived) {
                        if (offset < 0) Icon(Icons.Outlined.KeyboardArrowUp, "上移${habit.name}")
                        else Icon(Icons.Outlined.KeyboardArrowDown, "下移${habit.name}")
                    }
                }
                TextButton(onClick = { selected = habit }) { Text("编辑") }
            }
        }
    }
    selected?.let { HabitEditor(it, vm) { selected = null } }
}

@Composable
private fun Backups(vm: TodayViewModel) {
    val context = LocalContext.current
    val busy by vm.transferring.collectAsState()
    var confirmRecalc by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf<Uri?>(null) }
    val export = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri -> uri?.let { vm.transfer(it) } }
    val open = rememberLauncherForActivityResult(OpenDocument()) { source = it }
    val revision by vm.backup.snapshotRevision.collectAsState()
    val snapshots by produceState(emptyList<File>(), revision) { value = vm.backup.snapshots() }
    Panel {
        Text("数据备份与迁移", style = type.titleMedium)
        Text("导出与自动快照均不含 API Key。导入后若接口地址变化，本机 Key 将清空。", style = type.bodyMedium,
            color = palette.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(enabled = !busy, onClick = {
                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmm"))
                export.launch("DoneList_Backup_$stamp.json")
            }) { Text("导出 JSON") }
            OutlinedButton(enabled = !busy, onClick = { open.launch(arrayOf("application/json", "text/plain")) }) {
                Text("导入 JSON")
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        HorizontalDivider()
        Text("自动本地快照", style = type.titleMedium)
        Text("保留最近 7 份按日快照，以及导入前、重算前快照各 3 份。", style = type.bodyMedium, color = palette.onSurfaceVariant)
        if (snapshots.isEmpty()) Text("暂无快照", style = type.bodyMedium)
        snapshots.forEach { file ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(file.name, style = type.labelLarge)
                    val time = Instant.ofEpochMilli(file.lastModified()).atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                    Text("$time  ·  ${Formatter.formatFileSize(context, file.length())}", style = type.bodySmall,
                        color = palette.onSurfaceVariant)
                }
                TextButton(enabled = !busy, onClick = { source = Uri.fromFile(file) }) { Text("恢复") }
            }
        }
        HorizontalDivider()
        OutlinedButton({ confirmRecalc = true }, enabled = !busy) { Text("按 v3 重算历史行动力") }
    }
    if (confirmRecalc) AlertDialog(onDismissRequest = { confirmRecalc = false },
        title = { Text("按 v3 重算全部历史行动力？") },
        text = { Text("重算前会保存本地快照。历史分数可能变化，手写总结、护盾记录和已解锁地标都会保留。") },
        confirmButton = { Button({
            confirmRecalc = false
            vm.recalculateAllHistory()
        }, enabled = !busy) { Text("确认重算") } },
        dismissButton = { TextButton({ confirmRecalc = false }) { Text("取消") } })
    source?.let { uri ->
        fun apply(mode: ImportMode) {
            source = null
            vm.transfer(uri, mode)
        }
        AlertDialog(onDismissRequest = { source = null }, title = { Text("选择导入方式") },
            text = { Text("合并会补全备份中记录，已删除的内容也可能恢复。如需彻底还原请选完整覆盖。覆盖将替换本机全部记录，操作前会保留紧急快照。") },
            confirmButton = { Button(onClick = { apply(ImportMode.MERGE_BY_UUID) }) { Text("智能合并") } },
            dismissButton = { TextButton(onClick = { apply(ImportMode.REPLACE_ALL) }) { Text("完整覆盖", color = palette.error) } })
    }
}
