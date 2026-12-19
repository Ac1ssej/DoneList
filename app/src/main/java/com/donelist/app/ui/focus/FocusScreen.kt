package com.donelist.app.ui.focus

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.donelist.app.data.local.entity.FocusSession
import com.donelist.app.data.local.prefs.*
import com.donelist.app.data.local.prefs.ActiveFocus.Phase
import com.donelist.app.domain.model.*
import com.donelist.app.ui.today.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val modes = listOf("倒计时", "番茄", "正计时")
private val flows = listOf("高效心流", "平稳投入", "略分散")

@Composable
internal fun MinutesDialog(title: String, initial: Int, close: () -> Unit, save: (Int) -> Unit) {
    var input by remember { mutableStateOf(initial.toString()) }
    val minutes = input.toIntOrNull()
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = {
        OutlinedTextField(input, { input = it }, singleLine = true, label = { Text("1～240 分钟") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }, confirmButton = {
        TextButton(onClick = { save(requireNotNull(minutes)); close() }, enabled = minutes != null && minutes in 1..240) {
            Text("确定")
        }
    }, dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

@Composable
fun FocusScreen(today: LocalDate, prefs: UserPreferences, vm: TodayViewModel) {
    val focus = vm.focus
    val active by focus.active.collectAsState(null)
    val rating by focus.rating.collectAsState()
    val offer by focus.offerBreak.collectAsState()
    val rows by remember(today) { vm.done.focus(today.toString()) }.collectAsState(emptyList())
    val summary by remember(today) { vm.done.summary(today.toString()) }.collectAsState(null)
    var editing by remember { mutableStateOf<FocusSession?>(null) }
    LaunchedEffect(focus) { focus.recover(visible = true) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Timer(active, prefs, vm) }
        if (offer && active == null) item {
            Panel {
                Text("休息 ${prefs.pomodoroBreakMinutes} 分钟，放松一下。")
                Row {
                    Button(onClick = { vm.submit {
                        focus.start(FocusMode.COUNTDOWN, prefs.pomodoroBreakMinutes.coerceIn(1, 240), "", Phase.BREAK)
                    } }) { Text("开始休息") }
                    TextButton(onClick = { focus.offerBreak.value = false }) { Text("跳过休息") }
                }
            }
        }
        rating?.let { row ->
            item {
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("刚才的专注如何？", Modifier.weight(1f), style = type.titleMedium)
                        TextButton(onClick = { focus.rating.value = null }) { Text("关闭") }
                    }
                    Choices(flows, row.flowState.ordinal) { vm.submit { focus.rate(row.id, FlowState.entries[it]) } }
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("今日独立专注流水", style = type.titleMedium)
                val eff = if (rows.isEmpty()) "—" else "${((summary?.focusEfficiency ?: 1.0) * 100).roundToInt()}%"
                Text("${rows.sumOf { it.actualSeconds.toLong() } / 60} 分钟  ·  ${rows.size} 次  ·  利用率 $eff",
                    style = type.labelLarge, color = palette.primary)
            }
        }
        items(rows, key = { it.id }) { row ->
            Panel({ editing = row }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(modes[row.mode.ordinal] + "  " + row.tag, Modifier.weight(1f), style = type.titleMedium)
                    Text(flows[row.flowState.ordinal], style = type.labelLarge, color = palette.primary)
                }
                Text("${time(row.startedAt)} – ${time(row.endedAt)}  ·  ${row.actualSeconds / 60} 分 ${row.actualSeconds % 60} 秒",
                    color = palette.onSurfaceVariant, style = type.bodyMedium)
            }
        }
    }
    editing?.let { row ->
        var confirm by remember { mutableStateOf(false) }
        Sheet("调整心流状态", { editing = null }) {
            Choices(flows, row.flowState.ordinal) {
                vm.submit { focus.rate(row.id, FlowState.entries[it]) }
                editing = null
            }
            TextButton(onClick = {
                if (confirm) {
                    vm.submit { focus.delete(row.id) }
                    editing = null
                } else confirm = true
            }) { Text(if (confirm) "确认删除本次专注" else "删除流水", color = palette.error) }
        }
    }
}

private fun time(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

@Composable
private fun Timer(timer: ActiveFocus?, prefs: UserPreferences, vm: TodayViewModel) {
    val focus = vm.focus
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    var mode by rememberSaveable { mutableStateOf(FocusMode.COUNTDOWN) }
    var minutes by rememberSaveable(prefs.defaultFocusMinutes) { mutableIntStateOf(prefs.defaultFocusMinutes.coerceIn(1, 240)) }
    var tag by rememberSaveable { mutableStateOf("") }
    var customize by remember { mutableStateOf(false) }
    var confirm by remember(timer?.sessionId) { mutableStateOf(false) }
    val rest = timer?.phase == Phase.BREAK
    val stopwatch = (timer?.mode ?: mode) == FocusMode.STOPWATCH
    val planned = timer?.plannedSeconds ?: if (stopwatch) 0 else minutes * 60
    LaunchedEffect(timer?.sessionId) {
        if (timer != null && !rest) {
            mode = timer.mode
            tag = timer.tag
            if (!stopwatch) minutes = planned / 60
        }
    }
    var elapsed by remember(timer) { mutableIntStateOf((timer?.elapsedMs(FocusTime.now(context)) ?: 0L).div(1000).toInt()) }
    LaunchedEffect(timer) {
        if (timer?.isRunning == true) while (true) {
            val ms = timer.elapsedMs(FocusTime.now(context))
            elapsed = (ms / 1000).toInt()
            if (planned > 0 && elapsed >= planned) {
                focus.recover()
                break
            }
            delay(1000 - ms % 1000)
        }
    }
    val seconds = if (stopwatch) elapsed else (planned - elapsed).coerceAtLeast(0)
    val canFinish = !rest && elapsed >= 60
    Panel {
        if (timer == null) Choices(modes, mode.ordinal) { mode = FocusMode.entries[it] }
        else Text(if (rest) "番茄休息" else modes[timer.mode.ordinal] + "  " + timer.tag,
            style = type.titleMedium, color = palette.primary)
        Box(Modifier.fillMaxWidth().height(224.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(progress = { if (stopwatch) (elapsed % 60) / 60f else seconds.toFloat() / planned },
                modifier = Modifier.size(216.dp), strokeWidth = 7.dp, strokeCap = StrokeCap.Round,
                trackColor = palette.surfaceVariant)
            val display = if (seconds < 3600) String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
                else String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
            Text(display, style = type.displayLarge, fontSize = if (seconds < 3600) 50.sp else 34.sp)
        }
        if (timer == null) {
            if (!stopwatch) {
                val presets = listOf(15, 25, 45, 60)
                Choices(presets.map { "${it}m" } + "自定义", presets.indexOf(minutes).let { if (it < 0) 4 else it }) {
                    if (it == 4) customize = true else minutes = presets[it]
                }
            }
            OutlinedTextField(tag, { tag = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("标签（选填）") })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                if (timer == null && Build.VERSION.SDK_INT >= 33 &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                vm.submit {
                    when {
                        timer == null -> focus.start(mode, minutes, tag, breakAfterFocus =
                            mode == FocusMode.POMODORO || prefs.countdownBreakReminder)
                        timer.isRunning -> focus.pause()
                        else -> focus.resume()
                    }
                }
            }, modifier = Modifier.weight(1f)) {
                Text(if (timer == null) "开始" else if (timer.isRunning) "暂停" else "继续")
            }
            OutlinedButton(onClick = { if (canFinish) confirm = true else vm.submit { focus.reset() } },
                enabled = timer != null) { Text("重置") }
        }
        if (canFinish) TextButton(onClick = { vm.submit { focus.finish() } }, modifier = Modifier.fillMaxWidth()) {
            Text("提前结束并记录")
        }
    }
    if (customize) MinutesDialog("自定义时长", minutes, { customize = false }) { minutes = it }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("保留这段专注吗？") },
        confirmButton = { TextButton(onClick = { vm.submit { focus.finish() } }) { Text("提前结束并记录") } },
        dismissButton = { TextButton(onClick = { vm.submit { focus.reset() } }) { Text("直接重置不记录") } })
}
