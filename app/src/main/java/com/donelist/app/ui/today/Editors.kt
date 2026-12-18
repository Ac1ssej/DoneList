package com.donelist.app.ui.today

import androidx.compose.foundation.*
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
import java.time.LocalTime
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
private fun Modes(mode: RecordMode, change: (RecordMode) -> Unit) {
    Choices(listOf("量化", "阶段推进", "时长"), mode.ordinal) { change(RecordMode.entries[it]) }
}

@Composable
private fun NumberField(label: String, text: String, modifier: Modifier, update: (String) -> Unit) {
    OutlinedTextField(text, update, modifier, label = { Text(label) }, singleLine = true,
        isError = text.isNotBlank() && text.positive() == null,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
}

private fun String.positive() = toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
private fun RecordMode.unit() = when (this) {
    RecordMode.DURATION -> "分钟"
    RecordMode.QUANTIFIABLE -> "次"
    RecordMode.MILESTONE -> ""
}

@Composable
private fun Difficulty(value: Double, change: (Double) -> Unit) {
    Text("难度  ${value.fixed()}   ·   拖动后锁定", style = type.labelLarge)
    Slider(value.toFloat(), { change((it * 100).roundToInt() / 100.0) }, valueRange = 0.6f..2f)
}

@Composable
internal fun RecordEditor(day: String, old: DoneRecord?, preset: Habit?, habits: List<Habit>,
                          vm: TodayViewModel, close: () -> Unit) {
    val options = habits.filter { !it.isArchived || it.id == old?.habitId }
    var habit by remember { mutableStateOf(preset ?: habits.find { it.id == old?.habitId }) }
    var title by remember { mutableStateOf(old?.title ?: preset?.name.orEmpty()) }
    var mode by remember { mutableStateOf(old?.recordMode ?: preset?.recordMode ?: RecordMode.QUANTIFIABLE) }
    var quantity by remember { mutableStateOf(old?.quantity?.display() ?: if (mode == RecordMode.DURATION) "" else "1") }
    var unit by remember { mutableStateOf(old?.unitLabel ?: preset?.unitLabel ?: mode.unit()) }
    var level by remember { mutableStateOf(old?.milestoneLevel ?: MilestoneLevel.EXPLORE) }
    var detail by remember { mutableStateOf(old?.detailNote.orEmpty()) }
    var reflection by remember { mutableStateOf(old?.feynmanReflection.orEmpty()) }
    var manual by remember { mutableStateOf<Double?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val date = LocalDate.parse(day)
    val historical = date != LocalDate.now()
    Sheet(if (old != null) "编辑记录" else if (historical) "补记 · $day" else "记下已完成的事", close) {
        if (options.isNotEmpty()) Choices(listOf("不关联") + options.map { it.name },
            options.indexOfFirst { it.id == habit?.id } + 1) { index ->
            val next = options.getOrNull(index - 1)
            if (title.isBlank() || title == habit?.name) title = next?.name.orEmpty()
            habit = next
            next?.let {
                mode = it.recordMode
                unit = it.unitLabel
                quantity = if (mode == RecordMode.DURATION) "" else "1"
            }
        }
        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("完成了什么") }, singleLine = true)
        Modes(mode) {
            if (it != mode) {
                mode = it
                unit = habit?.takeIf { h -> h.recordMode == mode }?.unitLabel ?: mode.unit()
                quantity = if (mode == RecordMode.DURATION) "" else "1"
            }
        }
        if (mode == RecordMode.MILESTONE) {
            Choices(MilestoneLevel.entries.map { it.label }, level.ordinal) { level = MilestoneLevel.entries[it] }
        } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NumberField(if (mode == RecordMode.DURATION) "时长（分钟）" else "数量", quantity, Modifier.weight(1f)) { quantity = it }
            if (mode == RecordMode.QUANTIFIABLE) OutlinedTextField(unit, { unit = it }, Modifier.weight(1f),
                label = { Text("单位") }, singleLine = true, readOnly = habit?.recordMode == mode)
        }
        OutlinedTextField(detail, { detail = it }, Modifier.fillMaxWidth(), label = { Text("进展详述（选填）") }, maxLines = 4)
        OutlinedTextField(reflection, { reflection = it }, Modifier.fillMaxWidth(), label = { Text("一句话收获或卡点（选填）") }, maxLines = 3)
        val previous = old?.takeIf { it.habitId == habit?.id }
        Difficulty(manual ?: previous?.difficultyScore ?: habit?.defaultDifficulty ?: 1.0) { manual = it }
        if (old != null) {
            Text(old.difficultyReason + if (old.difficultyLocked) " · 已锁定" else "",
                color = palette.onSurfaceVariant, style = type.bodyMedium)
        }
        val staged = mode == RecordMode.MILESTONE
        Button(onClick = {
            val completedAt = date.atTime(LocalTime.now()).atZone(ZoneId.systemDefault()).toInstant()
            val base = old ?: DoneRecord(dateKey = day, title = title, recordMode = mode, completedAt = completedAt.toEpochMilli())
            val reference = previous?.takeIf { it.recordMode == mode }?.referenceQuantitySnapshot
                ?: habit?.takeIf { it.recordMode == mode }?.referenceQuantity
                ?: if (mode == RecordMode.DURATION) 60.0 else 1.0
            val row = base.copy(habitId = habit?.id, title = title.trim(), recordMode = mode,
                detailNote = detail.trim(), feynmanReflection = reflection.trim(), unitLabel = unit.trim(),
                quantity = quantity.positive().takeUnless { staged }, referenceQuantitySnapshot = reference,
                milestoneLevel = level.takeIf { staged })
            vm.submit { if (old == null) vm.done.add(row, manual) else vm.done.edit(row, manual) }
            close()
        }, modifier = Modifier.fillMaxWidth(), enabled = title.isNotBlank() && (staged || quantity.positive() != null)) {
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
internal fun HabitEditor(old: Habit?, vm: TodayViewModel, close: () -> Unit) {
    var name by remember { mutableStateOf(old?.name.orEmpty()) }
    var category by remember { mutableStateOf(old?.category ?: "学习") }
    var mode by remember { mutableStateOf(old?.recordMode ?: RecordMode.QUANTIFIABLE) }
    var unit by remember { mutableStateOf(old?.unitLabel ?: mode.unit()) }
    var reference by remember { mutableStateOf(old?.referenceQuantity?.display() ?: "1") }
    var minimum by remember { mutableStateOf(old?.minBaselineQuantity?.display().orEmpty()) }
    var difficulty by remember { mutableDoubleStateOf(old?.defaultDifficulty ?: 1.0) }
    var locked by remember { mutableStateOf(old?.difficultyLocked ?: false) }
    Sheet(if (old == null) "新建习惯" else "编辑习惯", close) {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("习惯名称") }, singleLine = true)
        val categories = listOf("科研", "编程", "学习", "阅读", "运动", "生活")
        Choices(categories, categories.indexOf(category)) { category = categories[it] }
        Modes(mode) {
            if (it != mode) {
                mode = it
                unit = mode.unit()
                reference = if (mode == RecordMode.DURATION) "60" else "1"
                minimum = ""
            }
        }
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
            val habit = old ?: Habit(name = name, category = category, recordMode = mode, createdAt = System.currentTimeMillis())
            val value = habit.copy(name = name.trim(), category = category, recordMode = mode, unitLabel = unit.trim(),
                referenceQuantity = requireNotNull(reference.positive()), minBaselineQuantity = minimum.positive(),
                difficultyLocked = locked, defaultDifficulty = difficulty,
                difficultyReason = if (locked) "习惯默认难度" else "")
            vm.submit { vm.done.saveHabit(value) }
            close()
        }, modifier = Modifier.fillMaxWidth(), enabled = name.isNotBlank() && reference.positive() != null &&
            (minimum.isBlank() || minimum.positive() != null)) { Text("保存习惯") }
        if (old != null) TextButton(onClick = { vm.submit { vm.done.archive(old.id, !old.isArchived) }; close() }) {
            Text(if (old.isArchived) "取消归档" else "归档习惯")
        }
    }
}
