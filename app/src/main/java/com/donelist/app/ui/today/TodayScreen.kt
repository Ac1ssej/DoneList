package com.donelist.app.ui.today

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.model.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal val palette @Composable get() = MaterialTheme.colorScheme
internal val type @Composable get() = MaterialTheme.typography
internal fun Double.display() = toString().removeSuffix(".0")
internal fun Double.fixed() = String.format(Locale.ROOT, "%.2f", this)
internal val MilestoneLevel.label get() = when (this) {
    MilestoneLevel.EXPLORE -> "探索"
    MilestoneLevel.HALFWAY -> "推进过半"
    MilestoneLevel.KEY_NODE -> "关键节点"
    MilestoneLevel.BREAKTHROUGH -> "突破"
}

@Composable
fun TodayScreen(day: String, vm: TodayViewModel, adding: Boolean, closeAdd: () -> Unit) {
    val habits by vm.habits.collectAsState()
    val records by remember(day) { vm.done.records(day) }.collectAsState(emptyList())
    val snapshot by remember(day) { vm.done.summary(day) }.collectAsState(null)
    val summary = snapshot ?: DailySummary(day, updatedAt = 0)
    val refreshing by vm.done.refreshing(day).collectAsState()
    var breakdown by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<DoneRecord?>(null) }
    var preset by remember { mutableStateOf<Habit?>(null) }
    var createHabit by remember { mutableStateOf(false) }
    val active = habits.filterNot { it.isArchived }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 100.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScoreCard(summary) { breakdown = true } }
        item { SummaryCard(summary, refreshing, vm) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("长期习惯", style = type.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { createHabit = true }) {
                    Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                    Text("新建习惯")
                }
            }
            if (active.isEmpty()) {
                Text("把常做的事存为习惯，下次点一下就能记。", style = type.bodyMedium, color = palette.onSurfaceVariant)
            } else LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(active, key = { it.id }) { habit ->
                    Surface(onClick = { preset = habit }, color = palette.primaryContainer,
                        contentColor = palette.onPrimaryContainer, shape = CircleShape) {
                        Text("＋  ${habit.name}", Modifier.padding(16.dp, 12.dp), style = type.labelLarge)
                    }
                }
            }
        }
        item {
            Text("已完成  ${records.size}", Modifier.padding(top = 8.dp),
                style = type.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        if (records.isEmpty()) item {
            Text("点右下角的 ＋，记下今天做成的第一件事。", color = palette.onSurfaceVariant, style = type.bodyMedium)
        }
        items(records, key = { it.id }) { row ->
            RecordCard(row, habits.find { it.id == row.habitId }) { selected = row }
        }
    }
    if (breakdown) Sheet("行动力构成拆解", { breakdown = false }) {
        val raw = summary.taskRawTotal * summary.focusEfficiency + summary.focusBaseScore
        Text("任务产出   ${summary.taskRawTotal.fixed()} 分", style = type.titleMedium)
        Text("同一习惯的量化或时长记录按当天总量合并计分。列表中显示的是单条独立分数。", color = palette.onSurfaceVariant)
        Text("专注利用率   ${(summary.focusEfficiency * 100).roundToInt()}%")
        Text("专注基础分   ${summary.focusBaseScore.fixed()}")
        HorizontalDivider()
        Text("${summary.taskRawTotal.fixed()} × ${summary.focusEfficiency.fixed()} + ${summary.focusBaseScore.fixed()} ≈ ${raw.fixed()}")
        Text("原始分按指数曲线折算为 ${summary.actionScore} / 100 分。只记录专注时，最高约 30 分。")
    }
    if (adding || preset != null || selected != null) {
        RecordEditor(day, selected, preset, habits, vm) { selected = null; preset = null; closeAdd() }
    }
    if (createHabit) HabitEditor(null, vm) { createHabit = false }
}

@Composable
internal fun Panel(click: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = palette.surface,
        border = BorderStroke(1.dp, palette.outlineVariant)) {
        val action = if (click == null) Modifier else Modifier.clickable(onClick = click)
        Column(action.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun ScoreCard(summary: DailySummary, click: () -> Unit) {
    val progress by animateFloatAsState(summary.actionScore / 100f, label = "行动力")
    val track = palette.surfaceVariant
    val ink = palette.primary
    Panel(click) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Box(Modifier.size(130.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                    val stroke = Stroke(10.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(track, 135f, 270f, false, style = stroke)
                    if (progress > 0) drawArc(ink, 135f, 270f * progress, false, style = stroke)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(summary.actionScore.toString(), style = type.displayLarge, color = ink, fontWeight = FontWeight.Medium)
                    Text("行动力", style = type.labelLarge, color = palette.onSurfaceVariant)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val seconds = summary.focusTotalSeconds
                BadgeText("专注  ${seconds / 60} 分钟")
                BadgeText("利用率  " + if (seconds > 0) "${(summary.focusEfficiency * 100).roundToInt()}%" else "—")
                Text("查看构成  ›", style = type.labelLarge, color = ink)
            }
        }
    }
}

@Composable
private fun BadgeText(text: String) {
    Text(text, Modifier.background(palette.surfaceVariant, CircleShape).padding(12.dp, 6.dp),
        style = type.labelLarge, color = palette.onSurfaceVariant)
}

@Composable
private fun SummaryCard(summary: DailySummary, busy: Boolean, vm: TodayViewModel) {
    var edit by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<String?>(null) }
    val day = summary.dateKey
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("今日总结", style = type.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            val source = when (summary.summarySource) {
                SummarySource.AI_ONLINE -> "DeepSeek"
                SummarySource.AI_OFFLINE -> "离线"
                SummarySource.USER_EDITED -> "已编辑"
                SummarySource.EMPTY -> if (summary.summaryText.isEmpty()) "" else "AI"
            }
            if (source.isNotEmpty()) BadgeText(source)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { edit = true }) { Icon(Icons.Outlined.Edit, "编辑总结", Modifier.size(20.dp)) }
            IconButton(onClick = { vm.submit { vm.done.refresh(day) } }) {
                Icon(Icons.Outlined.Refresh, "刷新总结", Modifier.size(21.dp))
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        Text(summary.summaryText.ifBlank { "记录完成事项后，这里会自动生成今天的回顾。" },
            color = if (summary.summaryText.isBlank()) palette.onSurfaceVariant else palette.onSurface,
            style = type.bodyLarge)
        if (summary.isUserLocked) {
            val pending = summary.pendingAiSuggestion
            if (pending == null) Text("手写内容已锁定", style = type.labelLarge, color = palette.primary)
            else TextButton(onClick = { preview = pending }) { Text("有新 AI 建议 · 查看 / 采纳") }
        }
    }
    if (edit) {
        var text by remember { mutableStateOf(summary.summaryText) }
        Sheet("编辑总结", { edit = false }) {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 4, maxLines = 9,
                supportingText = { Text("保存后自动锁定，新的 AI 建议将单独显示。") })
            Button(onClick = {
                vm.submit { vm.done.saveSummary(day, text.trim()) }; edit = false
            }, modifier = Modifier.fillMaxWidth(), enabled = text.isNotBlank()) { Text("保存") }
        }
    }
    preview?.let { suggestion ->
        Sheet("AI 建议", { preview = null }) {
            Text(suggestion)
            Button(onClick = {
                vm.submit { vm.done.acceptSuggestion(day, suggestion) }; preview = null
            }, modifier = Modifier.fillMaxWidth(), enabled = summary.pendingAiSuggestion == suggestion) {
                Text("采纳并解除锁定")
            }
            TextButton(onClick = { preview = null }) { Text("保留手写") }
        }
    }
}

@Composable
internal fun RecordCard(record: DoneRecord, habit: Habit?, click: () -> Unit) = with(record) {
    Panel(click) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = type.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("+${taskRawScore.fixed()}", color = palette.primary, style = type.titleMedium)
        }
        val amount = milestoneLevel?.label ?: "${quantity?.display().orEmpty()}$unitLabel"
        val time = Instant.ofEpochMilli(completedAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
        Text("$time   ·   $amount   ·   难度 ${difficultyScore.fixed()}", style = type.bodyMedium, color = palette.onSurfaceVariant)
        if (habit?.minBaselineQuantity != null && habit.recordMode == recordMode &&
            habit.unitLabel == unitLabel && (quantity ?: 0.0) >= habit.minBaselineQuantity) {
            Text("✓  已达到微习惯底线", color = palette.primary, style = type.labelLarge)
        }
        if (detailNote.isNotBlank()) Text(detailNote, style = type.bodyMedium)
        if (feynmanReflection.isNotBlank()) Text("「$feynmanReflection」", color = palette.primary)
    }
}
