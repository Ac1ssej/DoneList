package com.donelist.app.ui.review

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.engine.*
import com.donelist.app.domain.model.FocusMode
import com.donelist.app.ui.today.*
import java.time.*
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@Composable
internal fun heatColor(level: Int): Color {
    if (level == 0) return palette.surfaceVariant
    return palette.primary.copy(alpha = when (level) {
        1 -> 0.18f
        2 -> 0.39f
        3 -> 0.76f
        else -> 1f
    }).compositeOver(palette.surface)
}

@Composable
internal fun Memories(today: LocalDate, vm: TodayViewModel, title: String) {
    val days by remember(today) { vm.done.memories(today) }.collectAsState(emptyList())
    if (days.isEmpty()) return
    Panel {
        Text(title, style = type.titleMedium, fontWeight = FontWeight.SemiBold)
        days.forEachIndexed { index, memory ->
            if (index > 0) HorizontalDivider()
            Text("${memory.daysAgo} 天前  ·  ${memory.date}", color = palette.primary, style = type.labelLarge)
            val focus = memory.summary?.focusTotalSeconds ?: 0L
            val highlights = memory.records.take(3).map { it.title } +
                if (focus > 0) listOf("专注 ${focus / 60} 分钟") else emptyList()
            Text(highlights.joinToString("  ·  "), maxLines = 2, overflow = TextOverflow.Ellipsis)
            memory.summary?.summaryText?.takeIf { it.isNotBlank() }?.let {
                Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis, color = palette.onSurfaceVariant, style = type.bodyMedium)
            }
        }
    }
}

private val listPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp, top = 4.dp)

@Composable
fun ReviewScreen(today: LocalDate, vm: TodayViewModel) {
    var segment by rememberSaveable { mutableIntStateOf(0) }
    val habits by vm.habits.collectAsState()
    var editor by remember { mutableStateOf<DoneRecord?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(16.dp, 10.dp).background(palette.surfaceVariant, RoundedCornerShape(16.dp)).padding(4.dp)) {
            listOf("按日历", "按项目趋势", "复盘金句").forEachIndexed { index, name ->
                val active = segment == index
                Surface(onClick = { segment = index }, modifier = Modifier.weight(1f).semantics { selected = active },
                    shape = RoundedCornerShape(12.dp), color = if (active) palette.surface else Color.Transparent) {
                    Box(Modifier.height(40.dp), contentAlignment = Alignment.Center) {
                        Text(name, style = type.labelLarge, color = if (active) palette.primary else palette.onSurfaceVariant)
                    }
                }
            }
        }
        when (segment) {
            0 -> CalendarReview(today, vm, habits) { editor = it }
            1 -> Projects(today, vm, habits) { editor = it }
            else -> Reflections(vm)
        }
    }
    editor?.let { RecordEditor(it.dateKey, it, null, habits, vm) { editor = null } }
}

@Composable
private fun CalendarReview(today: LocalDate, vm: TodayViewModel, habits: List<Habit>, edit: (DoneRecord) -> Unit) {
    var selected by rememberSaveable(today) { mutableStateOf(today) }
    var adding by remember { mutableStateOf(false) }
    val month = YearMonth.from(selected)
    val weeks by key(month) { remember { vm.done.month(month) }.collectAsState(emptyList()) }
    val day = selected.toString()
    key(day) {
        val records by remember { vm.done.records(day) }.collectAsState(emptyList())
        val summary by remember { vm.done.summary(day) }.collectAsState(null)
        val focus by remember { vm.done.focus(day) }.collectAsState(emptyList())
        LazyColumn(contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Calendar(month, weeks, selected, today) { selected = it } }
            item {
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(day, Modifier.weight(1f), style = type.titleMedium)
                        Text("行动力  ${summary?.actionScore ?: 0}", style = type.titleMedium, color = palette.primary)
                    }
                    Text(summary?.summaryText?.takeIf(String::isNotBlank) ?: "这一天还没有写下总结。",
                        color = palette.onSurfaceVariant, style = type.bodyMedium)
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("已完成  ${records.size}", Modifier.weight(1f), style = type.titleMedium)
                    TextButton(onClick = { adding = true }) { Text("＋  补记") }
                }
            }
            items(records, key = { it.id }) { row ->
                RecordCard(row, habits.find { it.id == row.habitId }) { edit(row) }
            }
            item { FocusPreview(focus, summary) }
            item { Memories(today, vm, "间隔时光回顾") }
        }
    }
    if (adding) RecordEditor(day, null, null, habits, vm) { adding = false }
}

@Composable
private fun Calendar(month: YearMonth, weeks: List<List<HeatDay?>>, selected: LocalDate,
                     today: LocalDate, select: (LocalDate) -> Unit) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { select(selected.minusMonths(1)) }, enabled = month > YearMonth.of(1, 1)) {
                Icon(Icons.Outlined.ChevronLeft, "上个月")
            }
            Text("${month.year} 年 ${month.monthValue} 月", style = type.titleMedium)
            IconButton(onClick = { select(minOf(today, selected.plusMonths(1))) }, enabled = month < YearMonth.from(today)) {
                Icon(Icons.Outlined.ChevronRight, "下个月")
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { select(today) }) { Text("今天") }
        }
        Row {
            "一二三四五六日".forEach { label ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(label.toString(), style = type.labelMedium, color = palette.onSurfaceVariant)
                }
            }
        }
        Column {
            weeks.forEach { week ->
                Row {
                    week.forEach { day ->
                        val cell = Modifier.weight(1f).padding(2.dp).aspectRatio(1f)
                        if (day == null) Spacer(cell) else {
                            val active = selected == day.date
                            val future = day.date > today
                            val shape = RoundedCornerShape(10.dp)
                            val outline = if (active) Modifier.border(2.dp, palette.primary, shape) else Modifier
                            Box(cell.then(outline).padding(if (active) 4.dp else 0.dp).clip(shape)
                                .background(if (future) Color.Transparent else heatColor(day.level))
                                .semantics {
                                    contentDescription = "${day.date}，行动力 ${day.score}"
                                    this.selected = active
                                }.clickable(enabled = !future) { select(day.date) }, contentAlignment = Alignment.Center) {
                                Text(day.date.dayOfMonth.toString(), style = type.labelLarge, color = when {
                                    future -> palette.onSurfaceVariant.copy(alpha = 0.5f)
                                    day.level >= 3 -> palette.onPrimary
                                    else -> palette.onSurface
                                })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FocusPreview(sessions: List<FocusSession>, summary: DailySummary?) {
    val seconds = sessions.sumOf { it.actualSeconds.toLong() }
    val efficiency = if (seconds == 0L) "—" else "${((summary?.focusEfficiency ?: 1.0) * 100).roundToInt()}%"
    Panel {
        Text("独立专注", style = type.titleMedium)
        Text("${seconds / 60} 分钟   ·   ${sessions.size} 次   ·   利用率 $efficiency", style = type.labelLarge,
            color = palette.primary)
        sessions.take(3).forEach { session ->
            val time = Instant.ofEpochMilli(session.endedAt).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("HH:mm"))
            val mode = when (session.mode) {
                FocusMode.STOPWATCH -> "正计时"
                FocusMode.POMODORO -> "番茄"
                FocusMode.COUNTDOWN -> "倒计时"
            }
            Text("$time  ·  $mode  ${session.tag}  ·  ${session.actualSeconds / 60} 分钟",
                color = palette.onSurfaceVariant, style = type.bodyMedium)
        }
    }
}

@Composable
private fun Projects(today: LocalDate, vm: TodayViewModel, habits: List<Habit>, edit: (DoneRecord) -> Unit) {
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    val habit = habits.find { it.id == selection } ?: habits.firstOrNull()
    if (habit == null) {
        Text("在今日页新建习惯后，这里会展示长期投入。", Modifier.padding(20.dp), color = palette.onSurfaceVariant)
        return
    }
    Column {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(habits, key = { it.id }) { option ->
                FilterChip(option.id == habit.id, { selection = option.id },
                    label = { Text(option.name + if (option.isArchived) " · 已归档" else "") })
            }
        }
        key(habit.id, today) {
            val trend by remember { vm.done.trend(habit.id, today) }.collectAsState(null)
            trend?.let { stats ->
                LazyColumn(contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { TrendPanel(stats) }
                    item { Text("历史记录  ${stats.records.size}", style = type.titleMedium) }
                    items(stats.records, key = { it.id }) { record ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(record.dateKey, style = type.labelLarge, color = palette.onSurfaceVariant)
                            RecordCard(record, habit) { edit(record) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrendPanel(stats: HabitTrend) {
    val bars = stats.daily
    val peak = bars.maxOrNull() ?: 0.0
    val ink = palette.primary
    val line = palette.outlineVariant
    Panel {
        Text("累计活跃 ${stats.activeDays} 天   ·   贡献 ${stats.contribution.fixed()} 分", style = type.titleMedium)
        val amounts = stats.totals.entries.joinToString("  ·  ") { (unit, value) -> "${value.display()} $unit" }
        Text(if (amounts.isBlank()) "还没有记录" else "累计  $amounts", color = ink, style = type.titleLarge)
        HorizontalDivider()
        Text("近 30 天投入  ·  ${stats.unit}", style = type.labelLarge)
        Canvas(Modifier.fillMaxWidth().height(108.dp).semantics { contentDescription = "近 30 天趋势，最高 ${peak.display()} ${stats.unit}" }) {
            val step = size.width / bars.size
            repeat(3) { i -> drawLine(line, Offset(0f, size.height * i / 2), Offset(size.width, size.height * i / 2)) }
            bars.forEachIndexed { i, value ->
                if (value > 0) {
                    val h = size.height * (value / peak).toFloat()
                    drawRoundRect(ink.copy(alpha = if (i == bars.lastIndex) 1f else 0.70f),
                        Offset(step * (i + 0.18f), size.height - h), Size(step * 0.64f, h), CornerRadius(4.dp.toPx()))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("29 天前", style = type.labelMedium)
            Text("峰值 ${peak.display()}", color = ink, style = type.labelLarge)
            Text("今天", style = type.labelMedium)
        }
    }
}

@Composable
private fun Reflections(vm: TodayViewModel) {
    val rows by remember { vm.done.reflections() }.collectAsState(emptyList())
    LazyColumn(contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (rows.isEmpty()) item {
            Text("记下的一句话收获或卡点，会按日期留在这里。", color = palette.onSurfaceVariant)
        }
        items(rows, key = { it.id }) { record ->
            Panel {
                Text(record.dateKey, color = palette.primary, style = type.labelLarge)
                Text(record.title, style = type.titleMedium)
                Text(record.feynmanReflection, style = type.bodyLarge)
            }
        }
    }
}
