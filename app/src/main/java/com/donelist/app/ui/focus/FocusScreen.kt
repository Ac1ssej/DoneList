package com.donelist.app.ui.focus

import android.Manifest
import android.widget.Toast
import com.donelist.app.ui.navigation.FocusPrefill
import kotlinx.coroutines.flow.first
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import com.donelist.app.domain.engine.LogicalDay
import com.donelist.app.domain.engine.ActionScoreEngine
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
import com.donelist.app.data.local.entity.*
import com.donelist.app.ui.blueprint.*
import com.donelist.app.data.local.prefs.*
import com.donelist.app.data.local.prefs.ActiveFocus.Phase
import com.donelist.app.domain.model.*
import com.donelist.app.ui.today.*
import java.time.*
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val modes = listOf("倒计时", "正计时")
private val flows = listOf("高效心流", "平稳投入", "略分散")

@Composable
internal fun MinutesDialog(title: String, initial: Int, close: () -> Unit, max: Int = 240, save: (Int) -> Unit) {
    var input by remember { mutableStateOf(initial.toString()) }
    val minutes = input.toIntOrNull()
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = {
        OutlinedTextField(input, { input = it }, singleLine = true, label = { Text("1～$max 分钟") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    }, confirmButton = {
        TextButton(onClick = { save(requireNotNull(minutes)); close() }, enabled = minutes != null && minutes in 1..max) {
            Text("确定")
        }
    }, dismissButton = { TextButton(onClick = close) { Text("取消") } })
}

@Composable
fun FocusScreen(today: LocalDate, prefs: UserPreferences, vm: TodayViewModel,
                prefill: FocusPrefill? = null, onPrefillConsumed: () -> Unit = {}) {
    val focus = vm.focus
    val active by focus.active.collectAsState(null)
    val rating by focus.rating.collectAsState()
    val offer by focus.offerBreak.collectAsState()
    val rows by remember(today) { vm.done.focus(today.toString()) }.collectAsState(emptyList())
    val summary by remember(today) { vm.done.summary(today.toString()) }.collectAsState(null)
    var manual by remember { mutableStateOf(false) }
    LaunchedEffect(focus) { focus.recover(visible = true) }
    val list = rememberLazyListState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val draftTag = rememberSaveable { mutableStateOf("") }
    val draftIds = rememberSaveable { mutableStateOf(emptyList<String>()) }
    val draftLock = rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(prefill?.seq) {
        val event = prefill ?: return@LaunchedEffect
        if (focus.active.first() == null) {
            draftIds.value = listOf(event.item.id)
            draftTag.value = event.item.tag
            draftLock.value = true
        } else {
            Toast.makeText(context, "请先结束当前专注", Toast.LENGTH_SHORT).show()
        }
        scope.launch { list.animateScrollToItem(0) }
        onPrefillConsumed()
    }
    LaunchedEffect(rating?.id) { if (rating != null) list.animateScrollToItem(0) }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(today.toString(), Modifier.weight(1f), style = type.labelLarge, color = palette.onSurfaceVariant)
                TextButton(onClick = { manual = true }) { Text("＋ 补录") }
            }
            AnimatedVisibility(rating != null) {
                rating?.let { key(it.id) { ReflectionPrompt(it, vm) } }
            }
            AnimatedVisibility(offer && active == null) {
                Column(Modifier.padding(top = 10.dp)) {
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
            }
        }
        item { Timer(active, prefs, vm, today, draftTag, draftIds, draftLock) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("今日独立专注流水", style = type.titleMedium)
                val eff = if (rows.isEmpty()) "—" else "${((summary?.focusEfficiency ?: 1.0) * 100).roundToInt()}%"
                Text("${rows.sumOf { it.actualSeconds.toLong() } / 60} 分钟  ·  ${rows.size} 次  ·  利用率 $eff",
                    style = type.labelLarge, color = palette.primary)
            }
        }
        items(rows, key = { it.id }) { row -> FocusCard(row, vm) }
    }
    if (manual) ManualSessionSheet(today, vm) { manual = false }
}

@Composable
internal fun ReflectionField(text: String, change: (String) -> Unit) {
    OutlinedTextField(text, change, Modifier.fillMaxWidth().testTag("reflection"), minLines = 3, maxLines = 7,
        label = { Text("心得感受") }, placeholder = { Text("写任务编号或标题和具体进展，例如「完成 LA-3 参数讨论」") })
}

@Composable
private fun ReflectionPrompt(row: FocusSession, vm: TodayViewModel) {
    var text by rememberSaveable { mutableStateOf(row.reflection) }
    var state by rememberSaveable { mutableIntStateOf(-1) }
    val focus = vm.focus
    val links = vm.links.collectAsState().value[row.id].orEmpty()
    val items = vm.catalog.collectAsState().value?.second.orEmpty()
    val original = remember(row.id, row.revision, links) { links.associate { it.planItemId to it.allocatedSeconds } }
    var values by remember(row.id, row.revision, links) { mutableStateOf(original) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val pending = links.mapNotNull { link -> items.find { it.id == link.planItemId &&
        !it.isArchived && it.externalStatus == PlanItemStatus.PENDING } }
    var checked by rememberSaveable(row.id) { mutableStateOf(emptyList<String>()) }
    val done = pending.map { it.id }.filter { it in checked }
    Panel {
        Text("刚才这段专注怎么样？", style = type.titleMedium)
        if (row.mode == FocusMode.COUNTDOWN && row.source == FocusSource.TIMER) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                for (minutes in listOf(10, 15)) {
                    TextButton({ vm.submit { check(focus.extendSession(row.id, minutes)) } },
                        enabled = row.actualSeconds + minutes * 60 <= 28800) { Text("趁热续时 +${minutes}m") }
                }
            }
        }
        SessionPlan(row, vm)
        if (links.size >= 2) AllocationControls(row.actualSeconds, items, values) { values = it }
        pending.forEach { item ->
            val marked = item.id in checked
            Row(Modifier.fillMaxWidth().clickable {
                checked = if (marked) checked - item.id else checked + item.id
            }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(marked, null)
                Text("标记「${item.label}」已完成")
            }
        }
        ReflectionField(text) { text = it }
        Choices(flows, state) { state = if (it == state) -1 else it }
        Text("不选则由 AI 评估，手选后锁定强度。", style = type.bodySmall, color = palette.onSurfaceVariant)
        if (failed) Text("保存失败，专注可能已更新或正在续时。请核对后重试。", color = palette.error)
        Button(onClick = {
            val choice = FlowState.entries.getOrNull(state)
            val allocations = values.takeIf { it != original }
            val reflection = text.trim().ifBlank { null }
            saving = true
            vm.submit {
                try {
                    failed = !focus.commitReflectionPrompt(row.id, row.revision, allocations, done, choice, reflection)
                    if (!failed && focus.rating.value?.id == row.id) focus.rating.value = null
                } finally {
                    saving = false
                }
            }
        }, enabled = !saving && (values != original || text.isNotBlank() || state >= 0 || done.isNotEmpty()),
            modifier = Modifier.fillMaxWidth()) {
            Text(if (text.isBlank()) "保存状态" else "保存并 AI 整理")
        }
        TextButton(onClick = { focus.rating.value = null }, enabled = !saving) { Text("暂不写心得") }
    }
}

@Composable
internal fun FocusCard(row: FocusSession, vm: TodayViewModel) {
    var edit by remember { mutableStateOf(false) }
    val mode = if (row.source == FocusSource.MANUAL) "补录" else modes[row.mode.ordinal]
    val intensity = ActionScoreEngine.intensity(row)
    val range = LogicalDay.formatTimeRange(row.dateKey, row.startedAt, row.endedAt)
    Panel({ edit = true }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(range, Modifier.weight(1f), style = type.titleMedium)
            BadgeText(mode)
        }
        Text(listOf(row.tag, "${row.actualSeconds / 60} 分 ${row.actualSeconds % 60} 秒",
            "强度 ${intensity.fixed()}×" + if (row.intensityLocked) " · 已锁定" else "")
            .filter(String::isNotBlank).joinToString("  ·  "), color = palette.primary, style = type.labelLarge)
        SessionPlan(row, vm)
        if (row.reflection.isNotBlank()) Text(row.reflection, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (row.aiIntensityReason.isNotBlank()) Text(row.aiIntensityReason, color = palette.onSurfaceVariant, style = type.bodySmall)
        when (row.extractionStatus) {
            ExtractionStatus.PENDING -> {
                Text("正在整理心得…", style = type.labelMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
            }
            ExtractionStatus.FAILED -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("已保留离线成果", Modifier.weight(1f), style = type.bodySmall)
                TextButton(onClick = { vm.submit { check(vm.focus.retryAnalysis(row.id)) } }) { Text("重试") }
            }
            else -> Unit
        }
    }
    if (edit) {
        var reflection by rememberSaveable { mutableStateOf(row.reflection) }
        var manual by remember { mutableStateOf<Double?>(null) }
        var confirm by remember { mutableStateOf(false) }
        Sheet("编辑专注 · $range", { edit = false }) {
            SessionPlan(row, vm)
            AllocationEditor(row, vm)
            ReflectionField(reflection) { reflection = it }
            val value = manual ?: intensity
            Text("强度  ${value.fixed()}×   ·   拖动后锁定", style = type.labelLarge)
            Slider(value.toFloat(), { manual = (it * 100).roundToInt() / 100.0 }, valueRange = 0.65f..1.35f)
            Button(onClick = {
                edit = false
                if (vm.focus.rating.value?.id == row.id) vm.focus.rating.value = null
                vm.submit {
                    manual?.let { vm.focus.updateIntensity(row.id, it) }
                    if (reflection != row.reflection) vm.focus.saveReflection(row.id, reflection.trim())
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("保存修改") }
            TextButton(onClick = {
                if (confirm) { edit = false; vm.submit { vm.focus.delete(row.id) } }
                else confirm = true
            }) { Text(if (confirm) "确认删除本次专注" else "删除专注", color = palette.error) }
        }
    }
}

@Composable
private fun Timer(timer: ActiveFocus?, prefs: UserPreferences, vm: TodayViewModel, today: LocalDate,
                  draftTag: MutableState<String>, draftIds: MutableState<List<String>>, draftLock: MutableState<Boolean>) {
    val focus = vm.focus
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    var mode by rememberSaveable { mutableStateOf(FocusMode.COUNTDOWN) }
    var minutes by rememberSaveable(prefs.defaultFocusMinutes) { mutableIntStateOf(prefs.defaultFocusMinutes.coerceIn(1, 240)) }
    var tag by draftTag
    var planIds by draftIds
    var locked by draftLock
    var customize by remember { mutableStateOf(false) }
    var confirm by remember(timer?.sessionId) { mutableStateOf(false) }
    val rest = timer?.phase == Phase.BREAK
    val stopwatch = (timer?.mode ?: mode) == FocusMode.STOPWATCH
    val planned = timer?.plannedSeconds ?: if (stopwatch) 0 else minutes * 60
    LaunchedEffect(timer?.sessionId) {
        if (timer != null && !rest) {
            mode = timer.mode
            tag = timer.tag
            planIds = emptyList()
            locked = false
            if (!stopwatch && !timer.extendingExisting) minutes = (planned / 60).coerceIn(1, 240)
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
    val canFinish = !rest && elapsed >= 60 && elapsed > (timer?.baseActualSeconds ?: 0)
    Panel {
        if (timer == null) Segments(modes, mode.ordinal) { mode = FocusMode.entries[it] }
        else Text(if (rest) "休息中" else modes[timer.mode.ordinal] + "  " + timer.tag,
            style = type.titleMedium, color = palette.primary)
        Box(Modifier.fillMaxWidth().height(224.dp), contentAlignment = Alignment.Center) {
            if (timer?.isRunning == true) {
                val pulse = rememberInfiniteTransition(label = "呼吸").animateFloat(0f, 1f,
                    infiniteRepeatable(tween(2400), RepeatMode.Reverse), label = "外缘")
                val ink = palette.primary
                Canvas(Modifier.size(224.dp)) {
                    drawCircle(Brush.radialGradient(0.72f to Color.Transparent,
                        0.91f to ink.copy(alpha = 0.12f + pulse.value * 0.25f), 1f to Color.Transparent,
                        radius = size.minDimension / 2))
                }
            }
            CircularProgressIndicator(progress = { if (stopwatch) (elapsed % 60) / 60f else seconds.toFloat() / planned },
                modifier = Modifier.size(216.dp), strokeWidth = 7.dp, strokeCap = StrokeCap.Round,
                trackColor = palette.surfaceVariant)
            val display = if (seconds < 3600) String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
                else String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
            Text(display, style = type.displayLarge, fontSize = if (seconds < 3600) 50.sp else 34.sp)
        }
        if (timer != null && !rest) Checkpoint(timer, today, vm)
        if (stopwatch) {
            val prompt = when {
                timer == null -> "正计时满 1 分钟后计入专注记录"
                elapsed < 60 -> "还差 ${60 - elapsed} 秒计入有效专注"
                else -> "已达计入阈值，可随时结束并记录"
            }
            Text(prompt, Modifier.align(Alignment.CenterHorizontally), style = type.bodyMedium, color = palette.primary)
        }
        if (timer == null) {
            if (!stopwatch) {
                val presets = listOf(15, 25, 45, 60)
                Choices(presets.map { "${it}m" } + "自定义", presets.indexOf(minutes).let { if (it < 0) 4 else it }) {
                    if (it == 4) customize = true else minutes = presets[it]
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("结束后提示休息（${prefs.pomodoroBreakMinutes} 分钟）", Modifier.weight(1f), style = type.bodyMedium)
                    Switch(prefs.countdownBreakReminder, { enabled ->
                        vm.updatePreferences { it.copy(countdownBreakReminder = enabled) }
                    }, Modifier.testTag("breakReminder"))
                }
            }
            TagField(tag, vm) { tag = it }
            PlanMultiChoice(today, vm, planIds, locked) { items, lock ->
                planIds = items.map { it.id }
                locked = lock
                if (tag.isBlank()) tag = items.firstOrNull()?.tag.orEmpty()
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                if (timer == null && Build.VERSION.SDK_INT >= 33 &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                vm.submit {
                    when {
                        timer == null -> focus.start(mode, minutes, tag, breakAfterFocus = prefs.countdownBreakReminder,
                            planItemIds = planIds, planMatchLocked = locked)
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

@Composable
private fun Checkpoint(timer: ActiveFocus, today: LocalDate, vm: TodayViewModel) {
    val catalog by vm.catalog.collectAsState()
    val (plans, items) = catalog ?: return
    val current = items.find { it.id == timer.currentSegmentItemId }
    var switching by remember(timer.sessionId) { mutableStateOf(false) }
    var target by remember(timer.sessionId, timer.currentSegmentItemId) { mutableStateOf<PlanItem?>(null) }
    val pending = current != null && !current.isArchived && current.externalStatus == PlanItemStatus.PENDING
    fun switch(item: PlanItem, mark: Boolean = false) {
        target = null
        vm.submit { check(vm.focus.switchCheckpoint(item.id, mark)) }
    }
    fun request(item: PlanItem) {
        if (pending) target = item else switch(item)
    }
    if (timer.planItemIds.size >= 2) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (id in timer.planItemIds) {
                val item = items.find { it.id == id && !it.isArchived } ?: continue
                val selected = item.id == current?.id
                FilterChip(selected, { request(item) }, modifier = Modifier.testTag("switch-$id"), enabled = !selected,
                    colors = FilterChipDefaults.filterChipColors(disabledSelectedContainerColor = palette.primaryContainer),
                    label = { Text((if (selected) "● " else "") + item.label, Modifier.widthIn(max = 180.dp),
                        color = if (selected) palette.primary else palette.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
            if (timer.planItemIds.size < 5) AssistChip({ switching = true }, label = { Text("＋ 追加") })
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(current?.label ?: "尚未指定当前项", Modifier.weight(1f), style = type.titleSmall)
            AssistChip({ switching = true }, label = { Text("切任务") })
        }
    }
    if (switching) {
        val planIds = plans.filter { today.toString() in it.weekStart..it.weekEnd }.map { it.id }
        val options = items.filter { !it.isArchived && it.planId in planIds && it.id !in timer.planItemIds }
        if (timer.planItemIds.size >= 2) {
            PlanPicker(plans, options, emptyList(), single = true, allowAuto = false,
                close = { switching = false }, switching = true) { rows, _ -> request(rows.single()) }
        } else Sheet("切任务", { switching = false }) {
            var mark by remember { mutableStateOf(false) }
            if (options.isEmpty()) Text("本周还没有可切换的计划项")
            options.forEach { item ->
                TextButton({ switching = false; switch(item, mark) }, Modifier.testTag("switch-${item.id}")) {
                    Text(item.label)
                }
            }
            if (pending) Row(Modifier.fillMaxWidth().clickable { mark = !mark },
                verticalAlignment = Alignment.CenterVertically) {
                Checkbox(mark, null)
                Text("同时标记当前项已完成")
            }
        }
    }
    target?.let { item ->
        AlertDialog(onDismissRequest = { target = null }, title = { Text("切换至「${item.label}」？") },
            text = { Text("同时把「${current?.label}」标为已完成吗？") },
            confirmButton = { TextButton({ switch(item, true) }) { Text("标完成并切换") } },
            dismissButton = { TextButton({ switch(item) }) { Text("仅切换") } })
    }
}
