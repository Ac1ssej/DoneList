package com.donelist.app.data.ai

import kotlin.math.roundToInt

object SummaryTemplate {
    private val titles = listOf("【今日总览】", "【专注脉络】", "【成果与进展】", "【简评】")
    private val heading = Regex("""【[^【】\n]*】""")

    fun overviewLine(context: SummaryContext): String = with(context) {
        val minutes = focus.sumOf { it.actualSeconds.toLong() } / 60
        val duration = when {
            minutes < 60 -> "$minutes 分钟"
            minutes % 60 == 0L -> "${minutes / 60} 小时"
            else -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
        }
        val detail = if (minutes == 0L) "｜完成 ${tasks.size} 项记录"
            else "（${focus.size} 段，平均利用率 ${(focusEfficiency * 100).roundToInt()}%）"
        "【今日总览】专注 $duration$detail｜行动力 $actionScore 分"
    }

    fun validateAndNormalize(raw: String, context: SummaryContext): String? {
        val text = raw.lines().joinToString("\n") { it.trim() }.trim()
        val headers = heading.findAll(text).toList()
        if (headers.map { it.value } != titles || headers.first().range.first != 0) return null
        val bodies = headers.mapIndexed { index, header ->
            val start = header.range.first
            if (start > 0 && text[start - 1] != '\n') return null
            val end = headers.getOrNull(index + 1)?.range?.first ?: text.length
            text.substring(header.range.last + 1, end).trim()
        }
        if (bodies.any { it.isBlank() } || '\n' in bodies.first()) return null

        // Repeated time ranges still require a separate occurrence for each session.
        val timeline = bodies[1]
        val nextOccurrence = mutableMapOf<String, Int>()
        var previous = -1
        for (session in context.focus.sortedBy { it.orderIndex }) {
            val range = session.timeRange
            val at = timeline.indexOf(range, nextOccurrence[range] ?: 0)
            if (range.isBlank() || at <= previous) return null
            previous = at
            nextOccurrence[range] = at + range.length
        }
        return overviewLine(context) + "\n" + text.substring(headers[1].range.first)
    }
}
