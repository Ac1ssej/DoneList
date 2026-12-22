package com.donelist.app.data.ai

import com.donelist.app.domain.model.*
import com.donelist.app.domain.engine.AllocationEngine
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
        val plan = input.boundPlanItem ?: match(input.candidatePlanItems, text, input.tag)
        if (plan != null) {
            val evidence = achievements(text)
            val steps = plan.evidence(evidence)
            val effort = evidence.joinToString(" ").ifBlank { if (!negativeClause.containsMatchIn(text)) text else "" }
            val delta = when {
                listOf("题解","泛读","听课","整理","抄","浏览","回顾").any { it in effort } -> -0.16
                listOf("证明","推导","闭卷","独立","排错","调试","手算","攻克").any { it in effort } -> 0.14
                else -> 0.0
            }
            return TaskEvaluation((plan.difficultyAnchor + delta).coerceIn(0.6, 2.0), input.milestoneLevel,
                "参考蓝图难度 ${plan.difficultyAnchor} 和实际推进".limitChars(40), DifficultySource.AI_OFFLINE,
                plan.id, steps).sanitize(input)
        }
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
    private val action = Regex("完成|跑通|推导|证明|整理|学习|复习|实现|修正|修复|攻克|解决|突破|调试|排错|验证|复现|编写|写完|写了|写出|编译|背诵|背了|读完|读了|阅读|精读|看完|看了|刷了|做了|做完|练习|训练|测试|提交|通过|优化|重构|搭建|分析|总结|复盘|梳理|修改|更新|同步|记录|计算(?!机)|手算|默写|听完|听课|泛读|浏览|清理|打扫|跑步|运动|推进|学完|学了")
    private val futureClause = Regex("打算|计划(?!$)|准备|将要|想要|明天|下次|稍后|接下来|以后|还要|待办|需要|等会|希望")
    private val negativeClause = Regex("没|未能|尚未|未完成|未做|失败|不懂|不会|不能|无法|并未|没有|未证明|未通过|未解决|还未|不打算|卡在|卡住|卡点|卡壳|困难|只是提到|提及|提到|感觉|觉得|${futureClause.pattern}")
    private val boundary = Regex("[，,、]|然后|并且|顺手|接着|以及|同时|和|并(?=${action.pattern})|但是|但")
    private val intro = Regex("^(今天|这次|我|又|也|已经|独立|成功|终于|刚刚|顺利|还|继续|先|再|认真|闭卷|基本|主要|在[^，,]{1,12}下)*")

    private fun achievements(text: String): List<String> {
        val results = linkedSetOf<String>()
        for (sentence in text.split(Regex("[。；！？;!?\\n]+"))) {
            var current = ""
            var blocked = false
            var future = false
            fun flush() {
                if (current.isNotBlank()) results += current.removePrefix("完成了").trim()
                current = ""
            }
            var start = 0
            var join = ""
            fun consume(end: Int) {
                val part = sentence.substring(start,end).trim()
                if (part.isEmpty()) return
                val clause = part.replaceFirst(intro,"")
                val verb = action.find(clause)
                // A shared time marker also governs a list of actions after a comma.
                if (part.startsWith("今天") || part.startsWith("已经") || join == "但" || join == "但是") future = false
                if (futureClause.containsMatchIn(part)) future = true
                val invalid = negativeClause.containsMatchIn(part)
                val distinct = verb != null && (verb.range.first == 0 || clause.contains("了") ||
                    clause.endsWith("完成") || clause.endsWith("跑通"))
                when {
                    invalid || future -> {
                        flush()
                        blocked = true
                    }
                    blocked && join in listOf("、","和","以及","并","并且","然后") -> Unit
                    distinct && clause.removePrefix(verb!!.value).trim('了',' ').isNotBlank() -> {
                        flush()
                        blocked = false
                        current = part
                    }
                    current.isNotEmpty() && join !in listOf("但","但是","然后","顺手","接着") &&
                        !part.startsWith("很") && !part.startsWith("有点") -> current += join + part
                    else -> flush()
                }
            }
            for (separator in boundary.findAll(sentence)) {
                consume(separator.range.first)
                join = separator.value
                start = separator.range.last + 1
            }
            consume(sentence.length)
            flush()
        }
        return results.filter { it.isNotBlank() }.take(3)
    }

    private val duration = Regex("""半小时|(\d+(?:\.\d+)?)\s*(小时|分钟|min|m)(?![a-z])""", RegexOption.IGNORE_CASE)

    private fun timedWeights(input: FocusReflectionInput): Map<String, Double> {
        val plans = input.bindings
        if (plans.size < 2) return emptyMap()
        val known = mutableMapOf<String, Double>()
        for (clause in input.reflection.split(Regex("[，,。；！？;!?\\n]|然后|接着|并且"))) {
            if (negativeClause.containsMatchIn(clause)) continue
            val plan = match(plans, clause, "") ?: continue
            val seconds = duration.findAll(clause).sumOf {
                if (it.value == "半小时") 1800.0 else it.groupValues[1].toDouble() *
                    (if (it.groupValues[2] == "小时") 3600 else 60)
            }
            if (seconds > 0) known[plan.id] = (known[plan.id] ?: 0.0) + seconds
        }
        val total = known.values.sum()
        if (total <= 0 || total >= input.actualSeconds) return emptyMap()
        val rest = plans.filterNot { it.id in known }
        if (rest.isEmpty()) return known
        val shares = AllocationEngine.weightedByRemaining(input.actualSeconds - total.roundToInt(),
            rest.map { it.estimatedMinutes }, rest.map { it.focusedSeconds })
        rest.forEachIndexed { i, plan -> known[plan.id] = shares[i].toDouble() }
        return known
    }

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
        val phrases = achievements(text)
        val bound = input.bindings
        val primary = bound.firstOrNull() ?: if (input.planMatchLocked) null else
            match(input.candidatePlanItems, text + " " + phrases.joinToString(" "), input.tag)
        val assigned = phrases.map { phrase -> (match(bound, phrase, "") ?: primary) to phrase }
        val steps = assigned.groupBy({ it.first }, { it.second }).mapNotNull { (plan, rows) ->
            plan?.let { it.id to it.evidence(rows) }
        }.toMap()
        val tasks = assigned.map { (plan, phrase) ->
            val title = phrase.limitChars(30)
            val detail = if (phrase == title) "" else phrase
            val level = when {
                "攻克" in phrase || "突破" in phrase -> MilestoneLevel.BREAKTHROUGH
                "跑通" in phrase || "解决" in phrase -> MilestoneLevel.KEY_NODE
                else -> MilestoneLevel.EXPLORE
            }
            val rating = evaluateTask(TaskInput(phrase, "", "", RecordMode.MILESTONE, null, "", level, boundPlanItem = plan))
            ExtractedTaskItem(title, detail, rating.difficulty, level, rating.reason, plan?.id)
        }
        return FocusAnalysisResult(intensity, reason.limitChars(40), tasks, primary?.id,
            itemAllocations = timedWeights(input), matchedSubstepsByItem = steps).sanitize(input)
    }

    override suspend fun generateDailySummary(context: SummaryContext): SummaryGeneration = with(context) {
        val byFocus = tasks.groupBy { it.sourceFocusOrder }
        // User-entered titles, tags and notes must not introduce extra template headings.
        fun String.inline() = replace('【', '〔').replace('】', '〕').lines().joinToString(" ") { it.trim() }
        val text = buildString {
            appendLine(SummaryTemplate.overviewLine(context))
            appendLine("【专注脉络】")
            if (focus.isEmpty()) appendLine("· 今日以独立记录为主，无计时专注段。")
            for (session in focus.sortedBy { it.orderIndex }) {
                append("· ${session.timeRange}｜${session.tag.inline().ifBlank { "专注" }}｜")
                val plan = listOf(session.planCode, session.planTitle).filter { it.isNotBlank() }.joinToString(" ")
                if (plan.isNotEmpty()) append("${plan.inline()} · ")
                val linked = byFocus[session.orderIndex].orEmpty()
                if (linked.isNotEmpty()) append(linked.joinToString("、") { "「${it.task.title.inline()}」" })
                else if (session.reflection.isNotBlank()) append(session.reflection.inline().limitChars(40))
                else append("专注 ${session.actualSeconds / 60} 分钟")
                appendLine("（利用率 ${(session.efficiencyFactor * 100).roundToInt()}%）")
            }
            append("【成果与进展】")
            val advanced = weeklyPlans.flatMap { it.items }
            if (advanced.isNotEmpty()) {
                append(advanced.joinToString("、", postfix = "。") {
                    "${it.code.ifBlank { it.title }.inline()} 累计 ${it.minutes}/${it.estimatedMinutes} 分钟"
                })
            }
            val independent = byFocus[null].orEmpty()
            if (tasks.size > independent.size) append("专注中记录了 ${tasks.size - independent.size} 项成果。")
            for (row in independent) {
                append("${row.completedTime} 完成「${row.task.title.inline()}」")
                row.task.quantity?.let { append(" ${it.toString().removeSuffix(".0")}${row.task.unitLabel.inline()}") }
                append("。")
            }
            tasks.firstOrNull { it.task.feynmanReflection.isNotBlank() }?.let {
                append("在「${it.task.title.inline()}」中记下了「${it.task.feynmanReflection.inline()}」。")
            }
            if (advanced.isEmpty() && tasks.isEmpty()) append("未记录具体成果。")
            appendLine()
            append("【简评】近 7 天行动力日均 ${sevenDayAverage.roundToInt()} 分，活跃 $activeDays 天。")
            if (focus.isEmpty()) append("今天以独立记录为主。")
            else append("今天的平均利用率为 ${(focusEfficiency * 100).roundToInt()}%。")
        }
        SummaryGeneration(text, SummarySource.AI_OFFLINE)
    }

    override suspend fun testConnection() = ConnectionTestResult(true, "离线评估可用")
}
