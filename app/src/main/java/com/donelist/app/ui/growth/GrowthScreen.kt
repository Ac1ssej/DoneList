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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.donelist.app.domain.engine.*
import com.donelist.app.ui.review.Memories
import com.donelist.app.ui.review.heatColor
import com.donelist.app.ui.today.*
import java.time.LocalDate

@Composable
fun GrowthScreen(today: LocalDate, vm: TodayViewModel) {
    val history by remember(today) { vm.done.growth(today) }.collectAsState(null)
    val data = history ?: return
    var rules by remember { mutableStateOf(false) }
    var station by remember { mutableStateOf<Landmark?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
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
        item { RouteMap(data.map) { station = it } }
        item { HeatGrid(data.weeks, today) }
        item { Memories(today, vm, "间隔时光胶囊") }
    }
    if (rules) Sheet("弹性连续与缓冲盾", { rules = false }) {
        Text("记录一件完成事项，或专注满 15 分钟，当天就算活跃。")
        Text("每累计 7 个活跃日获得 1 枚盾，最多保留 3 枚。")
        Text("单日缺席、次日活跃时自动用盾接续。连缺两天重新计数，今天未结束不提前扣盾。")
    }
    station?.let { point ->
        val unlocked = point.threshold <= data.map.xp
        Sheet(point.name, { station = null }) {
            Text((if (unlocked) "已点亮" else "未解锁") + "  ·  ${point.threshold} XP", color = palette.primary)
            Text(point.commemoration, style = type.bodyLarge)
            if (!unlocked) Text("还差 ${point.threshold - data.map.xp} XP", style = type.labelLarge)
        }
    }
}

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

private val symbols = with(Icons.Outlined) {
    listOf(Landscape, Forest, Waves, Terrain, Park, NightsStay, Cloud, Explore, LightMode, AutoAwesome)
}

@Composable
private fun RouteMap(map: GrowthProgress, select: (Landmark) -> Unit) {
    val position = map.stations.indexOfLast { it.unlocked } + map.ring.toInt()
    val count = maxOf(map.stations.size, position + 2)
    val scroll = rememberLazyListState()
    LaunchedEffect(position) { scroll.scrollToItem((position - 1).coerceAtLeast(0)) }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("成长地图", Modifier.weight(1f), style = type.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("${map.xp} XP", color = palette.primary, style = type.titleLarge)
        }
        Text("当前 · ${map.current.name}", style = type.labelLarge, color = palette.primary)
        LazyRow(Modifier.fillMaxWidth().background(palette.background, RoundedCornerShape(16.dp)), state = scroll) {
            items(count) { index ->
                val point = map.stations.getOrNull(index)
                    ?: GrowthMapEngine.star(index - map.stations.lastIndex.toLong(), index <= position)
                Waypoint(index, count, point, index == position) { select(point) }
            }
        }
        LinearProgressIndicator(progress = { map.progress }, modifier = Modifier.fillMaxWidth().height(6.dp),
            trackColor = palette.surfaceVariant)
        Text("距${map.next.name}还差 ${map.remaining} XP", color = palette.onSurfaceVariant, style = type.bodyMedium)
    }
}

@Composable
private fun Waypoint(index: Int, count: Int, point: Landmark, current: Boolean, select: () -> Unit) {
    val high = index % 2 == 1
    val ink = palette.primary
    val fog = palette.onSurfaceVariant
    val color = if (point.unlocked) ink else fog
    val pulse = if (current) rememberInfiniteTransition(label = "当前站").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1700), RepeatMode.Reverse), label = "微光"
    ) else null
    Box(Modifier.width(116.dp).height(180.dp).clickable(onClick = select)
        .semantics { contentDescription = point.name + if (point.unlocked) "，已点亮" else "，未解锁" }) {
        Canvas(Modifier.matchParentSize()) {
            val x = size.width / 2
            val y = size.height / 2
            val target = y + (if (high) -26.dp.toPx() else 26.dp.toPx())
            val center = Offset(x, target)
            // Adjacent halves meet at the same height and tangent, even while scrolling.
            fun segment(side: Int, lit: Boolean) {
                val path = Path().apply {
                    moveTo(x, target)
                    cubicTo(x + side * x * 0.52f, target, x + side * x * 0.68f,
                        target + (y - target) * 0.5f, x + side * x, y)
                }
                drawPath(path, if (lit) ink else fog.copy(alpha = 0.55f),
                    style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, pathEffect = if (lit) null
                        else PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx()))))
            }
            if (index > 0) segment(-1, point.unlocked)
            if (index + 1 < count) segment(1, point.unlocked && !current)
            if (point.unlocked) {
                val radius = (31f + (pulse?.value ?: 0f) * 11f).dp.toPx()
                drawCircle(Brush.radialGradient(listOf(ink.copy(alpha = 0.38f), Color.Transparent), center, radius),
                    radius, center)
            }
            if (current) drawCircle(ink.copy(alpha = 0.54f), 25.dp.toPx(), center, style = Stroke(1.5.dp.toPx()))
            drawCircle(if (point.unlocked) ink else fog, 19.dp.toPx(), center)
        }
        Icon(symbols.getOrElse(index) { Icons.Outlined.AutoAwesome }, null,
            Modifier.align(Alignment.Center).offset(y = if (high) (-26).dp else 26.dp).size(21.dp),
            tint = if (point.unlocked) palette.onPrimary else palette.surface)
        Column(Modifier.align(if (high) Alignment.BottomCenter else Alignment.TopCenter).padding(vertical = 19.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(point.name, style = type.labelLarge, color = color, fontWeight = FontWeight.SemiBold)
            Text("${point.threshold} XP", style = type.labelMedium, color = palette.onSurfaceVariant)
        }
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
