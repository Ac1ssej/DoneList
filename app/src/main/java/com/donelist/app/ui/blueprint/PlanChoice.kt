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

internal val PlanItem.label get() = "$code · $title"

@Composable
internal fun PlanChoice(date: LocalDate, vm: TodayViewModel, id: String?, locked: Boolean,
                        session: FocusSession? = null, select: (PlanItem?, Boolean) -> Unit) {
    val data by remember { vm.plans.catalog }.collectAsState(null)
    val (plans, items) = data ?: return
    val selected = items.find { it.id == id }
    val active = plans.filter { date.toString() in it.weekStart..it.weekEnd }
    val options = items.filter { !it.isArchived && active.any { p -> p.id == it.planId } }
    if (options.isEmpty() && id == null && session == null && !locked) return
    val context = LocalContext.current
    var show by remember { mutableStateOf(false) }
    val label = selected?.label ?: when {
        id != null -> "计划项已删除，请重选"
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
            context.copyText(quickLine(plans.find { it.id == selected?.planId }, selected, session))
        }) { Icon(Icons.Outlined.ContentCopy, "复制速记行") }
    }
    if (show) Sheet("选择计划项", { show = false }) {
        fun choose(item: PlanItem?, lock: Boolean = true) {
            select(item, lock)
            show = false
        }
        Row {
            if (session == null) TextButton({ choose(null, false) }) { Text("自动匹配") }
            TextButton({ choose(null) }) { Text("不挂靠") }
        }
        for (plan in active) {
            val groups = options.filter { it.planId == plan.id }.groupBy { it.groupName }
            if (groups.isNotEmpty()) Text(plan.sourceLabel, style = type.titleMedium)
            for ((group, rows) in groups) {
                if (group.isNotBlank()) Text(group, style = type.labelLarge)
                rows.forEach { row ->
                    TextButton({ choose(row) }) { Text(row.label) }
                }
            }
        }
    }
}

@Composable
internal fun SessionPlan(row: FocusSession, vm: TodayViewModel) {
    PlanChoice(LocalDate.parse(row.dateKey), vm, row.planItemId, row.planMatchLocked, row) { item, _ ->
        vm.submit { vm.focus.bindPlanItem(row.id, item?.id) }
    }
}
