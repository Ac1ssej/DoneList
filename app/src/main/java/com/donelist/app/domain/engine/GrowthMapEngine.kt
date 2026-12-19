package com.donelist.app.domain.engine

data class Landmark(
    val nodeId: String, val name: String, val parents: List<String> = emptyList(),
    val costStamps: Int = if (parents.isEmpty()) 0 else 1,
    val unlocked: Boolean = false, val canUnlock: Boolean = false
)

data class GrowthProgress(
    val xp: Long, val stations: List<Landmark>, val earnedStamps: Int, val spentStamps: Int,
    val availableStamps: Int, val ring: Long, val remaining: Long, val progress: Float
)

object GrowthMapEngine {
    val thresholds = listOf(80L, 200L, 360L, 560L, 820L, 1140L, 1520L, 1980L, 2520L, 3150L, 3900L, 4800L)
    private const val RING_XP = 1500L
    val nodes = listOf(
        Landmark("camp_start", "启程营地"),
        Landmark("trail_dawn", "晨光林径", listOf("camp_start")),
        Landmark("mountain_study", "迷雾书斋", listOf("trail_dawn")),
        Landmark("mountain_steps", "静思石阶", listOf("mountain_study")),
        Landmark("mountain_ridge", "观星山脊", listOf("mountain_steps")),
        Landmark("valley_ferry", "静溪渡口", listOf("trail_dawn")),
        Landmark("valley_bridge", "苔石长桥", listOf("valley_ferry")),
        Landmark("valley_station", "松风驿站", listOf("valley_bridge")),
        Landmark("corridor_pavilion", "微光笔亭", listOf("trail_dawn")),
        Landmark("corridor_echo", "回声石窟", listOf("corridor_pavilion")),
        Landmark("corridor_aurora", "极光观测站", listOf("corridor_echo")),
        Landmark("summit_beacon", "苍穹灯塔", listOf("mountain_ridge", "valley_station", "corridor_aurora")),
        Landmark("summit_starfield", "无垠星原", listOf("summit_beacon")),
        Landmark("secret_lantern", "沉潜灯塔"),
        Landmark("secret_monolith", "思辨石碑"),
        Landmark("secret_peak", "破晓峰巅")
    ).associateBy { it.nodeId }

    fun calculate(
        totalGrowthXp: Long, unlockedIds: Set<String> = emptySet(),
        focusMinutes: Long = 0, reflections: Int = 0, bestScore: Int = 0
    ): GrowthProgress {
        val xp = totalGrowthXp.coerceAtLeast(0)
        val unlocked = unlockedIds + "camp_start"
        val earned = thresholds.count { xp >= it }
        val spent = unlocked.sumOf { nodes.getValue(it).costStamps }
        val available = (earned - spent).coerceAtLeast(0)
        val stations = nodes.values.map { node ->
            val lit = node.nodeId in unlocked
            val eligible = when (node.nodeId) {
                "secret_lantern" -> focusMinutes >= 600
                "secret_monolith" -> reflections >= 10
                "secret_peak" -> bestScore >= 80
                else -> available >= node.costStamps && node.parents.any { it in unlocked }
            }
            node.copy(unlocked = lit, canUnlock = !lit && eligible)
        }
        val ring = (xp - thresholds.last()).coerceAtLeast(0) / RING_XP
        val previous = (thresholds.getOrNull(earned - 1) ?: 0L) + ring * RING_XP
        val span = thresholds.getOrNull(earned)?.minus(previous) ?: RING_XP
        val progress = xp - previous
        return GrowthProgress(xp, stations, earned, spent, available, ring, span - progress, progress.toFloat() / span)
    }
}
