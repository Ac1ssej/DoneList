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

    override suspend fun generateDailySummary(context: SummaryContext): SummaryGeneration = with(context) {
        val text = buildString {
            val main = tasks.maxByOrNull { it.taskRawScore }?.task
            if (main != null) {
                append("今天完成了 ${tasks.size} 件事。")
                val amount = main.quantity
                if (amount != null) append("其中一笔是「${main.title}」，记了 ${amount.toString().removeSuffix(".0")}${main.unitLabel}。")
                else append("「${main.title}」取得了阶段性进展。")
                tasks.firstOrNull { it.task.feynmanReflection.isNotBlank() }?.let {
                    append("在「${it.task.title}」中记下了「${it.task.feynmanReflection}」。")
                }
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
