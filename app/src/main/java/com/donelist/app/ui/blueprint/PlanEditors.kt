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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

internal val energyNames = listOf("高脑力", "中等", "低耗能")
internal val PlanItem.statusText get() = if (externalStatus == PlanItemStatus.DONE) "已完成" else "未完成"

@Composable
private fun Field(label: String, text: String, lines: Int = 1, change: (String) -> Unit) {
    OutlinedTextField(text, change, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = lines == 1, maxLines = lines)
}

@Composable
private fun Save(label: String, enabled: Boolean, save: suspend () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    if (error.isNotBlank()) Text(error, color = palette.error)
    Button({
        busy = true
        scope.launch {
            try { save() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = if (e is IllegalArgumentException) e.message.orEmpty() else "未能保存，请检查存储空间" }
            finally { busy = false }
        }
    }, enabled = enabled && !busy, modifier = Modifier.fillMaxWidth()) { Text(label) }
}

@Composable
internal fun TrackEditor(plan: WeeklyPlan, vm: TodayViewModel, close: () -> Unit, saved: (WeeklyPlan) -> Unit) {
    var draft by remember { mutableStateOf(plan) }
    var budget by remember { mutableStateOf(plan.totalBudgetMinutes?.toString().orEmpty()) }
    val new = plan.createdAt == 0L
    Sheet(if (new) "新建轨道" else "编辑轨道信息", close) {
        Field("轨道名称", draft.sourceLabel) { draft = draft.copy(sourceLabel = it) }
        if (new) Field("开始日期 YYYY-MM-DD", draft.weekStart) { draft = draft.copy(weekStart = it) }
        else Text("开始日期  " + plan.weekStart)
        Field("结束日期 YYYY-MM-DD", draft.weekEnd) { draft = draft.copy(weekEnd = it) }
        Field("本周主题（选填）", draft.weekTheme) { draft = draft.copy(weekTheme = it) }
        Field("背景与节奏（选填）", draft.weeklyContext, 6) { draft = draft.copy(weeklyContext = it) }
        Field("预算分钟（留空取任务合计）", budget) { budget = it }
        Save("保存轨道", draft.sourceLabel.isNotBlank()) {
            val minutes = if (budget.isBlank()) null else requireNotNull(budget.toIntOrNull()) { "预算须为整数" }
            saved(vm.plans.savePlan(draft.copy(totalBudgetMinutes = minutes)))
        }
    }
}

@Composable
internal fun ItemEditor(item: PlanItem, tracks: List<WeeklyPlan>, vm: TodayViewModel,
                        newTrack: () -> Unit, close: () -> Unit) {
    var row by remember { mutableStateOf(item.copy(code = item.displayCode)) }
    var minutes by remember { mutableStateOf(item.estimatedMinutes.toString()) }
    var advanced by remember { mutableStateOf(false) }
    val steps = remember { mutableStateListOf<String>().apply { addAll(item.substeps) } }
    val new = item.createdAt == 0L
    Sheet(if (new) "添加本周任务" else "编辑任务", close) {
        if (new) {
            Choices(tracks.map { it.sourceLabel }, tracks.indexOfFirst { it.id == row.planId }) {
                row = row.copy(planId = tracks[it].id)
            }
            TextButton(newTrack) { Text("＋ 新建轨道") }
        } else {
            val track = tracks.find { it.id == row.planId }?.sourceLabel.orEmpty()
            Text(if (item.isAutoCode) track else "$track · ${item.displayCode}")
        }
        OutlinedTextField(row.title, { row = row.copy(title = it) }, Modifier.fillMaxWidth().testTag("planTitle"),
            singleLine = true, label = { Text("任务标题") })
        TagField(row.tag, vm, required = true) { row = row.copy(tag = it) }
        Field("预计分钟", minutes) { minutes = it }
        TextButton({ advanced = !advanced }) { Text(if (advanced) "收起校准" else "进阶校准") }
        if (advanced) {
            Field("短编号（选填，如 LA-4）", row.code) { row = row.copy(code = it) }
            if (!new && tracks.any { it.id == row.planId && !it.isManual })
                Text("改号会影响旧文件匹配，重新导入前请同步更新原文件。", style = type.bodySmall)
            Field("分组", row.groupName) { row = row.copy(groupName = it) }
            Choices(listOf("必做","普通","选做"), row.priority.ordinal) { row = row.copy(priority = PlanPriority.entries[it]) }
            Choices(energyNames, row.energyLevel.ordinal) { row = row.copy(energyLevel = EnergyLevel.entries[it]) }
            Text("难度锚点  ${row.difficultyAnchor}", style = type.titleSmall)
            Slider(row.difficultyAnchor.toFloat(), { row = row.copy(difficultyAnchor = (it * 100).roundToInt() / 100.0) },
                valueRange = 0.6f..2f, steps = 27)
            Text("0.60–0.85 整理泛读  ·  0.90–1.15 常规训练\n1.20–1.50 手算排错  ·  1.55–2.00 攻坚突破",
                style = type.bodySmall, color = palette.onSurfaceVariant)
            Field("难点与易错处", row.difficultyContext, 6) { row = row.copy(difficultyContext = it) }
            steps.forEachIndexed { i, text ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(text, { steps[i] = it }, Modifier.weight(1f), label = { Text("子步骤 ${i+1}") })
                    TextButton({ steps.removeAt(i) }) { Text("移除") }
                }
            }
            if (steps.size < 10) TextButton({ steps.add("") }) { Text("＋ 添加子步骤") }
            Field("验收标准", row.doneCriteria, 4) { row = row.copy(doneCriteria = it) }
            Field("建议时段", row.suggestedWindow) { row = row.copy(suggestedWindow = it) }
            Choices(listOf("未完成","已完成"), row.externalStatus.ordinal) {
                row = row.copy(externalStatus = PlanItemStatus.entries[it])
            }
            Field("备注", row.externalNote, 4) { row = row.copy(externalNote = it) }
        }
        Save("保存任务", row.title.isNotBlank() && row.tag.isNotBlank() && tracks.any { it.id == row.planId }) {
            vm.plans.saveItem(row.copy(estimatedMinutes = requireNotNull(minutes.toIntOrNull()) { "时长须为整数" },
                substepsJson = Json.encodeToString(steps.toList())))
            close()
        }
    }
}
