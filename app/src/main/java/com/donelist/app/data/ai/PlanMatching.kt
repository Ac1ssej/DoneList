package com.donelist.app.data.ai

import com.donelist.app.data.local.dao.PlanDao
import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.model.PlanPriority
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private fun String.normal() = trim().lowercase().replace(Regex("\\s+"), " ")
private val terms = Regex("[a-zA-Z]+[0-9]*|[0-9]+|[一-龥]+")
private fun String.keywords() = terms.findAll(lowercase()).flatMap {
    if (it.value.first() in '一'..'龥') it.value.windowed(2) else listOf(it.value)
}.filter { it.length >= 2 && it !in listOf("完成","复习","整理","证明","推导","练习","总结","笔记","阅读","调试") }.toSet()

private fun hasCode(text: String, code: String) =
    Regex("(?<![a-zA-Z0-9_-])" + Regex.escape(code) + "(?![a-zA-Z0-9_-])", RegexOption.IGNORE_CASE).containsMatchIn(text)

private fun PlanItemPrompt.rank(text: String, tag: String): Int {
    val codeHit = hasCode(text,code)
    val overlap = title.keywords().count { it in text.lowercase() }
    return when {
        codeHit && !ambiguousCode -> 10000
        overlap > 0 -> (if (codeHit) 1000 else 10) + overlap
        !ambiguousTag && tag.isNotBlank() && this.tag.normal() == tag.normal() -> 1
        else -> 0
    }
}

internal fun match(plans: List<PlanItemPrompt>, text: String, tag: String): PlanItemPrompt? {
    val scores = plans.map { it to it.rank(text,tag) }
    val best = scores.maxOfOrNull { it.second } ?: return null
    return scores.singleOrNull { it.second == best && best > 0 }?.first
}

internal fun PlanItemPrompt.evidence(phrases: List<String>) = substeps.filter { step ->
    phrases.any { phrase -> step.keywords().any { word ->
        if (word.first() in '一'..'龥') word in phrase else hasCode(phrase,word)
    } }
}

private fun PlanItem.prompt(label: String, full: Boolean) = PlanItemPrompt(
    id, code, label, groupName, title, tag, difficultyAnchor,
    if (full) difficultyContext else difficultyContext.limitChars(80), substeps, doneCriteria,
    if (full) externalNote else "", version = updatedAt, archived = isArchived
)

private suspend fun PlanDao.candidatePrompts(day: String, text: String, tag: String): List<PlanItemPrompt> {
    val rows = candidates(day)
    if (rows.isEmpty()) return emptyList()
    val tracks = covering(day).associate { it.id to it.sourceLabel }
    val tags = rows.groupingBy { it.tag.normal() }.eachCount()
    val codes = rows.groupingBy { it.code.normal() }.eachCount()
    val ranked = rows.map { row ->
        val prompt = row.prompt(tracks.getValue(row.planId), false).copy(
            ambiguousTag = tags.getValue(row.tag.normal()) > 1, ambiguousCode = codes.getValue(row.code.normal()) > 1)
        Triple(prompt, prompt.rank(text, tag), row)
    }.sortedWith(compareByDescending<Triple<PlanItemPrompt, Int, PlanItem>> { it.second }
        .thenByDescending { it.third.priority == PlanPriority.MUST }.thenBy { it.third.sortOrder }.thenBy { it.third.id })
    val selected = mutableListOf<PlanItemPrompt>()
    var size = 2
    for ((prompt) in ranked) {
        val bytes = Json.encodeToString(prompt).toByteArray().size + if (selected.isEmpty()) 0 else 1
        if (size + bytes > 16384) continue
        selected += prompt
        size += bytes
        if (selected.size == 25) break
    }
    return selected
}

internal suspend fun PlanDao.inputFor(row: FocusSession): FocusReflectionInput {
    val input = row.analysisInput()
    if (row.planMatchLocked) {
        val item = row.planItemId?.let { item(it) }
        return input.copy(boundPlanItem = item?.prompt(plan(item.planId)?.sourceLabel.orEmpty(), true), planMatchLocked = true)
    }
    return input.copy(candidatePlanItems = candidatePrompts(row.dateKey, row.reflection, row.tag))
}

internal suspend fun PlanDao.inputFor(row: DoneRecord): TaskInput {
    val input = row.input()
    if (row.sourceFocusId != null) return input
    return input.copy(candidatePlanItems = candidatePrompts(row.dateKey, row.title + " " + row.detailNote, row.tag))
}

private fun PlanItemPrompt?.clean(steps: List<String>) =
    this?.substeps.orEmpty().filter { allowed -> steps.any { it.normal() == allowed.normal() } }.distinct()

internal fun FocusAnalysisResult.sanitize(input: FocusReflectionInput): FocusAnalysisResult {
    val target = input.boundPlanItem ?: input.candidatePlanItems.find { !input.planMatchLocked && it.id == matchedPlanItemId }
    return copy(matchedPlanItemId = target?.id, matchedSubsteps = target.clean(matchedSubsteps))
}

internal fun TaskEvaluation.sanitize(input: TaskInput): TaskEvaluation {
    val target = input.boundPlanItem ?: input.candidatePlanItems.find { it.id == matchedPlanItemId }
    return copy(matchedPlanItemId = target?.id, matchedSubsteps = target.clean(matchedSubsteps))
}
