package com.donelist.app.data.ai

import com.donelist.app.data.local.dao.PlanDao
import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.model.PlanPriority
import com.donelist.app.domain.model.AllocationSource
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
    val codeHit = code.isNotBlank() && hasCode(text, code)
    if (codeHit && !ambiguousCode) return 10000
    fun String.hits() = keywords().count { word ->
        if (word.first() in '一'..'龥') word in text else hasCode(text, word)
    }
    val titleHits = title.hits()
    if (titleHits > 0) return 200 + titleHits * 10 + if (codeHit) 50 else 0
    val stepHits = substeps.joinToString(" ").hits()
    if (stepHits > 0) return 100 + stepHits * 5
    if (!ambiguousTag && tag.isNotBlank() && this.tag.normal() == tag.normal()) return 60
    return if (group.hits() > 0) 40 else 0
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
    id, displayCode, label, groupName, title, tag, difficultyAnchor,
    if (full) difficultyContext else difficultyContext.limitChars(80), substeps, doneCriteria,
    if (full) externalNote else "", version = updatedAt, archived = isArchived, estimatedMinutes = estimatedMinutes
)

private suspend fun PlanDao.candidatePrompts(day: String, text: String, tag: String, keepId: String?): List<PlanItemPrompt> {
    val rows = candidates(day, keepId)
    if (rows.isEmpty()) return emptyList()
    val tracks = covering(day).associate { it.id to it.sourceLabel }
    val tags = rows.groupingBy { it.tag.normal() }.eachCount()
    val codes = rows.groupingBy { it.code.normal() }.eachCount()
    val ranked = rows.map { row ->
        val prompt = row.prompt(tracks.getValue(row.planId), false).copy(
            ambiguousTag = tags.getValue(row.tag.normal()) > 1, ambiguousCode = codes.getValue(row.code.normal()) > 1)
        Triple(prompt, prompt.rank(text, tag), row)
    }.sortedWith(compareByDescending<Triple<PlanItemPrompt, Int, PlanItem>> { it.first.id == keepId }
        .thenByDescending { it.second }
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

internal suspend fun PlanDao.inputFor(row: FocusSession, includeProgress: Boolean = false): FocusReflectionInput {
    val input = row.analysisInput()
    val links = linksForSession(row.id)
    if (row.planMatchLocked || links.size > 1 || links.any { it.allocationSource >= AllocationSource.CHECKPOINT }) {
        val bound = links.map { link ->
            val item = requireNotNull(item(link.planItemId))
            val prompt = item.prompt(plan(item.planId)?.sourceLabel.orEmpty(), true)
            if (includeProgress) prompt.copy(focusedSeconds = seconds(item.id) - link.allocatedSeconds) else prompt
        }
        return input.copy(boundPlanItem = bound.firstOrNull(), boundPlanItems = bound, planMatchLocked = true)
    }
    return input.copy(candidatePlanItems = candidatePrompts(row.dateKey, row.reflection, row.tag, row.planItemId))
}

internal suspend fun PlanDao.inputFor(row: DoneRecord): TaskInput {
    val input = row.input()
    if (row.sourceFocusId != null) return input
    if (row.planMatchLocked) {
        val item = row.planItemId?.let { item(it) }
        return input.copy(boundPlanItem = item?.prompt(plan(item.planId)?.sourceLabel.orEmpty(), true))
    }
    return input.copy(candidatePlanItems = candidatePrompts(row.dateKey, row.title + " " + row.detailNote, row.tag, row.planItemId))
}

private fun PlanItemPrompt?.clean(steps: List<String>) =
    this?.substeps.orEmpty().filter { allowed -> steps.any { it.normal() == allowed.normal() } }.distinct()

internal fun FocusAnalysisResult.sanitize(input: FocusReflectionInput): FocusAnalysisResult {
    val bound = input.bindings
    val primary = bound.firstOrNull() ?: input.candidatePlanItems.find { !input.planMatchLocked && it.id == matchedPlanItemId }
    val allowed = bound.ifEmpty { listOfNotNull(primary) }.associateBy { it.id }
    val steps = allowed.mapValues { (id, item) ->
        item.clean(matchedSubstepsByItem[id] ?: if (id == primary?.id) matchedSubsteps else emptyList())
    }
    val weights = itemAllocations.filterKeys { it in allowed }
    val valid = bound.isNotEmpty() && weights.size == bound.size && weights.values.all { it.isFinite() && it > 0 }
    return copy(matchedPlanItemId = primary?.id, matchedSubsteps = steps[primary?.id].orEmpty(),
        matchedSubstepsByItem = steps, itemAllocations = if (valid) weights else emptyMap(),
        extractedTasks = extractedTasks.map { task ->
            task.copy(planItemId = task.planItemId?.takeIf { it in allowed } ?: primary?.id)
        })
}

internal fun TaskEvaluation.sanitize(input: TaskInput): TaskEvaluation {
    val target = input.boundPlanItem ?: input.candidatePlanItems.find { it.id == matchedPlanItemId }
    return copy(matchedPlanItemId = target?.id, matchedSubsteps = target.clean(matchedSubsteps))
}
