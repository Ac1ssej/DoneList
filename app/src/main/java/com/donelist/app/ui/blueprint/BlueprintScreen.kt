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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import com.donelist.app.ui.theme.*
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
import kotlinx.coroutines.launch
import com.donelist.app.domain.engine.PlanRecommendationEngine
import kotlinx.serialization.json.Json

@Composable
fun BlueprintScreen(today: LocalDate, vm: TodayViewModel, notices: SnackbarHostState, lateNight: Boolean, openImport: () -> Unit, focus: (PlanItem) -> Unit) {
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
    val plans = remember(week.plans, current) { week.plans.filter { current == null || it.id == current } }
    val selected = remember(week.items, plans, energy) {
        week.items.filter { item -> plans.any { it.id == item.planId } && (energy == null || item.energyLevel == energy) }
    }
    val active = remember(selected) { selected.filterNot { it.isArchived } }
    val completed = active.count { it.externalStatus == PlanItemStatus.DONE }
    val hidden = vm.preferences.collectAsState().value?.hideCompletedBlueprint == true
    val visible = remember(active, hidden) {
        active.filterNot { hidden && it.externalStatus == PlanItemStatus.DONE }.groupBy { it.planId }
    }
    var collapsed by rememberSaveable(monday) { mutableStateOf(emptyList<String>()) }
    var folded by rememberSaveable(monday) { mutableStateOf(emptyList<String>()) }
    var info by remember { mutableStateOf<WeeklyPlan?>(null) }
    var adding by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var filtering by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var showcase by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun toggle(row: PlanItem) {
        vm.submit {
            vm.plans.toggle(row.id)
            if (hidden && row.externalStatus == PlanItemStatus.PENDING) scope.launch {
                notices.currentSnackbarData?.dismiss()
                if (notices.showSnackbar("已完成「${row.label}」", "撤销", duration = SnackbarDuration.Short)
                    == SnackbarResult.ActionPerformed) vm.plans.toggle(row.id)
            }
        }
    }
    fun start(row: PlanItem) {
        details = null
        choosing = false
        focus(row)
    }
    val ids = remember(selected) { selected.map { it.id }.toSet() }
    val seconds = if (current == null && energy == null) week.totalSeconds else week.secondsFor(ids)
    val budget = if (energy == null) plans.sumOf { week.budget(it) } else active.sumOf { it.estimatedMinutes.toLong() }
    fun newTrack() {
        editor = WeeklyPlan(sourceKey = "", sourceLabel = "", weekStart = week.start, weekEnd = week.end, createdAt = 0)
    }
    fun addTask(plan: WeeklyPlan? = plans.firstOrNull()) {
        if (plan == null) newTrack() else task = PlanItem(planId = plan.id, code = "", title = "", createdAt = 0)
    }
    if (adding) AlertDialog(onDismissRequest = { adding = false }, title = { Text("添加到蓝图") },
        text = { Column {
            TextButton({ adding = false; addTask() }) { Text("手动添加任务") }
            TextButton({ adding = false; openImport() }) { Text("导入伴生 JSON") }
        } }, confirmButton = { TextButton({ adding = false }) { Text("取消") } })
    info?.let { plan ->
        AlertDialog(onDismissRequest = { info = null }, title = { Text(plan.sourceLabel) },
            text = { Text(listOf(plan.weekTheme, plan.weeklyContext).filter { it.isNotBlank() }.joinToString("\n\n")
                .ifBlank { "暂无本周背景" }, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton({ info = null }) { Text("关闭") } })
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
        item {
            val format = remember { DateTimeFormatter.ofPattern("MM.dd") }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ monday = monday.minusWeeks(1) }, Modifier.size(32.dp)) { Icon(Icons.Outlined.ChevronLeft, "上一周") }
                Text("${monday.format(format)}–${sunday.format(format)}", Modifier.clickable(onClickLabel = "回本周") {
                    monday = today.with(DayOfWeek.MONDAY)
                }.padding(vertical = 10.dp).testTag("currentWeek"), style = type.labelLarge)
                IconButton({ monday = monday.plusWeeks(1) }, Modifier.size(32.dp)) { Icon(Icons.Outlined.ChevronRight, "下一周") }
                TextButton({ choosing = true }, Modifier.width(58.dp), contentPadding = PaddingValues(0.dp)) { Text("帮我选") }
                TextButton({ showcase = true }, Modifier.width(46.dp), contentPadding = PaddingValues(0.dp)) { Text("战果") }
                IconButton({ adding = true }, Modifier.size(36.dp)) { Icon(Icons.Outlined.Add, "添加到蓝图") }
                Box {
                    IconButton({ more = true }, Modifier.size(36.dp)) { Icon(Icons.Outlined.MoreHoriz, "蓝图菜单") }
                    DropdownMenu(more, { more = false }) {
                        val all = week.plans.all { it.id in collapsed }
                        if (week.plans.isNotEmpty()) DropdownMenuItem({ Text(if (all) "全部展开" else "全部折叠") }, {
                            collapsed = if (all) emptyList() else week.plans.map { it.id }
                            folded = emptyList()
                            more = false
                        })
                        DropdownMenuItem({ Text("复制伴生提示词") }, { more = false; context.copyPrompt() })
                    }
                }
            }
            if (week.plans.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("已完成 $completed/${active.size} · 专注 %.1f/%.1fh".format(Locale.ROOT, seconds / 3600.0, budget / 60.0),
                        Modifier.weight(1f), style = type.labelLarge, color = palette.primary)
                    Text(if (hidden) "显示已完成 ($completed)" else "隐藏已完成", Modifier.clickable {
                        vm.updatePreferences { it.copy(hideCompletedBlueprint = !hidden) }
                    }.padding(vertical = 8.dp), style = type.labelLarge, color = palette.primary)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (week.plans.size > 1) Choices(listOf("全部") + week.plans.map { it.sourceLabel },
                            week.plans.indexOfFirst { it.id == current } + 1) { track = week.plans.getOrNull(it - 1)?.id }
                    }
                    Box {
                        FilterChip(energy != null, { filtering = true }, label = { Text(energy?.let { energyNames[it.ordinal] } ?: "筛选") },
                            leadingIcon = { Icon(Icons.Outlined.FilterList, null, Modifier.size(16.dp)) })
                        DropdownMenu(filtering, { filtering = false }) {
                            DropdownMenuItem({ Text("全部精力") }, { energy = null; filtering = false })
                            EnergyLevel.entries.forEach { level ->
                                DropdownMenuItem({ Text(energyNames[level.ordinal],
                                    color = if (energy == level) palette.primary else palette.onSurface) },
                                    { energy = level; filtering = false })
                            }
                        }
                    }
                }
            }
        }
        if (week.plans.isEmpty()) item {
            Panel {
                Text("给这一周留一张蓝图", style = type.titleMedium)
                Text("用熟悉的周计划记录进展，专注和成果会汇集在这里。", color = palette.onSurfaceVariant)
                Button(openImport) { Text("导入伴生 JSON（支持多选）") }
                OutlinedButton({ addTask() }) { Text("手动添加本周任务") }
                TextButton({ context.copyPrompt() }) { Text("复制 AI 伴生提示词") }
            }
        }
        for (plan in plans) {
            val closed = plan.id in collapsed
            val rowsInTrack = active.filter { it.planId == plan.id }
            item(key = plan.id) {
                var menu by remember { mutableStateOf(false) }
                val count = rowsInTrack.count { it.externalStatus == PlanItemStatus.DONE }
                val duration = remember(week, selected) {
                    week.secondsFor(selected.filter { it.planId == plan.id }.map { it.id }.toSet())
                }
                Row(Modifier.fillMaxWidth().clickable {
                    collapsed = if (closed) collapsed - plan.id else collapsed + plan.id
                }.testTag("track-${plan.id}"), verticalAlignment = Alignment.CenterVertically) {
                    FoldArrow(closed)
                    Text(plan.sourceLabel, Modifier.weight(1f, fill = false), style = type.titleMedium, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    Text(" · $count/${rowsInTrack.size} · %.1fh".format(Locale.ROOT, duration / 3600.0),
                        style = type.labelMedium, color = palette.primary)
                    Spacer(Modifier.weight(.01f))
                    IconButton({ info = plan }, Modifier.size(32.dp)) { Icon(Icons.Outlined.Info, "轨道背景", Modifier.size(16.dp)) }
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
            }
            if (closed) continue
            val groups = visible[plan.id].orEmpty().groupBy { it.groupName }
            val grouped = rowsInTrack.any { it.groupName.isNotBlank() }
            val firstGroup = groups.keys.firstOrNull()
            val lastGroup = groups.keys.lastOrNull()
            for ((name, rows) in groups) {
                val group = "${plan.id}:$name"
                val shut = group in folded
                if (grouped) {
                    item(key = "group-$group") {
                        val top = if (name == firstGroup) 16.dp else 0.dp
                        val bottom = if (shut && name == lastGroup) 16.dp else 0.dp
                        Row(Modifier.fillMaxWidth().animateItem(placementSpec = SnappySpring())
                            .background(palette.surface, RoundedCornerShape(top, top, bottom, bottom)).clickable {
                            folded = if (shut) folded - group else folded + group
                        }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            FoldArrow(shut)
                            Text(name.ifBlank { "未分组" }, style = type.titleSmall)
                        }
                    }
                    if (shut) continue
                }
                items(rows, key = { "item-" + it.id }) { row ->
                    val top = if (!grouped && row == rows.first()) 16.dp else 0.dp
                    val bottom = if (name == lastGroup && row == rows.last()) 16.dp else 0.dp
                    Column(Modifier.animateItem(placementSpec = SnappySpring())
                        .background(palette.surface, RoundedCornerShape(top, top, bottom, bottom))) {
                        PlanCard(row, week.focusedSeconds[row.id] ?: 0L, { toggle(row) }) { details = row.id }
                        if (bottom == 0.dp) HorizontalDivider(Modifier.padding(start = 48.dp), thickness = 0.5.dp,
                            color = palette.outlineVariant.copy(alpha = .55f))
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
        if (hidden && completed > 0) item {
            TextButton({ vm.updatePreferences { it.copy(hideCompletedBlueprint = false) } }) {
                Text("已隐藏 ${completed} 项已完成任务 · 点此展开")
            }
        }
    }
    if (choosing) Sheet("此刻精力帮我选", { choosing = false }) {
        var mood by remember { mutableStateOf(if (lateNight) EnergyLevel.LOW else EnergyLevel.MEDIUM) }
        var available by remember { mutableIntStateOf(0) }
        Choices(listOf("精力充沛", "平稳推进", "疲惫收尾"), mood.ordinal) { mood = EnergyLevel.entries[it] }
        Choices(listOf("不限", "30m", "60m", "90m"), available) { available = it }
        val picks = PlanRecommendationEngine.recommend(mood, (available * 30).takeIf { it > 0 }, week.items, week.focusedSeconds)
        if (picks.isEmpty()) Text("暂时没有合适的任务，先休息一下吧。", color = palette.onSurfaceVariant)
        picks.forEach { pick ->
            Panel({ start(pick.item) }) {
                Text(pick.item.label, style = type.titleMedium)
                Text(pick.reason, style = type.bodyMedium)
                Text("去专注  ›", color = palette.primary)
            }
        }
    }
    if (showcase) ShowcaseSheet(week, today, vm) { showcase = false }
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
                    Button({ start(row) }) { Text("去专注") }
                    OutlinedButton({ details = null; manual = row }) { Text("补录专注") }
                }
                TextButton({ context.copyText(quickLine(plan,row,date = today.toString(),
                    seconds = week.focusedSeconds[row.id] ?: 0L)) }) { Text("复制速记行") }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton({ details = null; task = row }) { Text("编辑任务") }
                    TextButton({ toggle(row); details = null }) {
                        Text(if (row.externalStatus == PlanItemStatus.DONE) "标记未完成" else "标记已完成")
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
                deleting = null
                vm.submit {
                    if (whole) vm.plans.deletePlan(id) else vm.plans.deleteItem(id)
                    details = null
                }
            }) { Text("确认删除") } },
            dismissButton = { TextButton({ deleting = null }) { Text("取消") } })
    }
}

@Composable
private fun FoldArrow(closed: Boolean) {
    val angle by animateFloatAsState(if (closed) -90f else 0f, ExpandSpring(), label = "折叠")
    Icon(Icons.Outlined.ExpandMore, null, Modifier.rotate(angle))
}

@Composable
private fun PlanCard(row: PlanItem, seconds: Long, toggle: () -> Unit, open: () -> Unit) {
    val done = row.externalStatus == PlanItemStatus.DONE
    val feedback = LocalHapticFeedback.current
    val scale by animateFloatAsState(if (done) 1.12f else 1f, SnappySpring(), label = "勾选")
    val ratio = seconds / (row.estimatedMinutes * 60f)
    val ink = if (ratio > 1f) Color(0xff379b80) else palette.primary
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = open).padding(end = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton({
            feedback.performHapticFeedback(HapticFeedbackType.LongPress)
            toggle()
        }, Modifier.size(48.dp)) {
            Icon(if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                if (done) "标记「${row.label}」未完成" else "标记「${row.label}」已完成",
                Modifier.scale(scale), tint = if (done) palette.primary else palette.outline)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(row.label, Modifier.weight(1f), style = type.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${seconds / 60}/${row.estimatedMinutes}m", style = type.labelMedium, color = ink)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("●  ", style = type.labelSmall, color = when (row.energyLevel) {
                    EnergyLevel.HIGH -> Color(0xffbb8735)
                    EnergyLevel.MEDIUM -> Color(0xff577bc5)
                    EnergyLevel.LOW -> Color(0xff409b84)
                })
                val priority = when (row.priority) {
                    PlanPriority.MUST -> "必做"
                    PlanPriority.OPTIONAL -> "选做"
                    else -> ""
                }
                Text(listOf(priority, "难度 ${row.difficultyAnchor.fixed()}", row.externalNote)
                    .filter { it.isNotBlank() }.joinToString(" · "), style = type.labelMedium,
                    color = palette.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            LinearProgressIndicator(progress = { ratio.coerceAtMost(1f) },
                modifier = Modifier.fillMaxWidth().height(2.dp), color = ink,
                strokeCap = androidx.compose.ui.graphics.StrokeCap.Round, drawStopIndicator = {})
        }
    }
}
