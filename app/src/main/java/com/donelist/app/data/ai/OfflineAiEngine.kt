package com.donelist.app.data.ai

import com.donelist.app.domain.model.*
import kotlin.math.roundToInt

object OfflineAiEngine : AiEngine {
    private data class Topic(val label: String, val base: Double, val words: List<String>)
    private val topics = listOf(
        Topic("科研", 1.35, listOf("科研", "论文", "实验", "训练", "复现", "消融", "模型")),
        Topic("算法", 1.30, listOf("算法", "洛谷", "刷题", "动态规划", "图论", "线段树", "竞赛")),
        Topic("编程", 1.20, listOf("编程", "代码", "调试", "接口", "测试", "重构", "开发")),
        Topic("数学", 1.25, listOf("数学", "推导", "证明", "高数", "积分", "概率", "代数")),
        Topic("阅读", 0.95, listOf("阅读", "读书", "精读", "文献", "看书", "笔记")),
        Topic("运动", 1.05, listOf("运动", "跑步", "健身", "游泳", "骑行", "力量")),
        Topic("生活", 0.75, listOf("整理", "清洁", "打扫", "做饭", "洗衣", "收纳"))
    )
    private val deep = listOf("独立", "攻克", "解决", "突破", "验证", "推导", "优化", "首次")

    override suspend fun evaluateTask(input: TaskInput): TaskEvaluation {
        val text = input.title + " " + input.detailNote + " " + input.feynmanReflection
        val topic = topics.maxBy { t -> t.words.count { it in text } }
        val hits = topic.words.filter { it in text }
        val effort = deep.firstOrNull { it in text }
        val dense = text.filter(Char::isLetterOrDigit).toSet().size >= 24
        val base = if (hits.isEmpty()) 1.0 else topic.base
        val score = base + (hits.size - 1).coerceIn(0, 2) * 0.06 +
            (if (effort != null) 0.18 else 0.0) + (if (dense) 0.10 else 0.0)
        val reason = buildString {
            append(if (hits.isEmpty()) "日常事项" else "${topic.label}任务，涉及${hits.first()}")
            if (effort != null) append("，包含“$effort”")
            if (dense) append("，记录细节丰富")
        }
        return TaskEvaluation(score, input.milestoneLevel, reason.limitChars(40), DifficultySource.AI_OFFLINE)
    }

    private val positive = listOf("投入", "专注", "顺利", "攻克", "跑通", "推导", "高效", "沉浸")
    private val negative = listOf("走神", "分心", "刷手机", "困", "卡壳", "低效", "断断续续")
    private val split = Regex("[。；！？，、,;!?\\n]+|然后|并且|顺手|完成了")
    private val feelings = Regex("今天|现在|这次|感觉|觉得|有点|非常|特别|很|挺|太|一直|我|了|好|真|啊|呀|的|" +
        "开心|累|疲惫|焦虑|难过|烦|不错|状态|还行|一般|不太|没|不|卡壳很久|卡壳|断断续续|走神|分心|刷手机|困|投入|专注|顺利|高效|低效|沉浸")

    override suspend fun analyzeFocusReflection(input: FocusReflectionInput): FocusAnalysisResult {
        val text = input.reflection.trim()
        val balance = positive.count { it in text } - negative.count { it in text }
        val density = text.filter(Char::isLetterOrDigit).toSet().size.coerceAtMost(30) / 600.0
        val intensity = (1.0 + 0.08 * balance + density).coerceIn(0.75, 1.25)
        val reason = when {
            balance > 0 -> "心得中提到${positive.first { it in text }}，投入度较高"
            balance < 0 -> "心得中提到${negative.first { it in text }}，专注受到影响"
            else -> "按心得细节和实际投入估算"
        }
        val phrases = text.splitToSequence(split).map { it.trim() }.filter {
            it.replace(feelings, "").count(Char::isLetterOrDigit) >= 2
        }.distinct().take(3).toList().ifEmpty {
            if (text.isEmpty()) emptyList()
            else listOf("${input.tag.trim()}专注 ${input.actualSeconds / 60} 分钟")
        }
        val tasks = phrases.map { phrase ->
            val title = phrase.limitChars(30)
            val detail = if (phrase == title) "" else phrase
            val level = when {
                "攻克" in phrase || "突破" in phrase -> MilestoneLevel.BREAKTHROUGH
                "跑通" in phrase || "解决" in phrase -> MilestoneLevel.KEY_NODE
                else -> MilestoneLevel.EXPLORE
            }
            val rating = evaluateTask(TaskInput(title, detail, "", RecordMode.MILESTONE, null, "", level))
            ExtractedTaskItem(title, detail, rating.difficulty, level, rating.reason)
        }
        return FocusAnalysisResult(intensity, reason.limitChars(40), tasks)
    }

    override suspend fun generateDailySummary(context: SummaryContext): SummaryGeneration = with(context) {
        val byFocus = tasks.groupBy { it.sourceFocusOrder }
        val text = buildString {
            if (tasks.isNotEmpty()) append("今天完成了 ${tasks.size} 件事。")
            for (session in focus) {
                append("第${session.orderIndex}段 ${session.timeRange} ")
                append(session.tag.ifBlank { "专注" })
                append("，效率 ${(session.efficiencyFactor * 100).roundToInt()}%")
                val linked = byFocus[session.orderIndex].orEmpty()
                if (linked.isNotEmpty()) append("，完成了" + linked.joinToString("、") { "「${it.task.title}」" })
                else if (session.reflection.isNotBlank()) append("，记下了「${session.reflection.limitChars(40)}」")
                append("。")
            }
            for (row in byFocus[null].orEmpty()) {
                append("${row.completedTime} 完成「${row.task.title}」")
                row.task.quantity?.let { append(" ${it.toString().removeSuffix(".0")}${row.task.unitLabel}") }
                append("。")
            }
            tasks.firstOrNull { it.task.feynmanReflection.isNotBlank() }?.let {
                append("在「${it.task.title}」中记下了「${it.task.feynmanReflection}」。")
            }
            val seconds = focus.sumOf { it.actualSeconds.toLong() }
            if (seconds > 0) {
                append("专注 ${seconds / 60} 分钟，时间利用率 ${(focusEfficiency * 100).roundToInt()}%。")
            }
            append("今日行动力 $actionScore 分，近 7 天日均 ${sevenDayAverage.roundToInt()} 分，活跃 $activeDays 天。")
        }
        SummaryGeneration(text, SummarySource.AI_OFFLINE)
    }

    override suspend fun testConnection() = ConnectionTestResult(true, "离线评估可用")
}
