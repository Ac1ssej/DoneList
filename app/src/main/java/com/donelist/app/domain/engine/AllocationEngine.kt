package com.donelist.app.domain.engine

import com.donelist.app.data.local.entity.PlanItem
import com.donelist.app.data.local.prefs.FocusCheckpoint
import com.donelist.app.domain.model.AllocationSource

object AllocationEngine {
    fun distribute(totalSeconds: Int, weights: List<Double>): List<Int> {
        require(totalSeconds >= 0)
        if (weights.isEmpty()) return emptyList()
        val max = weights.filter { it.isFinite() && it > 0 }.maxOrNull()
        val scaled = weights.map {
            when {
                max == null -> 1.0
                it.isFinite() && it > 0 -> it / max
                else -> 0.0
            }
        }
        val sum = scaled.sum()
        val quotas = scaled.map { it * totalSeconds / sum }
        val seconds = quotas.map { it.toInt() }.toMutableList()
        val order = weights.indices.sortedWith(compareByDescending<Int> { quotas[it] - seconds[it] }.thenBy { it })
        repeat(totalSeconds - seconds.sum()) { seconds[order[it]]++ }
        return seconds
    }

    fun weightedByRemaining(totalSeconds: Int, items: List<PlanItem>, focusedSeconds: Map<String, Long>): List<Int> {
        return weightedByRemaining(totalSeconds, items.map { it.estimatedMinutes }, items.map { focusedSeconds[it.id] ?: 0L })
    }

    internal fun weightedByRemaining(totalSeconds: Int, minutes: List<Int>, focused: List<Long>): List<Int> {
        val remaining = minutes.mapIndexed { i, value -> value * 60L - focused[i] }
        val weights = if (remaining.all { it <= 0 }) minutes.map { it.toDouble() }
            else remaining.map { maxOf(300.0, it.toDouble()) }
        return distribute(totalSeconds, weights)
    }

    data class Allocation(val planItemId: String, val allocatedSeconds: Int, val allocationSource: AllocationSource)

    fun settleTimer(
        totalSeconds: Int, validIds: List<String>, rawCheckpoints: List<FocusCheckpoint>,
        switchedInSession: Boolean, itemsById: Map<String, PlanItem>, focusedSeconds: Map<String, Long>
    ): List<Allocation> {
        val ids = validIds.distinct()
        val checkpoints = rawCheckpoints.filter { it.planItemId in ids && it.seconds > 0 }
            .groupBy { it.planItemId }.mapValues { (_, rows) -> rows.sumOf { it.seconds.toLong() } }
        val sum = checkpoints.values.sum()
        val exact = ids.map { checkpoints[it] ?: 0L }
        val seconds = if (sum > totalSeconds) distribute(totalSeconds, exact.map { it.toDouble() })
        else {
            val shares = weightedByRemaining(totalSeconds - sum.toInt(), ids.map(itemsById::getValue), focusedSeconds)
            ids.indices.map { exact[it].toInt() + shares[it] }
        }
        return ids.mapIndexed { index, id ->
            val source = if (switchedInSession && exact[index] > 0 && totalSeconds > 0) AllocationSource.CHECKPOINT
                else AllocationSource.WEIGHTED
            Allocation(id, seconds[index], source)
        }
    }
}
