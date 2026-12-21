package com.donelist.app.domain.engine

import com.donelist.app.data.local.entity.PlanItem
import com.donelist.app.domain.model.*
import kotlin.math.abs

object PlanRecommendationEngine {
    data class Recommendation(val item: PlanItem, val score: Int, val reason: String)

    fun recommend(
        mood: EnergyLevel, availableMinutes: Int?, items: List<PlanItem>, focusedSeconds: Map<String, Long>
    ): List<Recommendation> = items.filter {
        !it.isArchived && it.externalStatus == PlanItemStatus.PENDING &&
            !(mood == EnergyLevel.LOW && it.energyLevel == EnergyLevel.HIGH)
    }.map { item ->
        val focused = (focusedSeconds[item.id] ?: 0L) / 60
        val remaining = maxOf(5L, item.estimatedMinutes - focused)
        val energy = when (abs(item.energyLevel.ordinal - mood.ordinal)) {
            0 -> 100
            1 -> 30
            else -> 0
        }
        val fit = when {
            availableMinutes == null -> 0
            remaining <= availableMinutes -> 40
            remaining * 10 <= availableMinutes * 13L -> 15
            remaining > availableMinutes * 2L -> -20
            else -> 0
        }
        val priority = when (item.priority) {
            PlanPriority.MUST -> 25
            PlanPriority.NORMAL -> 10
            PlanPriority.OPTIONAL -> 0
        }
        val reason = listOfNotNull(
            "精力匹配".takeIf { energy == 100 }, "时间合适".takeIf { fit == 40 },
            "优先完成".takeIf { priority == 25 }, "继续推进".takeIf { focused > 0 },
            "预计还需 ${remaining} 分钟"
        ).joinToString(" · ")
        Recommendation(item, energy + fit + priority + if (focused > 0) 15 else 0, reason)
    }.sortedWith(compareByDescending<Recommendation> { it.score }.thenBy { it.item.sortOrder }.thenBy { it.item.id })
        .take(3)
}
