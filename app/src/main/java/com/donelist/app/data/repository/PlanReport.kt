package com.donelist.app.data.repository

import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.model.PlanItemStatus
import java.time.LocalDate
import java.util.Locale

private fun String.cell() = replace("|", "\\|").replace(Regex("[\r\n]+"), " ")

fun quickLine(plan: WeeklyPlan?, item: PlanItem?, session: FocusSession? = null,
              date: String = session?.dateKey ?: LocalDate.now().toString(),
              seconds: Long = session?.actualSeconds?.toLong() ?: 0): String {
    val group = item?.groupName?.ifBlank { plan?.sourceLabel.orEmpty() } ?: session?.tag.orEmpty()
    val title = item?.let { (it.displayCode + " " + it.title).trimStart() } ?: session?.tag.orEmpty().ifBlank { "专注" }
    val note = session?.reflection.orEmpty().ifBlank { item?.externalNote.orEmpty() }
    return listOf(date.takeLast(5).replace('-', '.'), group, "$title · ${seconds / 60} min", note)
        .joinToString(" | ", "| ", " |") { it.cell() }
}

data class PlanWeek(
    val start: String, val end: String, val plans: List<WeeklyPlan>, val items: List<PlanItem>,
    val sessions: List<FocusSession>, val records: List<DoneRecord>, val links: List<FocusPlanLink> = emptyList()
) {
    val weekFocus = sessions.filter { it.dateKey in start..end }.distinctBy { it.id }
    val weekDone = records.filter { it.dateKey in start..end }
    private val sessionIds = weekFocus.map { it.id }.toSet()
    val weekLinks = links.filter { it.sessionId in sessionIds }
    val totalSeconds = weekFocus.sumOf { it.actualSeconds.toLong() }
    val focusedSeconds = links.groupBy { it.planItemId }.mapValues { (_, rows) -> rows.sumOf { it.allocatedSeconds.toLong() } }

    fun secondsFor(itemIds: Set<String>) = weekLinks.filter { it.planItemId in itemIds }.sumOf { it.allocatedSeconds.toLong() }

    fun budget(track: WeeklyPlan) = track.totalBudgetMinutes?.toLong()
        ?: items.filter { it.planId == track.id && !it.isArchived }.sumOf { it.estimatedMinutes.toLong() }

    fun report(trackId: String? = null) = buildString {
        val tracks = plans.filter { trackId == null || it.id == trackId }
        val selected = items.filter { trackId == null || it.planId == trackId }
        val ids = selected.map { it.id }.toSet()
        val total = if (trackId == null) totalSeconds else secondsFor(ids)
        val focus = weekFocus.associateBy { it.id }
        val byItem = weekLinks.groupBy { it.planItemId }
        val done = weekDone
        appendLine("# 本周战报 · $start – $end")
        appendLine("专注 ${total / 60} / 预算 ${tracks.sumOf { budget(it) }} min")
        for (track in tracks) {
            appendLine("## " + track.sourceLabel.cell())
            val groups = selected.filter { it.planId == track.id }.groupBy { it.groupName }
            for ((name, rows) in groups) {
                appendLine("### " + name.ifBlank { "未分组" }.cell())
                for (item in rows) {
                    val allocations = byItem[item.id].orEmpty()
                    val history = allocations.map { focus.getValue(it.sessionId) }
                    val status = if (item.externalStatus == PlanItemStatus.DONE) "已完成" else "未完成"
                    val mean = if (history.isEmpty()) "—" else "%.2f".format(Locale.ROOT, history.map { it.aiIntensity }.average())
                    appendLine("- ${item.label.cell()} · $status · " +
                        "${allocations.sumOf { it.allocatedSeconds.toLong() } / 60} / ${item.estimatedMinutes} min · 平均 AI 强度 $mean")
                    done.filter { it.planItemId == item.id }.forEach { appendLine("  - 成果 " + it.title.cell()) }
                    history.filter { it.reflection.isNotBlank() }.forEach { appendLine("  - 心得 " + it.reflection.cell().take(120)) }
                    if (item.externalNote.isNotBlank()) appendLine("  - 备注 " + item.externalNote.cell())
                }
            }
        }
        appendLine("## 计划外完成")
        val bound = weekLinks.map { it.sessionId }.toSet()
        weekFocus.filterNot { it.id in bound }.forEach {
            appendLine("- ${it.tag.cell()} · ${it.actualSeconds / 60} min ${it.reflection.cell()}")
        }
        done.filter { it.planItemId == null }.forEach { appendLine("- " + it.title.cell()) }
    }
}
