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
    val active = plans.filter { date.toString() in it.weekStart..it.weekEnd || selected.any { row -> row.planId == it.id } }
    val options = items.filter { !it.isArchived && active.any { p -> p.id == it.planId } }
    if (options.isEmpty() && ids.isEmpty() && session == null && !locked) return
    val context = LocalContext.current
    var show by remember { mutableStateOf(false) }
    val label = when {
        selected.size != ids.size -> "计划项已删除，请重选"
        selected.isNotEmpty() -> selected.joinToString("、") { it.label }
        locked -> "不挂靠"
        session != null -> "挂靠计划项"
        else -> "自动匹配"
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
    if (show) {
        var chosen by remember { mutableStateOf(selected.filterNot { it.isArchived }.map { it.id }) }
        fun choose(rows: List<PlanItem>, lock: Boolean = true) {
            select(rows, lock)
            show = false
        }
        Sheet(if (single) "选择计划项" else "选择计划项（${chosen.size}/5）", { show = false }) {
            Row {
                if (session == null && allowAuto) TextButton({ choose(emptyList(), false) }) { Text("自动匹配") }
                TextButton({ choose(emptyList()) }) { Text("不挂靠") }
            }
            for (plan in active) {
                val groups = options.filter { it.planId == plan.id }.groupBy { it.groupName }
                if (groups.isNotEmpty()) Text(plan.sourceLabel, style = type.titleMedium)
                for ((group, rows) in groups) {
                    if (group.isNotBlank()) Text(group, style = type.labelLarge)
                    rows.forEach { row ->
                        val checked = row.id in chosen
                        TextButton({
                            if (single) choose(listOf(row))
                            else chosen = if (checked) chosen - row.id else chosen + row.id
                        }, Modifier.testTag("choice-${row.id}"), enabled = single || checked || chosen.size < 5) {
                            if (!single) Checkbox(checked, null)
                            Text(row.label)
                        }
                    }
                }
            }
            if (!single) Button({
                choose(chosen.map { id -> options.first { it.id == id } })
            }, Modifier.fillMaxWidth(), enabled = chosen.isNotEmpty() && chosen.all { id -> options.any { it.id == id } }) {
                Text("确认挂靠")
            }
        }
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
    var expanded by remember(row.revision) { mutableStateOf(false) }
    TextButton({ expanded = !expanded }) { Text(if (expanded) "收起时间分配" else "时间分配") }
    if (!expanded) return
    val revision = remember { row.revision }
    var values by remember { mutableStateOf(links.associate { it.planItemId to it.allocatedSeconds }) }
    val ids = values.keys.toList()
    fun shift(index: Int, delta: Int) {
        val id = ids[index]
        val next = values.toMutableMap()
        var left = kotlin.math.abs(delta)
        // Move time to/from the next items in binding order, preserving even sub-minute remainders.
        for (step in 1 until ids.size) {
            val other = ids[(index + step) % ids.size]
            val from = if (delta > 0) other else id
            val to = if (delta > 0) id else other
            val move = minOf(left, next.getValue(from))
            next[from] = next.getValue(from) - move
            next[to] = next.getValue(to) + move
            left -= move
            if (left == 0) break
        }
        values = next
    }
    ids.forEachIndexed { i, id ->
        val seconds = values.getValue(id)
        val label = items.find { it.id == id }?.label.orEmpty()
        Text("$label  ${seconds / 60} 分 ${seconds % 60} 秒", style = type.titleSmall)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            for (n in listOf(-5, -1, 1, 5)) {
                TextButton({ shift(i, n * 60) }, Modifier.testTag("shift-$id-$n"),
                    enabled = if (n > 0) seconds < row.actualSeconds else seconds > 0) {
                    Text(if (n > 0) "+${n}m" else "${n}m")
                }
            }
        }
    }
    Text("与下一项依次调剂，总时长不变。锁定后 AI 不再调整分配。", style = type.bodySmall)
    OutlinedButton({ vm.submit {
        check(vm.focus.updateAllocations(row.id, revision, values))
        expanded = false
    } }) { Text("锁定时间分配") }
}
