package com.donelist.app.ui.growth

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import com.donelist.app.domain.engine.*
import com.donelist.app.ui.today.*
import java.time.*

// Coordinates follow the station order in GrowthMapEngine. Peripheral stars have no inbound paths.
private val grid = listOf(
    Offset.Zero, Offset(0f, 1f),
    *(-1..1).flatMap { x -> (2..4).map { y -> Offset(x.toFloat(), y.toFloat()) } }.toTypedArray(),
    Offset(0f, 5f), Offset(0f, 6f), Offset(-1f, .48f), Offset(1f, .48f), Offset(1f, 5.68f)
)
private val symbols = with(Icons.Outlined) {
    listOf(Landscape, Forest, Icons.AutoMirrored.Outlined.MenuBook, Terrain, NightsStay, Waves, Water, Park, Edit,
        GraphicEq, AutoAwesome, LightMode, Stars, Flare, Diamond, WbTwilight)
}
private val keepsakes = listOf(
    "从这里出发，记下第一步。", "晨光穿过树梢，林径在脚下展开。",
    "书页翻动，山雾渐薄。", "把一个个难题，走成向上的石阶。", "抬起头，群星近在眼前。",
    "水面映着来时的路。", "日复一日，溪流磨亮了桥石。", "松风停在窗边，陪你稍作休整。",
    "一笔微光，留住转瞬即逝的想法。", "在回声里，听见自己的答案。", "极光照亮了思绪的轮廓。",
    "三条路在灯火中相遇。", "越过山顶，前方是一整片星空。",
    "十小时的沉潜，点亮一盏长明灯。", "十次回望，留下思考的刻痕。", "记住这个行动力达到八十分的日子。"
)

internal fun DrawScope.contours(ink: Color) {
    repeat(24) { i ->
        val y = size.height * (i / 19f - .12f)
        val wave = size.minDimension * (.15f + i % 8 * .025f)
        val path = Path().apply {
            moveTo(0f, y)
            cubicTo(size.width * .44f, y - wave, size.width * .62f, y + wave, size.width, y - wave * .4f)
        }
        drawPath(path, ink.copy(alpha = .09f), style = Stroke(.8.dp.toPx()))
    }
}

@Composable
fun GrowthMapScreen(today: LocalDate, vm: TodayViewModel, back: () -> Unit) {
    val history by remember(today) { vm.done.growth(today) }.collectAsState(null)
    val data = history ?: return
    val nodes = data.map.stations
    var selected by remember { mutableStateOf<Int?>(null) }
    var lighting by remember { mutableStateOf<Int?>(null) }
    val spread = remember { Animatable(0f) }
    LaunchedEffect(lighting) {
        if (lighting != null) {
            spread.snapTo(0f)
            spread.animateTo(1f, tween(650))
            lighting = null
        }
    }
    val shimmer by rememberInfiniteTransition(label = "星轨").animateFloat(
        0f, 1f, infiniteRepeatable(tween(3200, easing = LinearEasing)), label = "流光")
    val ink = palette.primary
    val fog = palette.onSurfaceVariant
    val gold = palette.secondary
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val center = Offset(width / 2, height / 2 + with(density) { 26.dp.toPx() })
        val step = with(density) { Offset((maxWidth * .31f).coerceIn(106.dp, 184.dp).toPx(),
            ((maxHeight - 156.dp) / 6).coerceIn(94.dp, 124.dp).toPx()) }
        var pan by remember(step) { mutableStateOf(Offset.Zero) }
        var zoom by remember(step) { mutableFloatStateOf(1f) }
        val points = grid.map { center + pan + Offset(it.x * step.x, (it.y - 3) * step.y) * zoom }
        Box(Modifier.fillMaxSize().testTag("mapCanvas").pointerInput(center) {
            detectTransformGestures { centroid, delta, factor, _ ->
                val next = (zoom * factor).coerceIn(.75f, 1.8f)
                pan += delta + (centroid - center - pan) * (1f - next / zoom)
                zoom = next
            }
        }) {
            Canvas(Modifier.matchParentSize()) {
                contours(ink)
                val unit = 1.dp.toPx() * zoom
                repeat(4) {
                    drawCircle(gold.copy(alpha = .12f), step.x * (1.65f + it * .13f) * zoom,
                        points[0], style = Stroke(unit * .7f))
                }
                repeat(86) {
                    val star = Offset((it * 73 % 101) / 101f * width, (it * 39 % 103) / 103f * height)
                    drawCircle(gold.copy(alpha = .34f), (1 + it % 3) * .45f * unit, star)
                }
                val dash = PathEffect.dashPathEffect(floatArrayOf(4 * unit, 6 * unit))
                val pulse = 1f - kotlin.math.abs(2 * shimmer - 1)
                nodes.forEachIndexed { i, node ->
                    val end = points[i]
                    node.parents.forEach { id ->
                        val parent = nodes.indexOfFirst { it.nodeId == id }
                        val start = points[parent]
                        val mid = (start.y + end.y) / 2
                        val path = Path().apply {
                            moveTo(start.x, start.y)
                            cubicTo(start.x, mid, end.x, mid, end.x, end.y)
                        }
                        drawPath(path, fog.copy(alpha = .33f), style = Stroke(1.5f * unit, pathEffect = dash))
                        if (node.unlocked && nodes[parent].unlocked) {
                            val measure = PathMeasure().apply { setPath(path, false) }
                            val distance = measure.length * if (lighting == i) spread.value else 1f
                            val lit = Path().also { measure.getSegment(0f, distance, it, true) }
                            drawPath(lit, ink.copy(alpha = .13f), style = Stroke(8 * unit))
                            drawPath(lit, ink, style = Stroke(2.4f * unit))
                            drawCircle(gold, unit * 3, measure.getPosition(if (lighting == i) distance else distance * shimmer))
                        }
                    }
                    if (node.canUnlock || lighting == i) {
                        val radius = (31 + 13 * pulse) * unit
                        drawCircle(Brush.radialGradient(listOf(gold.copy(alpha = .52f), Color.Transparent), end, radius),
                            radius, end)
                    }
                    if (lighting == i) drawCircle(ink.copy(alpha = 1f - spread.value),
                        (20 + spread.value * 58) * unit, end, style = Stroke(2 * unit))
                }
            }
            nodes.forEachIndexed { i, node ->
                val color = when {
                    node.unlocked -> ink
                    node.canUnlock -> gold
                    else -> fog
                }
                val state = when {
                    node.unlocked -> "已点亮"
                    node.canUnlock -> "可点亮"
                    else -> "未解锁"
                }
                Column(Modifier.offset { IntOffset((points[i].x - 48.dp.toPx()).toInt(),
                    (points[i].y - 34.dp.toPx()).toInt()) }.size(96.dp, 74.dp)
                    .graphicsLayer { scaleX = zoom; scaleY = zoom; transformOrigin = TransformOrigin(.5f, 34f / 74) }
                    .semantics { contentDescription = "${node.name}，$state" }
                    .clickable {
                        selected = i
                        if (points[i].y > height * .54f) pan += Offset(0f, height * .38f - points[i].y)
                    }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(14.dp))
                    Icon(symbols[i], null, Modifier.size(40.dp)
                        .background(if (node.unlocked) ink else palette.surface, CircleShape)
                        .border(if (node.canUnlock) 2.dp else 1.dp, color, CircleShape).padding(9.dp),
                        tint = if (node.unlocked) palette.onPrimary else color)
                    Text(node.name, Modifier.background(palette.background.copy(alpha = .94f),
                        RoundedCornerShape(8.dp)).padding(horizontal = 5.dp), style = type.labelMedium, color = color)
                }
            }
        }
        Surface(Modifier.fillMaxWidth().padding(12.dp), shape = RoundedCornerShape(26.dp),
            color = palette.surface.copy(alpha = .93f), shadowElevation = 3.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = back) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回") }
                Text("成长地图", Modifier.weight(1f), style = type.titleMedium)
                Text("✦ ${data.map.availableStamps}", color = ink)
                Text(data.momentum.rate, Modifier.padding(start = 14.dp), style = type.labelLarge)
                TextButton(onClick = { zoom = 1f; pan = Offset.Zero }) { Text("居中") }
            }
        }
    }
    val haptics = LocalHapticFeedback.current
    selected?.let { i ->
        val node = nodes[i]
        Sheet(node.name, { selected = null }) {
            Text(when (i) {
                in 2..4 -> "深研山脉"
                in 5..7 -> "恒心溪谷"
                in 8..10 -> "洞察星廊"
                in 13..15 -> "成就秘境"
                else -> "自由探索"
            }, color = gold, style = type.labelLarge)
            when {
                node.unlocked -> {
                    Text("已点亮", color = ink, style = type.titleLarge)
                    Text(keepsakes[i])
                    data.snapshots[node.nodeId]?.let {
                        val date = Instant.ofEpochMilli(it.unlockedAt).atZone(ZoneId.systemDefault()).toLocalDate()
                        Text("$date  ·  ${it.xpSnapshot} XP  ·  专注 ${it.focusMinutesSnapshot} 分钟")
                    } ?: Text("默认启程")
                }
                node.canUnlock -> Button(onClick = {
                    vm.submit {
                        if (vm.done.unlockLandmark(node.nodeId)) {
                            lighting = i
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (node.costStamps == 0) "成就达成 · 免费点亮秘境" else "消耗 1 枚星印 · 点亮地标")
                }
                else -> Text(when (node.nodeId) {
                    "secret_lantern" -> "累计专注 ${data.achievements.focusMinutes} / 600 分钟"
                    "secret_monolith" -> "心得与复盘 ${data.achievements.reflections} / 10 次"
                    "secret_peak" -> "单日最高行动力 ${data.bestScore} / 80"
                    else -> if (nodes.none { it.nodeId in node.parents && it.unlocked })
                        "先点亮 " + node.parents.joinToString(" 或 ") { GrowthMapEngine.nodes.getValue(it).name }
                    else "还需 1 枚星印，距下一枚还差 ${GrowthMapEngine.thresholds[data.map.spentStamps] - data.map.xp} XP"
                })
            }
        }
    }
}
