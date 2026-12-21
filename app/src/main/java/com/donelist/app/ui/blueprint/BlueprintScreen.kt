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
import android.widget.Toast
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import com.donelist.app.ui.focus.FocusCard
import com.donelist.app.ui.focus.ManualSessionSheet
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

@Composable
fun BlueprintScreen(today: LocalDate, vm: TodayViewModel, openImport: () -> Unit, focus: (PlanItem) -> Unit) {
    val context = LocalContext.current
    var monday by rememberSaveable(today) { mutableStateOf(today.with(DayOfWeek.MONDAY)) }
    val sunday = monday.plusDays(6)
    val state by remember(monday) { vm.plans.week(monday.toString(), sunday.toString()) }.collectAsState(null)
    val week = state?.takeIf { it.start == monday.toString() } ?: return
    var track by rememberSaveable(monday) { mutableStateOf<String?>(null) }
    var energy by rememberSaveable(monday) { mutableStateOf<EnergyLevel?>(null) }
    var editor by remember { mutableStateOf<WeeklyPlan?>(null) }
    var task by remember { mutableStateOf<PlanItem?>(null) }
    var details by remember { mutableStateOf<String?>(null) }
    var manual by remember { mutableStateOf<PlanItem?>(null) }
    var deleting by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val current = track?.takeIf { key -> week.plans.any { it.id == key } }
    val plans = week.plans.filter { current == null || it.id == current }
    val selected = week.items.filter { item -> plans.any { it.id == item.planId } && (energy == null || item.energyLevel == energy) }
    val active = selected.filterNot { it.isArchived }
    val progress = week.weekLinks.map { it.planItemId }.toSet() + week.weekDone.mapNotNull { it.planItemId }
    val advanced = active.count { it.id in progress || it.externalStatus == PlanItemStatus.DONE }
    val ids = selected.map { it.id }.toSet()
    val seconds = if (current == null && energy == null) week.totalSeconds else week.secondsFor(ids)
    val budget = if (energy == null) plans.sumOf { week.budget(it) } else active.sumOf { it.estimatedMinutes.toLong() }
    fun newTrack() {
        editor = WeeklyPlan(sourceKey = "", sourceLabel = "", weekStart = week.start, weekEnd = week.end, createdAt = 0)
    }
    fun addTask(plan: WeeklyPlan? = plans.firstOrNull()) {
        if (plan == null) newTrack() else task = PlanItem(planId = plan.id, code = "", title = "", createdAt = 0)
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton({ monday = monday.minusWeeks(1) }) { Icon(Icons.Outlined.ChevronLeft, "上一周") }
                val format = DateTimeFormatter.ofPattern(if (monday.year == sunday.year) "MM.dd" else "yyyy.MM.dd")
                Text(monday.toString().replace('-', '.') + " – " + sunday.format(format), style = type.titleMedium)
                IconButton({ monday = monday.plusWeeks(1) }) { Icon(Icons.Outlined.ChevronRight, "下一周") }
            }
            if (week.plans.isNotEmpty()) {
                Choices(listOf("全部") + week.plans.map { it.sourceLabel }, week.plans.indexOfFirst { it.id == current } + 1) {
                    track = week.plans.getOrNull(it - 1)?.id
                }
                Choices(energyNames, energy?.ordinal ?: -1) {
                    energy = EnergyLevel.entries[it].takeUnless { selectedEnergy -> selectedEnergy == energy }
                }
                Text("已推进 $advanced/${active.size} 项 · 本周专注 %.1f / 预算 %.1f h".format(Locale.ROOT,seconds/3600.0,budget/60.0),
                    color = palette.primary, style = type.labelLarge)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(openImport) { Text("导入") }
                FilledTonalButton({ addTask() }) { Text("＋ 添加") }
                TextButton({ context.copyText(week.report(current)) }) { Text("战报") }
            }
        }
        if (week.plans.isEmpty()) item {
            Panel {
                Text("给这一周留一张蓝图", style = type.titleMedium)
                Text("用熟悉的周计划记录进展，专注和成果会汇集在这里。", color = palette.onSurfaceVariant)
                Button(openImport) { Text("导入伴生 JSON（支持多选）") }
                OutlinedButton({ addTask() }) { Text("手动添加本周任务") }
                TextButton({ context.copyPrompt() }) { Text("复制外部 AI 伴生提示词") }
            }
        }
        for (plan in plans) {
            item(key = plan.id) {
                var menu by remember { mutableStateOf(false) }
                var expanded by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(plan.sourceLabel, Modifier.weight(1f), style = type.titleLarge)
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert,"轨道菜单") }
                        DropdownMenu(menu,{ menu = false }) {
                            fun choose(block: () -> Unit) { menu = false; block() }
                            DropdownMenuItem({ Text("复制本轨战报") }, { choose { context.copyText(week.report(plan.id)) } })
                            DropdownMenuItem({ Text("编辑轨道信息") }, { choose { editor = plan } })
                            DropdownMenuItem({ Text("再次导入更新") }, { choose(openImport) })
                            DropdownMenuItem({ Text("删除轨道") }, { choose { deleting = plan.id to true } })
                        }
                    }
                }
                if (plan.weekTheme.isNotBlank()) Text(plan.weekTheme, style = type.bodyMedium)
                if (plan.weeklyContext.isNotBlank()) {
                    TextButton({ expanded = !expanded }) { Text(if (expanded) "收起背景" else "查看本周背景") }
                    if (expanded) Text(plan.weeklyContext, style = type.bodyMedium)
                }
            }
            val groups = active.filter { it.planId == plan.id }.groupBy { it.groupName }
            for ((name, rows) in groups) {
                if (groups.size > 1 || name.isNotEmpty()) item { Text(name.ifBlank { "未分组" }, style = type.titleSmall) }
                items(rows, key = { "item-" + it.id }) { row ->
                    PlanCard(row, week.focusedSeconds[row.id] ?: 0L) {
                        details = row.id
                    }
                }
            }
            val archived = selected.filter { it.planId == plan.id && it.isArchived }
            if (archived.isNotEmpty()) item {
                var expanded by remember { mutableStateOf(false) }
                TextButton({ expanded = !expanded }) { Text("已归档（${archived.size}）") }
                if (expanded) archived.forEach { TextButton({ details = it.id }) { Text(it.label) } }
            }
        }
    }
    val row = week.items.find { it.id == details }
    if (row != null) {
        val plan = week.plans.first { it.id == row.planId }
        val allocations = week.links.filter { it.planItemId == row.id }.associateBy { it.sessionId }
        val history = week.sessions.filter { it.id in allocations }
        val records = week.records.filter { it.planItemId == row.id }
        val steps = (allocations.values.map { it.matchedSubstepsJson } + records.map { it.matchedSubstepsJson })
            .flatMap { Json.decodeFromString<List<String>>(it) }.toSet()
        Sheet(row.label, { details = null }) {
            Text("${row.statusText} · ${row.estimatedMinutes} min · 难度 ${row.difficultyAnchor}")
            if (row.difficultyContext.isNotBlank()) Text("难点  " + row.difficultyContext)
            if (row.doneCriteria.isNotBlank()) Text("验收  " + row.doneCriteria)
            if (row.externalNote.isNotBlank()) Text("备注  " + row.externalNote)
            row.substeps.forEach { step ->
                Text(if (step in steps) "✓  $step" else "○  $step",
                    color = if (step in steps) palette.primary else palette.onSurfaceVariant)
            }
            if (!row.isArchived) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button({
                        vm.submit {
                            if (vm.focus.active.first() != null) Toast.makeText(context, "请先结束当前专注", Toast.LENGTH_SHORT).show()
                            else { details = null; focus(row) }
                        }
                    }) { Text("去专注") }
                    OutlinedButton({ details = null; manual = row }) { Text("补录专注") }
                }
                TextButton({ context.copyText(quickLine(plan,row,date = today.toString(),
                    seconds = week.focusedSeconds[row.id] ?: 0L)) }) { Text("复制速记行") }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton({ details = null; task = row }) { Text("编辑任务") }
                    TextButton({ vm.submit { vm.plans.toggle(row.id) } }) {
                        Text(if (row.externalStatus == PlanItemStatus.DONE) "取消外部完成" else "标记外部完成")
                    }
                    TextButton({ deleting = row.id to false }) { Text("删除任务") }
                }
            }
            if (history.isNotEmpty() || records.isNotEmpty()) Text("关联记录", style = type.titleMedium)
            history.forEach { session ->
                Text(session.dateKey, style = type.labelLarge)
                if (row.isArchived) Text("${allocations.getValue(session.id).allocatedSeconds / 60} min  ${session.reflection}")
                else FocusCard(session, vm)
            }
            records.forEach { Text("${it.dateKey} · ${it.title}  ${it.detailNote}") }
        }
    }
    if (editor != null) {
        val draft = requireNotNull(editor)
        TrackEditor(draft, vm, { editor = null }) { saved ->
            editor = null
            if (draft.createdAt == 0L) { track = saved.id; addTask(saved) }
        }
    } else task?.let { ItemEditor(it, week.plans, vm, ::newTrack) { task = null } }
    manual?.let {
        val trackPlan = week.plans.firstOrNull { p -> p.id == it.planId }
        val date = trackPlan?.let { p -> minOf(today, LocalDate.parse(p.weekEnd)) } ?: today
        ManualSessionSheet(date, vm, initialTag = it.tag, initialPlanId = it.id) { manual = null }
    }
    deleting?.let { (id, whole) ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(if (whole) "删除轨道及其任务？" else "删除任务？") },
            text = { Text("只解除挂靠，专注、成果和历史得分都会保留。") },
            confirmButton = { TextButton({
                vm.submit {
                    if (whole) vm.plans.deletePlan(id) else vm.plans.deleteItem(id)
                    details = null
                    deleting = null
                }
            }) { Text("确认删除") } },
            dismissButton = { TextButton({ deleting = null }) { Text("取消") } })
    }
}

@Composable
private fun PlanCard(row: PlanItem, seconds: Long, open: () -> Unit) {
    Panel(open) {
        if (row.externalStatus == PlanItemStatus.DONE) Text("✓  外部已完成", color = palette.onSurfaceVariant, style = type.labelMedium)
        Text(row.label, style = type.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val ink = when (row.energyLevel) {
                EnergyLevel.HIGH -> Color(0xffbb8735)
                EnergyLevel.MEDIUM -> Color(0xff577bc5)
                EnergyLevel.LOW -> Color(0xff409b84)
            }
            Text("● ", color = ink)
            val priority = when (row.priority) {
                PlanPriority.MUST -> "必做"
                PlanPriority.OPTIONAL -> "选做"
                else -> ""
            }
            Text(listOf(energyNames[row.energyLevel.ordinal],priority,row.tag,"难度 ${row.difficultyAnchor}",row.suggestedWindow)
                .filter { it.isNotBlank() }.joinToString("  ·  "), style = type.labelLarge, color = palette.onSurfaceVariant)
        }
        if (row.externalNote.isNotBlank()) BadgeText(row.externalNote.take(24))
        val ratio = seconds / (row.estimatedMinutes * 60f)
        LinearProgressIndicator(progress = { ratio.coerceAtMost(1f) }, modifier = Modifier.fillMaxWidth(),
            color = if (ratio > 1) Color(0xff379b80) else palette.primary)
        Text("已专注 ${seconds / 60} / ${row.estimatedMinutes} min", style = type.labelMedium, color = palette.onSurfaceVariant)
    }
}
