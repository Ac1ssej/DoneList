package com.donelist.app.domain.engine

data class Landmark(
    val name: String,
    val threshold: Long,
    val commemoration: String,
    val unlocked: Boolean = false
)

data class GrowthProgress(
    val xp: Long,
    val current: Landmark,
    val next: Landmark,
    val remaining: Long,
    val progress: Float,
    val stations: List<Landmark>,
    val ring: Long
)

object GrowthMapEngine {
    private val landmarks = listOf(
        Landmark("启程营地", 0, "旅程从这里开始。记下第一件做成的小事。"),
        Landmark("晨光林径", 120, "晨光落在小径上，身后已有了自己的足迹。"),
        Landmark("静溪渡口", 320, "回望来路，细小的积累已汇成溪流。"),
        Landmark("苔石高台", 650, "在长满青苔的石阶上歇一歇，看看走过的路。"),
        Landmark("松风驿站", 1100, "松风穿过驿站，这里留着一段坚持的记录。"),
        Landmark("观星山脊", 1700, "站上山脊，第一次看清远处的星群。"),
        Landmark("云海栈道", 2500, "穿过云层，曾经仰望的山峰已在脚下。"),
        Landmark("极光观测站", 3500, "点点微光连成了夜空里的一道极光。"),
        Landmark("苍穹灯塔", 4800, "灯塔亮起，过去的每一次投入都有迹可循。"),
        Landmark("无垠星原", 6500, "十座地标已全部点亮，下一程沿星轨出发。")
    )

    private const val RING_XP = 2000L

    internal fun star(number: Long, unlocked: Boolean): Landmark {
        val start = landmarks.last().threshold
        val threshold = if (number > (Long.MAX_VALUE - start) / RING_XP) Long.MAX_VALUE else start + number * RING_XP
        return Landmark("星途 · 第 ${number} 环", threshold, "从无垠星原出发，沿星轨走完第 ${number} 环。", unlocked)
    }

    fun calculate(totalAction: Long, activeDays: Int): GrowthProgress {
        val bonus = activeDays.coerceAtLeast(0) * 15L
        val xp = totalAction.coerceIn(0, Long.MAX_VALUE - bonus) + bonus
        val stations = landmarks.map { it.copy(unlocked = xp >= it.threshold) }
        val index = stations.indexOfLast { it.unlocked }
        val ring = (xp - stations.last().threshold).coerceAtLeast(0) / RING_XP
        val current = if (ring > 0) star(ring, true) else stations[index]
        val next = stations.getOrNull(index + 1) ?: star(ring + 1, false)
        val span = if (index == stations.lastIndex) RING_XP else next.threshold - current.threshold
        val earned = xp - current.threshold
        return GrowthProgress(xp, current, next, span - earned, earned.toFloat() / span, stations, ring)
    }
}
