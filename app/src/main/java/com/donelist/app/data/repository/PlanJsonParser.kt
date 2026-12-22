package com.donelist.app.data.repository

import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.model.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class PlanDocument(val plan: WeeklyPlan, val items: List<PlanItem>) {
    val key get() = plan.sourceKey to plan.weekStart
}

object PlanJsonParser {
    private val number = Regex("""-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?""")
    private fun String.limit(field: String, max: Int, required: Boolean = false) = trim().also {
        require(!required || it.isNotEmpty()) { "$field 不能为空" }
        require(it.codePointCount(0, it.length) <= max) { "$field 最多 $max 字" }
    }

    fun validate(p: WeeklyPlan): WeeklyPlan = with(p) {
        require(sourceKey.none(Char::isISOControl)) { "sourceKey 含控制字符" }
        fun date(s: String) = runCatching { LocalDate.parse(s) }.getOrNull()
            ?.takeIf { s.length == 10 && it.year > 0 } ?: throw IllegalArgumentException("无效日期 $s")
        require(ChronoUnit.DAYS.between(date(weekStart), date(weekEnd)) in 0..13) { "日期范围须为 1–14 天" }
        require((totalBudgetMinutes ?: 0) in 0..10080) { "预算应为 0–10080 分钟" }
        copy(sourceKey = sourceKey.limit("sourceKey",64,true), sourceLabel = sourceLabel.limit("轨道名",32,true),
            weekTheme = weekTheme.limit("主题",40), weeklyContext = weeklyContext.limit("背景",300))
    }

    fun validate(item: PlanItem): PlanItem = with(item) {
        require(estimatedMinutes in 1..2880) { "预计时长应为 1–2880 分钟" }
        require(difficultyAnchor in 0.6..2.0) { "难度应为 0.6–2.0" }
        val steps = substeps.map { it.limit("子步骤",120) }.filter(String::isNotEmpty)
        require(steps.size <= 10) { "最多 10 条子步骤" }
        copy(code = code.limit("code",48,true), groupName = groupName.limit("分组",32),
            title = title.limit("标题",64,true), tag = tag.limit("标签",24),
            difficultyContext = difficultyContext.limit("难点",240), substepsJson = Json.encodeToString(steps),
            doneCriteria = doneCriteria.limit("验收标准",160), suggestedWindow = suggestedWindow.limit("建议时段",32),
            externalNote = externalNote.limit("备注",160))
    }

    private fun JsonObject.text(key: String, default: String? = null): String {
        val field = get(key) ?: return requireNotNull(default) { "缺少 $key" }
        require(field is JsonPrimitive && field.isString) { "$key 应为文本" }
        return field.content
    }

    private fun JsonObject.numeric(key: String): String {
        val field = get(key)
        require(field is JsonPrimitive && !field.isString && number.matches(field.content)) { "$key 应为数字" }
        return field.content
    }

    private fun JsonObject.integer(key: String) = requireNotNull(numeric(key).toIntOrNull()) { "$key 应为整数" }

    fun parse(input: String): PlanDocument {
        val text = input.trim().removePrefix("\uFEFF")
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        require(start >= 0 && end > start && (text.take(start) + text.drop(end + 1)).none { it in "{}[]" }) {
            "请提供一个完整的 JSON 对象，不能使用数组"
        }
        val raw = text.substring(start, end + 1)
        val root = try { Json.parseToJsonElement(raw).jsonObject }
            catch (_: IllegalArgumentException) { throw IllegalArgumentException("JSON 格式有误，检查围栏、多个对象、注释或尾逗号") }
        require(root.integer("planSchemaVersion") == 1) { "不支持此计划版本，请升级 App" }
        val plan = validate(WeeklyPlan(sourceKey = root.text("sourceKey"), sourceLabel = root.text("sourceLabel"),
            weekStart = root.text("weekStart"), weekEnd = root.text("weekEnd"), weekTheme = root.text("weekTheme",""),
            weeklyContext = root.text("weeklyContext",""), totalBudgetMinutes = root["totalBudgetMinutes"]
                ?.takeUnless { it == JsonNull }?.let { root.integer("totalBudgetMinutes") }, rawJson = raw, createdAt = 0))
        val array = root["items"]
        require(array is JsonArray && array.size in 1..100) { "items 应包含 1–100 项" }
        val codes = mutableSetOf<String>()
        val items = array.mapIndexed { index, element ->
            require(element is JsonObject) { "第 " + (index+1) + " 项应为对象" }
            with(element) {
                val steps = get("substeps") ?: JsonArray(emptyList())
                require(steps is JsonArray && steps.all { it is JsonPrimitive && it.isString }) { "substeps 应为文本数组" }
                val code = text("code").trim()
                require(codes.add(code)) { "重复编号 $code" }
                validate(PlanItem(planId = plan.id, code = code, title = text("title"), groupName = text("group",""),
                    tag = text("tag",""), priority = PlanPriority.valueOf(text("priority","NORMAL")),
                    energyLevel = EnergyLevel.valueOf(text("energyLevel","MEDIUM")),
                    estimatedMinutes = integer("estimatedMinutes"), difficultyAnchor = numeric("difficultyAnchor").toDouble(),
                    difficultyContext = text("difficultyContext",""), substepsJson = steps.toString(),
                    doneCriteria = text("doneCriteria",""), suggestedWindow = text("suggestedWindow",""),
                    externalStatus = PlanItemStatus.valueOf(text(if ("status" in this) "status" else "externalStatus", "PENDING")),
                    externalNote = text("externalNote",""), sortOrder = index, createdAt = 0))
            }
        }
        return PlanDocument(plan, items)
    }
}
