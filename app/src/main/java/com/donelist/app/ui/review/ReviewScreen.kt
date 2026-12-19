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
import com.donelist.app.data.ai.localTime
import com.donelist.app.ui.focus.FocusCard
import com.donelist.app.ui.focus.ManualSessionSheet
import com.donelist.app.ui.today.*
import java.time.*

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
        Box(Modifier.padding(16.dp, 10.dp)) {
            Segments(listOf("按日历", "按标签趋势", "心得与复盘"), segment) { segment = it }
        }
        when (segment) {
            0 -> CalendarReview(today, vm, habits) { editor = it }
            1 -> Tags(today, vm, habits) { editor = it }
            else -> Reflections(vm)
        }
    }
    editor?.let { RecordEditor(it.dateKey, it, vm) { editor = null } }
}

@Composable
private fun CalendarReview(today: LocalDate, vm: TodayViewModel, habits: List<Habit>, edit: (DoneRecord) -> Unit) {
    var selected by rememberSaveable(today) { mutableStateOf(today) }
    var manual by remember { mutableStateOf(false) }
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
                RecordCard(row, habits.find { it.id == row.habitId }, focus.find { it.id == row.sourceFocusId }) { edit(row) }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("独立专注 · ${focus.sumOf { it.actualSeconds.toLong() } / 60} 分钟",
                        Modifier.weight(1f), style = type.titleMedium)
                    TextButton(onClick = { manual = true }) { Text("＋ 补录专注") }
                }
            }
            items(focus, key = { "focus-${it.id}" }) { FocusCard(it, vm) }
            item { Memories(today, vm, "间隔时光回顾") }
        }
    }
    if (manual) ManualSessionSheet(selected, vm) { manual = false }
    if (adding) RecordEditor(day, null, vm) { adding = false }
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
private fun Tags(today: LocalDate, vm: TodayViewModel, habits: List<Habit>, edit: (DoneRecord) -> Unit) {
    val tags by vm.done.usedTags.collectAsState(emptyList())
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    val label = selection?.takeIf { it in tags } ?: tags.firstOrNull()
    if (label == null) {
        Text("在随手记或专注里加上标签，就能看到长期投入。", Modifier.padding(20.dp), color = palette.onSurfaceVariant)
        return
    }
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(tags, key = { it }) { tag ->
            FilterChip(tag == label, { selection = tag }, label = { Text(tag) })
        }
    }
    val history by key(label) { remember { vm.done.tagHistory(label) }.collectAsState(null) }
    val (records, sessions) = history ?: return
    val byId = remember(sessions) { sessions.associateBy { it.id } }
    LazyColumn(contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { TrendPanel(today, records, sessions) }
        if (sessions.isNotEmpty()) item { Text("专注记录", style = type.titleMedium) }
        items(sessions, key = { "focus-${it.id}" }) { row ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(row.dateKey, style = type.labelLarge, color = palette.onSurfaceVariant)
                FocusCard(row, vm)
            }
        }
        if (records.isNotEmpty()) item { Text("完成记录", style = type.titleMedium) }
        items(records, key = { it.id }) { row ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(row.dateKey, style = type.labelLarge, color = palette.onSurfaceVariant)
                RecordCard(row, habits.find { it.id == row.habitId }, byId[row.sourceFocusId]) { edit(row) }
            }
        }
    }
}

@Composable
private fun TrendPanel(today: LocalDate, records: List<DoneRecord>, sessions: List<FocusSession>) {
    val minutes = sessions.isNotEmpty()
    val unit = if (minutes) "分钟" else "件"
    val bars = remember(today, records, sessions) {
        val totals = sessions.groupBy { it.dateKey }.mapValues { (_, group) -> group.sumOf { it.actualSeconds.toLong() } / 60.0 }
        val counts = records.groupingBy { it.dateKey }.eachCount()
        List(30) { index ->
            val date = today.minusDays(29L - index).toString()
            if (minutes) totals[date] ?: 0.0 else counts[date]?.toDouble() ?: 0.0
        }
    }
    val peak = bars.maxOrNull() ?: 0.0
    val ink = palette.primary
    val line = palette.outlineVariant
    Panel {
        Text("累计专注 ${sessions.sumOf { it.actualSeconds.toLong() } / 60} 分钟  ·  完成 ${records.size} 件",
            style = type.titleMedium, color = ink)
        HorizontalDivider()
        Text("近 30 天投入  ·  $unit", style = type.labelLarge)
        Canvas(Modifier.fillMaxWidth().height(108.dp).semantics { contentDescription = "近 30 天趋势，最高 ${peak.toInt()} $unit" }) {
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
    val rows by vm.done.journal.collectAsState(emptyList())
    LazyColumn(contentPadding = listPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (rows.isEmpty()) item {
            Text("专注心得与随手记里的收获会按时间留在这里。", color = palette.onSurfaceVariant)
        }
        items(rows) { entry ->
            Panel {
                val time = entry.start?.let { "${localTime(it)}–${localTime(entry.time)}" } ?: localTime(entry.time)
                Text("${entry.dateKey}  ·  $time", color = palette.primary, style = type.labelLarge)
                val name = if (entry.start == null) "费曼复盘" else "专注心得"
                Text(listOf(name, entry.tag).filter { it.isNotBlank() }.joinToString(" · "), style = type.titleMedium)
                Text(entry.text, style = type.bodyLarge)
            }
        }
    }
}
