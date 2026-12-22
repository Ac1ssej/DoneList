package com.donelist.app.ui.focus

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.donelist.app.ui.today.*
import com.donelist.app.ui.blueprint.PlanMultiChoice
import com.donelist.app.domain.engine.LogicalDay
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale

private val hm = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private fun defaultEnd(date: LocalDate, cutoff: Int) =
    if (date == LogicalDay.today(cutoff)) LocalTime.now().withSecond(0).withNano(0) else LocalTime.of(20, 0)

@Composable
internal fun ManualSessionSheet(
    initialDate: LocalDate, vm: TodayViewModel, initialTag: String = "", initialText: String = "",
    initialPlanId: String? = null, close: () -> Unit
) {
    val context = LocalContext.current
    val cutoff = vm.preferences.collectAsState().value?.dayCutoffHour ?: 0
    var date by rememberSaveable { mutableStateOf(initialDate) }
    var end by rememberSaveable { mutableStateOf(defaultEnd(date, cutoff)) }
    var start by rememberSaveable { mutableStateOf(end.minusMinutes(25)) }
    var tag by rememberSaveable { mutableStateOf(initialTag) }
    var text by rememberSaveable { mutableStateOf(initialText) }
    var planIds by rememberSaveable { mutableStateOf(listOfNotNull(initialPlanId)) }
    var locked by rememberSaveable { mutableStateOf(initialPlanId != null) }
    var custom by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val (from, to) = LogicalDay.resolveManualWindow(date, start, end, cutoff)
    val previous = from.toLocalDate() < date
    val duration = Duration.between(from, to).toMinutes()
    val error = when {
        date > LogicalDay.today(cutoff) || to.toInstant() > Instant.now() -> "结束时间不能晚于现在"
        duration !in 1L..480L -> "时长应为 1 到 480 分钟"
        from.toEpochSecond() < 0 -> "请选择有效的开始时间"
        else -> null
    }
    fun pick(time: LocalTime, change: (LocalTime) -> Unit) {
        TimePickerDialog(context, { _, hour, minute -> change(LocalTime.of(hour, minute)) },
            time.hour, time.minute, true).show()
    }
    Sheet("补录专注", close) {
        TextButton(onClick = {
            DatePickerDialog(context, { _, year, month, day ->
                val selected = LocalDate.of(year, month + 1, day)
                if (selected != date && planIds.isNotEmpty()) { planIds = emptyList(); locked = false }
                date = selected
                end = defaultEnd(date, cutoff)
                start = end.minusMinutes(duration.takeIf { it in 1..480 } ?: 25)
            }, date.year, date.monthValue - 1, date.dayOfMonth).apply {
                datePicker.maxDate = System.currentTimeMillis()
                show()
            }
        }) { Text("结束日期   $date   ›") }
        val options = listOf(15, 25, 45, 60, 90)
        Choices(options.map { "${it}m" } + "自定义",
            options.indexOf(duration.toInt()).let { if (it < 0) options.size else it }) {
            if (it == options.size) custom = true else start = end.minusMinutes(options[it].toLong())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton({ pick(start) { start = it } }, Modifier.weight(1f)) {
                Text("${if (previous) "前一天" else "开始"}  ${start.format(hm)}")
            }
            OutlinedButton({ pick(end) { end = it } }, Modifier.weight(1f)) { Text("结束  ${end.format(hm)}") }
        }
        val hint = when {
            to.toLocalDate() > date -> "（次日凌晨）"
            previous -> "（跨午夜）"
            else -> ""
        }
        Text(error ?: "共 $duration 分钟，计入 $date$hint",
            style = type.labelLarge, color = if (error == null) palette.primary else palette.error)
        TagField(tag, vm) { tag = it }
        PlanMultiChoice(date, vm, planIds, locked) { items, lock ->
            planIds = items.map { it.id }
            locked = lock
            if (tag.isBlank()) tag = items.firstOrNull()?.tag.orEmpty()
        }
        ReflectionField(text) { text = it }
        Button(onClick = {
            saving = true
            vm.submit {
                try {
                    vm.focus.addManualSession(date, start, end, tag, text.trim(), planIds, locked)
                    close()
                } finally {
                    saving = false
                }
            }
        }, modifier = Modifier.fillMaxWidth(), enabled = !saving && error == null) {
            Text(if (text.isBlank()) "保存补录" else "保存并 AI 整理")
        }
    }
    if (custom) MinutesDialog("补录时长", duration.toInt().coerceIn(1, 480), { custom = false }, 480) {
        start = end.minusMinutes(it.toLong())
    }
}
