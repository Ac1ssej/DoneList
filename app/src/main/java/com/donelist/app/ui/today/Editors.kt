package com.donelist.app.ui.today

import androidx.compose.foundation.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import com.donelist.app.ui.focus.ManualSessionSheet
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.model.*
import java.time.LocalDate
import com.donelist.app.domain.engine.LogicalDay
import com.donelist.app.ui.blueprint.PlanChoice
import java.time.ZoneId
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Sheet(title: String, close: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = close, containerColor = palette.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = type.titleLarge)
            content()
        }
    }
}

@Composable
internal fun Choices(items: List<String>, selected: Int, choose: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { i, name ->
            FilterChip(selected == i, onClick = { choose(i) }, label = { Text(name) })
        }
    }
}

@Composable
internal fun Segments(names: List<String>, current: Int, change: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().background(palette.surfaceVariant, RoundedCornerShape(16.dp)).padding(4.dp)) {
        names.forEachIndexed { index, name ->
            val active = index == current
            Surface(onClick = { change(index) }, modifier = Modifier.weight(1f).semantics { selected = active },
                shape = RoundedCornerShape(12.dp), color = if (active) palette.surface else Color.Transparent) {
                Box(Modifier.heightIn(min = 40.dp), contentAlignment = Alignment.Center) {
                    Text(name, style = type.labelLarge, color = if (active) palette.primary else palette.onSurfaceVariant)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TagField(tag: String, vm: TodayViewModel, required: Boolean = false, change: (String) -> Unit) {
    val recent by vm.done.recentTags.collectAsState(emptyList())
    var hiding by remember { mutableStateOf<String?>(null) }
    OutlinedTextField(tag, change, Modifier.fillMaxWidth().testTag("tag"), singleLine = true,
        label = { Text(if (required) "标签" else "标签（选填）") })
    val matches = remember(recent, tag) {
        if (tag.isBlank()) recent.take(2)
        else recent.asSequence().filter { it.contains(tag.trim(), ignoreCase = true) }.take(5).toList()
    }
    if (matches.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        matches.forEach { label ->
            Text(label, Modifier.background(palette.primaryContainer, CircleShape)
                .combinedClickable(onClick = { change(label) }, onLongClick = { hiding = label })
                .padding(14.dp, 9.dp), style = type.labelLarge, color = palette.onPrimaryContainer)
        }
    }
    hiding?.let { label ->
        AlertDialog(onDismissRequest = { hiding = null }, title = { Text("从快捷栏隐藏") },
            text = { Text("隐藏「$label」后，历史记录仍然保留。") },
            confirmButton = { TextButton(onClick = { vm.submit { vm.done.hideTag(label) }; hiding = null }) { Text("隐藏") } },
            dismissButton = { TextButton(onClick = { hiding = null }) { Text("取消") } })
    }
}

@Composable
private fun NumberField(label: String, text: String, modifier: Modifier, update: (String) -> Unit) {
    OutlinedTextField(text, update, modifier, label = { Text(label) }, singleLine = true,
        isError = text.isNotBlank() && text.positive() == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}

private fun String.positive() = toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
@Composable
private fun Difficulty(value: Double, change: (Double) -> Unit) {
    Text("难度  ${value.fixed()}   ·   拖动后锁定", style = type.labelLarge)
    Slider(value.toFloat(), { change((it * 100).roundToInt() / 100.0) }, valueRange = 0.6f..2f)
}

@Composable
internal fun RecordEditor(day: String, old: DoneRecord?, vm: TodayViewModel, close: () -> Unit) {
    var title by remember { mutableStateOf(old?.title.orEmpty()) }
    var tag by remember { mutableStateOf(old?.tag.orEmpty()) }
    var detail by remember { mutableStateOf(old?.detailNote.orEmpty()) }
    var reflection by remember { mutableStateOf(old?.feynmanReflection.orEmpty()) }
    var quantity by remember { mutableStateOf(old?.quantity?.display().orEmpty()) }
    var manual by remember { mutableStateOf<Double?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var supplement by remember { mutableStateOf(false) }
    val date = LocalDate.parse(day)
    val cutoff = vm.preferences.collectAsState().value?.dayCutoffHour ?: 0
    var planId by remember { mutableStateOf(old?.planItemId) }
    var locked by remember { mutableStateOf(old?.planMatchLocked == true) }
    if (supplement) {
        ManualSessionSheet(date, vm, tag, listOf(title, reflection).filter { it.isNotBlank() }.joinToString("。"), close = close)
        return
    }
    val heading = if (old != null) "编辑记录" else if (date == LogicalDay.today(cutoff)) "随手记" else "补记 · $day"
    Sheet(heading, close) {
        if (old == null) TextButton(onClick = { supplement = true }) { Text("改为补录一段专注 →") }
        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth().testTag("taskTitle"),
            label = { Text("一句话做了什么") }, singleLine = true)
        TagField(tag, vm) { tag = it }
        if (old?.sourceFocusId == null) PlanChoice(date, vm, planId, locked, allowAuto = old?.planMatchLocked != true) { item, lock ->
            planId = item?.id
            locked = lock
        }
        if (old != null) {
            if (old.quantity != null) NumberField("数量（${old.unitLabel}）", quantity, Modifier.fillMaxWidth()) { quantity = it }
            OutlinedTextField(detail, { detail = it }, Modifier.fillMaxWidth(), label = { Text("详情") }, maxLines = 4)
        }
        OutlinedTextField(reflection, { reflection = it }, Modifier.fillMaxWidth().testTag("takeaway"),
            label = { Text("一句话收获（选填）") }, maxLines = 3)
        if (old != null) {
            Difficulty(manual ?: old.difficultyScore) { manual = it }
            Text(old.difficultyReason + if (old.difficultyLocked) " · 已锁定" else "",
                color = palette.onSurfaceVariant, style = type.bodyMedium)
        }
        Button(onClick = {
            val base = old ?: DoneRecord(dateKey = day, title = title, recordMode = RecordMode.MILESTONE,
                milestoneLevel = MilestoneLevel.EXPLORE,
                completedAt = if (date == LogicalDay.today(cutoff)) System.currentTimeMillis()
                    else date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        .coerceAtMost(System.currentTimeMillis()))
            val row = base.copy(planItemId = planId, planMatchLocked = locked, title = title.trim(), tag = tag.trim(), detailNote = detail.trim(),
                feynmanReflection = reflection.trim(), quantity = quantity.positive())
            vm.submit { if (old == null) vm.done.add(row) else check(vm.done.edit(row, manual)) }
            close()
        }, modifier = Modifier.fillMaxWidth(), enabled = title.isNotBlank() && (old?.quantity == null || quantity.positive() != null)) {
            Text("保存记录")
        }
        if (old != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { confirmDelete = true }) { Text("删除记录", color = palette.error) }
            TextButton(onClick = { vm.submit { vm.done.reevaluate(old.id) }; close() }) { Text("AI 重评") }
        }
    }
    if (confirmDelete && old != null) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text("删除这条记录？") }, text = { Text(old.title) },
        confirmButton = { TextButton(onClick = { vm.submit { vm.done.delete(old.id) }; close() }) { Text("删除") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } })
}

@Composable
internal fun HabitEditor(old: Habit, vm: TodayViewModel, close: () -> Unit) {
    var name by remember { mutableStateOf(old.name) }
    var category by remember { mutableStateOf(old.category) }
    val mode = old.recordMode
    var unit by remember { mutableStateOf(old.unitLabel) }
    var reference by remember { mutableStateOf(old.referenceQuantity.display()) }
    var minimum by remember { mutableStateOf(old.minBaselineQuantity?.display().orEmpty()) }
    var difficulty by remember { mutableDoubleStateOf(old.defaultDifficulty) }
    var locked by remember { mutableStateOf(old.difficultyLocked) }
    Sheet("编辑习惯", close) {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("习惯名称") }, singleLine = true)
        val categories = listOf("科研", "编程", "学习", "阅读", "运动", "生活")
        Choices(categories, categories.indexOf(category)) { category = categories[it] }
        if (mode != RecordMode.MILESTONE) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                NumberField("单日基准量", reference, Modifier.weight(1f)) { reference = it }
                OutlinedTextField(unit, { unit = it }, Modifier.weight(1f), label = { Text("单位") },
                    singleLine = true, readOnly = mode == RecordMode.DURATION)
            }
            NumberField("微习惯底线（留空关闭）", minimum, Modifier.fillMaxWidth()) { minimum = it }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("锁定默认难度", Modifier.weight(1f))
            Switch(locked, { locked = it })
        }
        if (locked) Difficulty(difficulty) { difficulty = it }
        Button(onClick = {
            val value = old.copy(name = name.trim(), category = category, recordMode = mode, unitLabel = unit.trim(),
                referenceQuantity = requireNotNull(reference.positive()), minBaselineQuantity = minimum.positive(),
                difficultyLocked = locked, defaultDifficulty = difficulty,
                difficultyReason = if (locked) "习惯默认难度" else "")
            vm.submit { vm.done.saveHabit(value) }
            close()
        }, modifier = Modifier.fillMaxWidth(), enabled = name.isNotBlank() && reference.positive() != null &&
            (minimum.isBlank() || minimum.positive() != null)) { Text("保存习惯") }
        TextButton(onClick = { vm.submit { vm.done.archive(old.id, !old.isArchived) }; close() }) {
            Text(if (old.isArchived) "取消归档" else "归档习惯")
        }
    }
}
