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
import com.donelist.app.ui.today.*
import java.time.LocalDate
import com.donelist.app.domain.model.PlanItemStatus
import com.donelist.app.domain.engine.AllocationEngine
import kotlin.math.roundToInt
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy

internal fun Context.copyText(value: String) {
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("DoneList", value))
    if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
}

internal fun Context.copyPrompt() = copyText(assets.open("plan-prompt.txt").bufferedReader().use { it.readText() })


@Composable
internal fun PlanChoice(date: LocalDate, vm: TodayViewModel, id: String?, locked: Boolean, allowAuto: Boolean,
                        select: (PlanItem?, Boolean) -> Unit) {
    PlanMultiChoice(date, vm, listOfNotNull(id), locked, single = true, allowAuto = allowAuto) { items, lock ->
        select(items.firstOrNull(), lock)
    }
}

@Composable
internal fun PlanMultiChoice(
    date: LocalDate, vm: TodayViewModel, ids: List<String>, locked: Boolean,
    single: Boolean = false, allowAuto: Boolean = true, session: FocusSession? = null,
    select: (List<PlanItem>, Boolean) -> Unit
) {
    val catalog by vm.catalog.collectAsState()
    val (plans, items) = catalog ?: return
    val selected = ids.mapNotNull { id -> items.find { it.id == id } }
    val allValidOptions = remember(catalog, date, ids) {
        val active = plans.filter { date.toString() in it.weekStart..it.weekEnd || selected.any { row -> row.planId == it.id } }
        items.filter { !it.isArchived && active.any { p -> p.id == it.planId } }
    }
    if (allValidOptions.isEmpty() && ids.isEmpty() && session == null && !locked) return
    val context = LocalContext.current
    var show by remember { mutableStateOf(false) }
    val label = when {
        selected.size != ids.size -> "计划项已删除，请重选"
        selected.isNotEmpty() -> selected.joinToString("、") { it.label }
        locked -> "不挂靠"
        session != null && session.reflection.isNotBlank() -> "未自动命中 · 点此手选"
        else -> "自动匹配（写心得后识别）"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            AssistChip(onClick = { show = true }, label = {
                Text(if (session == null) "挂靠计划项 · $label" else label, maxLines = 2)
            })
        }
        if (session != null) IconButton(onClick = {
            val links = vm.links.value[session.id].orEmpty()
            val lines = selected.map { item ->
                quickLine(plans.find { it.id == item.planId }, item, session,
                    seconds = links.find { it.planItemId == item.id }?.allocatedSeconds?.toLong() ?: 0L)
            }
            context.copyText(if (lines.isEmpty()) quickLine(null, null, session) else lines.joinToString("\n"))
        }) { Icon(Icons.Outlined.ContentCopy, "复制速记行") }
    }
    if (show) PlanPicker(plans, allValidOptions, ids, single, session == null && allowAuto, { show = false }, select = select)
}

@Composable
internal fun PlanPicker(
    plans: List<WeeklyPlan>, allValidOptions: List<PlanItem>, ids: List<String>,
    single: Boolean, allowAuto: Boolean, close: () -> Unit, switching: Boolean = false,
    select: (List<PlanItem>, Boolean) -> Unit
) {
    val byId = remember(allValidOptions) { allValidOptions.associateBy { it.id } }
    var chosen by remember(ids) { mutableStateOf(ids.filter { it in byId }) }
    var query by remember { mutableStateOf("") }
    var track by remember { mutableStateOf<String?>(null) }
    var group by remember { mutableStateOf<String?>(null) }
    var showDone by remember { mutableStateOf(false) }
    val tracks = remember(plans, allValidOptions) { plans.filter { p -> allValidOptions.any { it.planId == p.id } } }
    val inTrack = remember(track, allValidOptions) { allValidOptions.filter { track == null || it.planId == track } }
    val groups = remember(inTrack) { inTrack.map { it.groupName }.distinct() }
    val completed = allValidOptions.count { it.externalStatus == PlanItemStatus.DONE }
    val visible = remember(inTrack, group, query, showDone) {
        val term = query.trim()
        inTrack.filter { row ->
            (showDone || row.externalStatus == PlanItemStatus.PENDING) && (group == null || group == row.groupName) &&
                (term.isEmpty() || listOf(row.title, row.code, row.groupName, row.tag).any { it.contains(term, true) })
        }.groupBy { it.planId }
    }
    fun choose(rows: List<PlanItem>, lock: Boolean = true) {
        select(rows, lock)
        close()
    }
    val title = if (switching) "切任务" else if (single) "选择计划项" else "选择计划项（${chosen.size}/5）"
    Sheet(title, close) {
        if (allValidOptions.size > 4 || tracks.size > 1 || groups.size > 1) {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("planSearch"),
                singleLine = true, label = { Text("搜索标题、编号、分组或标签") })
            if (tracks.size > 1) Choices(listOf("全部轨道") + tracks.map { it.sourceLabel },
                tracks.indexOfFirst { it.id == track } + 1) {
                track = tracks.getOrNull(it - 1)?.id
                group = null
            }
            if ((track != null || tracks.size == 1) && groups.size > 1) {
                Choices(listOf("全部分组") + groups.map { it.ifBlank { "未分组" } }, groups.indexOf(group) + 1) {
                    group = groups.getOrNull(it - 1)
                }
            }
        }
        if (!switching) {
            if (chosen.isNotEmpty()) Text("已选 · " + chosen.mapNotNull(byId::get).joinToString("、") { it.label },
                style = type.labelLarge, color = palette.primary)
            Row {
                if (allowAuto) TextButton({ choose(emptyList(), false) }) { Text("自动匹配") }
                TextButton({ choose(emptyList()) }) { Text("不挂靠") }
            }
        }
        if (visible.isEmpty()) Text("暂无可选任务", style = type.bodyMedium)
        for (plan in tracks) {
            val rows = visible[plan.id] ?: continue
            if (tracks.size > 1 && track == null) Text(plan.sourceLabel, style = type.titleMedium)
            for (row in rows) {
                val checked = row.id in chosen
                TextButton({
                    if (single) choose(listOf(row))
                    else chosen = if (checked) chosen - row.id else chosen + row.id
                }, Modifier.testTag("choice-${row.id}"), enabled = single || checked || chosen.size < 5) {
                    if (!single) Checkbox(checked, null)
                    Text(row.label)
                    if (row.externalStatus == PlanItemStatus.DONE) Text(" · 已完成", style = type.labelSmall)
                }
            }
        }
        if (completed > 0) Row(Modifier.fillMaxWidth().clickable { showDone = !showDone },
            verticalAlignment = Alignment.CenterVertically) {
            Text("显示已完成项 ($completed)", Modifier.weight(1f))
            Switch(showDone, { showDone = it }, Modifier.testTag("showCompleted"))
        }
        if (!single) Button({ choose(chosen.map(byId::getValue)) }, Modifier.fillMaxWidth(),
            enabled = chosen.isNotEmpty() && chosen.all { it in byId }) { Text("确认挂靠") }
    }
}

@Composable
internal fun SessionPlan(row: FocusSession, vm: TodayViewModel) {
    val links = vm.links.collectAsState().value[row.id].orEmpty()
    val items = vm.catalog.collectAsState().value?.second.orEmpty()
    val ids = links.map { it.planItemId }.ifEmpty { listOfNotNull(row.planItemId) }
    PlanMultiChoice(LocalDate.parse(row.dateKey), vm, ids, row.planMatchLocked, session = row) { selected, _ ->
        val updated = selected.map { it.id }
        if (updated != ids || !row.planMatchLocked) vm.submit { check(vm.focus.bindPlanItems(row.id, updated)) }
    }
    if (links.size > 1) Text(links.joinToString(" · ") { link ->
        val item = items.find { it.id == link.planItemId }
        val label = item?.displayCode?.ifBlank { item.title }.orEmpty()
        "$label ${link.allocatedSeconds / 60}m"
    }, style = type.labelLarge, color = palette.primary)
}

@Composable
internal fun AllocationEditor(row: FocusSession, vm: TodayViewModel) {
    val links = vm.links.collectAsState().value[row.id].orEmpty()
    if (links.size < 2) return
    val items = vm.catalog.collectAsState().value?.second.orEmpty()
    var expanded by remember(row.id, row.revision, links) { mutableStateOf(false) }
    TextButton({ expanded = !expanded }) { Text(if (expanded) "收起时间分配" else "时间分配") }
    if (!expanded) return
    var values by remember(row.id, row.revision, links) { mutableStateOf(links.associate { it.planItemId to it.allocatedSeconds }) }
    AllocationControls(row.actualSeconds, items, values) { values = it }
    Text("总时长不变。锁定后 AI 不再调整分配。", style = type.bodySmall)
    OutlinedButton({ vm.submit {
        check(vm.focus.updateAllocations(row.id, row.revision, values))
        expanded = false
    } }) { Text("锁定时间分配") }
}

internal fun allocationAt(actualSeconds: Int, values: Map<String, Int>, id: String, seconds: Int): Map<String, Int> {
    val fixed = seconds.coerceIn(0, actualSeconds)
    val others = values.keys.filterNot { it == id }
    val left = actualSeconds - fixed
    val rest = if (others.size == 1) listOf(left)
        else AllocationEngine.distribute(left, others.map { values.getValue(it).toDouble() })
    return values.toMutableMap().apply {
        put(id, fixed)
        others.forEachIndexed { i, key -> put(key, rest[i]) }
    }
}

@Composable
internal fun AllocationControls(actualSeconds: Int, items: List<PlanItem>, values: Map<String, Int>,
                                onChange: (Map<String, Int>) -> Unit) {
    values.entries.forEachIndexed { index, (id, seconds) ->
        val label = items.find { it.id == id }?.label.orEmpty()
        fun change(value: Int) = onChange(allocationAt(actualSeconds, values, id, value))
        Text("$label  ${seconds / 60} 分 ${seconds % 60} 秒", style = type.titleSmall)
        if (values.size != 2 || index == 0) {
            Slider(seconds.toFloat(), { position ->
                change(if (position >= actualSeconds) actualSeconds else (position / 60).roundToInt() * 60)
            }, Modifier.testTag("allocation-$id"), enabled = actualSeconds > 0,
                valueRange = 0f..actualSeconds.coerceAtLeast(1).toFloat())
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            for (n in listOf(-5, -1, 1, 5)) {
                TextButton({ change(seconds + n * 60) }, Modifier.testTag("shift-$id-$n"),
                    enabled = if (n > 0) seconds < actualSeconds else seconds > 0) {
                    Text(if (n > 0) "+${n}m" else "${n}m")
                }
            }
        }
    }
}
