package com.donelist.app.ui.today

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import com.donelist.app.domain.engine.LogicalDay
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
import com.donelist.app.ui.theme.*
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
fun TodayScreen(day: String, vm: TodayViewModel, adding: Boolean, quickAdd: Int, closeAdd: () -> Unit) {
    val catalog by vm.catalog.collectAsState()
    val labels = remember(catalog) { catalog?.second.orEmpty().associate { it.id to it.label } }
    val habits by vm.habits.collectAsState()
    val records by remember(day) { vm.done.records(day) }.collectAsState(emptyList())
    val snapshot by remember(day) { vm.done.summary(day) }.collectAsState(null)
    val summary = snapshot ?: DailySummary(day, updatedAt = 0)
    val refreshing by vm.done.refreshing(day).collectAsState()
    val focus by remember(day) { vm.done.focus(day) }.collectAsState(emptyList())
    val sessions = remember(focus) { focus.associateBy { it.id } }
    val habitById = remember(habits) { habits.associateBy { it.id } }
    var selected by remember(quickAdd) { mutableStateOf<DoneRecord?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 100.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { ScoreCard(summary) }
        item { SummaryCard(summary, refreshing, vm) }
        item {
            Text("已完成  ${records.size}", Modifier.padding(top = 8.dp),
                style = type.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        if (records.isEmpty()) item {
            Text("点右下角的 ＋，记下今天做成的第一件事。", color = palette.onSurfaceVariant, style = type.bodyMedium)
        }
        items(records, key = { it.id }) { row ->
            Box(Modifier.animateItem(placementSpec = SnappySpring())) {
                RecordCard(row, habitById[row.habitId], sessions[row.sourceFocusId], labels[row.planItemId]) { selected = row }
            }
        }
    }
    if (adding || selected != null) key(quickAdd, selected?.id) {
        RecordEditor(day, selected, vm) { selected = null; closeAdd() }
    }
}

internal fun <T> roll() = SnappySpring<T>()

@Composable
internal fun Panel(click: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = palette.surface,
        border = BorderStroke(1.dp, palette.outlineVariant)) {
        val action = if (click == null) Modifier else Modifier.clickable(onClick = click)
        Column(action.animateContentSize(ExpandSpring()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun ScoreCard(summary: DailySummary) {
    var expanded by remember { mutableStateOf(false) }
    val progress by animateFloatAsState(summary.actionScore / 100f, roll(), label = "行动力进度")
    val score by animateIntAsState(summary.actionScore, roll(), label = "行动力")
    val track = palette.surfaceVariant
    val ink = palette.primary
    val accent = palette.secondary
    Panel({ expanded = !expanded }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Box(Modifier.weight(1.1f).widthIn(max = 156.dp).aspectRatio(1f), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(7.dp)) {
                    val stroke = Stroke(10.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(track, 135f, 270f, false, style = stroke)
                    val arc = 270f * progress.coerceIn(0f, 1f)
                    if (arc > 0f) drawArc(Brush.linearGradient(listOf(ink, accent), Offset.Zero,
                        Offset(size.width * 1.6f, size.height)), 135f, arc, false, style = stroke)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(score.coerceIn(0, 100).toString(), style = type.displayLarge, color = ink, fontWeight = FontWeight.Medium)
                    Text("行动力", style = type.labelLarge, color = palette.onSurfaceVariant)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val seconds = summary.focusTotalSeconds
                Text("专注时长", style = type.labelLarge, color = palette.onSurfaceVariant)
                Text("${seconds / 60} 分钟", style = type.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text("综合利用率  " + if (seconds > 0) "${(summary.focusEfficiency * 100).roundToInt()}%" else "—",
                    style = type.bodyMedium)
                Text(if (expanded) "收起构成  −" else "查看构成  ＋", style = type.labelLarge, color = ink)
            }
        }
        AnimatedVisibility(expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HorizontalDivider()
                Text("行动力构成拆解", style = type.titleMedium)
                if (summary.scoreRulesVersion >= 3) {
                    Text("专注等效分钟  ${summary.focusBaseScore.fixed()}", style = type.bodyMedium)
                    Text("成果与随手记等效分钟  ${summary.taskRawTotal.fixed()}", style = type.bodyMedium)
                    Text("总等效分钟 ${(summary.focusBaseScore + summary.taskRawTotal).fixed()} → 行动力 ${summary.actionScore} 分",
                        color = ink, style = type.titleMedium)
                    Text("专注按利用率与难度折算。每段成果只取最高阶段，随手记贡献逐渐趋缓。", style = type.bodyMedium)
                } else {
                    Text("历史规则 v${summary.scoreRulesVersion} · 行动力 ${summary.actionScore} 分", color = ink)
                }
            }
        }
    }
}

@Composable
internal fun BadgeText(text: String) {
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
internal fun RecordCard(record: DoneRecord, habit: Habit?, session: FocusSession?, planLabel: String? = null, click: () -> Unit) = with(record) {
    Panel(click) {
        Text(title, style = type.titleMedium, fontWeight = FontWeight.SemiBold)
        val amount = milestoneLevel?.label ?: "${quantity?.display().orEmpty()}$unitLabel"
        if (planLabel != null) BadgeText(planLabel)
        val time = LogicalDay.formatInstantTime(dateKey, completedAt)
        val label = tag.ifBlank { habit?.name.orEmpty() }
        if (session != null) {
            val range = LogicalDay.formatTimeRange(dateKey, session.startedAt, session.endedAt)
            BadgeText(listOf(range, label.ifBlank { session.tag }, if (userEdited) "已编辑" else "AI 提取")
                .filter { it.isNotBlank() }.joinToString(" · "))
        } else if (label.isNotBlank()) BadgeText(label)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(time, style = type.bodyMedium, color = palette.onSurfaceVariant)
            BadgeText("$amount · 难度 ${difficultyScore.fixed()}")
        }
        if (habit?.minBaselineQuantity != null && habit.recordMode == recordMode &&
            habit.unitLabel == unitLabel && (quantity ?: 0.0) >= habit.minBaselineQuantity) {
            Text("✓  已达到微习惯底线", color = palette.primary, style = type.labelLarge)
        }
        if (detailNote.isNotBlank()) Text(detailNote, style = type.bodyMedium)
        if (feynmanReflection.isNotBlank()) Text("「$feynmanReflection」", color = palette.primary)
    }
}
