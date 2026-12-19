package com.donelist.app.ui.growth

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.donelist.app.domain.engine.*
import com.donelist.app.ui.review.Memories
import com.donelist.app.ui.review.heatColor
import com.donelist.app.ui.today.*
import java.time.LocalDate

@Composable
fun GrowthScreen(today: LocalDate, vm: TodayViewModel, openMap: () -> Unit) {
    val history by remember(today) { vm.done.growth(today) }.collectAsState(null)
    val data = history ?: return
    var rules by remember { mutableStateOf(false) }
    var speed by remember { mutableStateOf(false) }
    val momentum = data.momentum
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Panel({ speed = true }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("行动力", Modifier.weight(1f), style = type.titleMedium)
                    Text("探索加速  ${momentum.rate}", Modifier.background(palette.primaryContainer,
                        RoundedCornerShape(24.dp)).padding(horizontal = 12.dp, vertical = 5.dp),
                        style = type.labelLarge, color = palette.primary)
                }
                val score by animateIntAsState(momentum.todayScore, roll(), label = "今日")
                Row {
                    Metric("今日", score.toString())
                    Metric("近 7 天日均", "%.1f".format(momentum.weeklyAvg))
                    Metric("近 30 天日均", "%.1f".format(momentum.monthlyAvg))
                }
                Text("高能连续 ${momentum.displayHighEnergyStreak} 天   ·   累计多赚 ${momentum.bonusXp} XP  ›",
                    color = palette.primary, style = type.bodyMedium)
            }
        }
        item { Metaphors(data.achievements) }
        item { MapEntry(data.map, openMap) }
        item {
            Panel({ rules = true }) {
                Row {
                    Metric("累计活跃", "${data.streak.activeDays} 天")
                    Metric("累计行动力", "${data.total} 分")
                }
                HorizontalDivider()
                Row {
                    Metric("弹性连续", "${data.streak.currentStreak} 天")
                    Metric("缓冲盾  ·  规则", "${data.streak.shields} / 3", shield = true)
                }
            }
        }
        item { HeatGrid(data.weeks, today) }
        item { Memories(today, vm, "间隔时光胶囊") }
    }
    if (rules) Sheet("弹性连续与缓冲盾", { rules = false }) {
        Text("记录一件完成事项，或专注满 15 分钟，当天就算活跃。")
        Text("每累计 7 个活跃日获得 1 枚盾，最多保留 3 枚。")
        Text("单日缺席、次日活跃时自动用盾接续。连缺两天重新计数，今天未结束不提前扣盾。")
    }
    if (speed) Sheet("探索加速  ${momentum.rate}", { speed = false }) {
        with(momentum) {
            Text("每日行动力加上活跃奖励 15 XP，乘以当天倍率后四舍五入。空日不加速，最高 1.50x。")
            Text("高能连续  +$streakBonus%  ·  连续 3 天 +15%，7 天 +25%")
            Text("活跃且行动力满 60 算高能。空日和用盾日都会中断连续。今天未达标时仅展示截至昨天的连续天数。", style = type.bodySmall)
            Text("近 7 天  +$weekBonus%  ·  日均 55 分 +10%，70 分 +15%")
            Text("近 30 天  +$monthBonus%  ·  日均 50 分 +10%")
            Text("累计 $totalGrowthXp XP，其中加速奖励 $bonusXp XP", color = palette.primary)
        }
    }
}

internal val Momentum.rate get() = "%.2fx".format(java.util.Locale.ROOT, todayMultiplier)

@Composable
private fun RowScope.Metric(label: String, value: String, shield: Boolean = false) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = type.bodyMedium, color = palette.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (shield) Icon(Icons.Outlined.Shield, null, Modifier.padding(end = 6.dp).size(20.dp), palette.secondary)
            Text(value, style = type.titleLarge, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun Metaphors(stats: AchievementMetaphors) {
    var view by remember { mutableIntStateOf(0) }
    Panel {
        Text("时间的刻度", style = type.titleMedium)
        Segments(listOf("科研学习", "人文阅读", "耐力运动"), view) { view = it }
        with(stats) {
            Text(when (view) {
                0 -> "约 $studyPeriods 节 45 分钟的课"
                1 -> "约 $readingSessions 次半小时阅读"
                else -> "约 $enduranceHours 小时耐力训练"
            }, style = type.titleLarge, color = palette.primary)
            Text("专注 $focusMinutes 分钟  ·  完成 $doneCount 件  ·  复盘 $reflections 次", style = type.bodyMedium)
            topTagMinutes.forEach { (tag, minutes) ->
                Row {
                    Text(tag, Modifier.weight(1f), color = palette.onSurfaceVariant)
                    Text("$minutes 分钟")
                }
            }
        }
    }
}

@Composable
private fun MapEntry(map: GrowthProgress, openMap: () -> Unit) {
    val progress by animateFloatAsState(map.progress, roll(), label = "探索进度")
    Panel(openMap) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("成长地图", Modifier.weight(1f), style = type.titleMedium, fontWeight = FontWeight.SemiBold)
            if (map.stations.any { it.canUnlock }) {
                val glow by rememberInfiniteTransition(label = "探索").animateFloat(0.35f, 1f,
                    infiniteRepeatable(tween(1400), RepeatMode.Reverse), label = "可点亮")
                Text("✦  可点亮", Modifier.graphicsLayer { alpha = glow }, color = palette.primary)
            }
        }
        val ink = palette.primary
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(palette.primaryContainer)) {
            Canvas(Modifier.matchParentSize()) { contours(ink) }
            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("已点亮 ${map.stations.count { it.unlocked }} / ${map.stations.size}", style = type.titleLarge)
                    Text("探索星印  ✦ ${map.availableStamps}", color = ink)
                }
                Icon(Icons.Outlined.Explore, "自由探索", Modifier.size(42.dp), tint = ink)
            }
        }
        LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(6.dp), trackColor = palette.surfaceVariant)
        val next = if (map.earnedStamps < GrowthMapEngine.thresholds.size) "下一枚星印" else "星途 · 第 ${map.ring + 1} 环"
        Text("${map.xp} XP   ·   距${next}还差 ${map.remaining} XP", color = palette.onSurfaceVariant, style = type.bodyMedium)
    }
}

@Composable
private fun HeatGrid(weeks: List<List<HeatDay?>>, today: LocalDate) {
    var selection by remember(today) { mutableStateOf(today) }
    val day = weeks.firstNotNullOfOrNull { week -> week.find { it?.date == selection } } ?: weeks.last().filterNotNull().last()
    Panel {
        Text("近 16 周行动力", style = type.titleMedium, fontWeight = FontWeight.SemiBold)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(7) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (row % 2 == 0) "一二三四五六日"[row].toString() else "",
                        Modifier.width(16.dp), style = type.labelSmall, color = palette.onSurfaceVariant)
                    weeks.forEach { week ->
                        val cell = week[row]
                        val box = Modifier.weight(1f).aspectRatio(1f)
                        if (cell == null) Spacer(box) else {
                            val shape = RoundedCornerShape(4.dp)
                            val active = cell.date == selection
                            val outline = if (active) Modifier.border(1.5.dp, palette.secondary, shape) else Modifier
                            Box(box.then(outline).clip(shape).background(heatColor(cell.level)).semantics {
                                contentDescription = "${cell.date}，行动力 ${cell.score}"
                                selected = active
                            }.clickable { selection = cell.date })
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("${day.date}  ·  ${day.score} 分", Modifier.weight(1f), style = type.labelLarge)
            repeat(5) { Box(Modifier.size(12.dp).background(heatColor(it), RoundedCornerShape(3.dp))) }
        }
    }
}
