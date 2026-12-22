package com.donelist.app.ui.blueprint

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.provider.MediaStore
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.donelist.app.data.repository.PlanWeek
import com.donelist.app.data.repository.WeeklyShowcase
import com.donelist.app.data.repository.showcase
import com.donelist.app.ui.today.*
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.*

private fun ColorScheme.track(index: Int) = when (index % 4) {
    0 -> primary
    1 -> tertiary
    2 -> secondary
    else -> outline
}

private val WeeklyShowcase.totals get() = "已完成 $doneCount / $activeCount 项  ·  专注 $totalMinutes 分钟"
private val WeeklyShowcase.scores get() =
    "周均行动力 %.1f  ·  峰值倍率 %.2f×".format(Locale.ROOT, averageScore, peakMultiplier)

@Composable
internal fun ShowcaseSheet(week: PlanWeek, today: LocalDate, vm: TodayViewModel, close: () -> Unit) {
    val days by remember(week.start) { vm.weekSummaries(LocalDate.parse(week.start)) }.collectAsState(null)
    val history by remember(today) { vm.done.growth(today) }.collectAsState(null)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = palette
    var saving by remember { mutableStateOf(false) }
    Sheet("本周战果画卷", close) {
        val data = days ?: return@Sheet
        val momentum = history?.momentum ?: return@Sheet
        val result = week.showcase(data, momentum, today)
        Panel {
            Text("${week.start} – ${week.end}", style = type.labelLarge, color = colors.primary)
            Text(result.totals, style = type.titleMedium)
            Row(Modifier.fillMaxWidth().height(12.dp).background(colors.surfaceVariant)) {
                result.tracks.forEachIndexed { i, track ->
                    if (track.seconds > 0) Spacer(Modifier.weight(track.seconds.toFloat()).fillMaxHeight().background(colors.track(i)))
                }
            }
            result.tracks.forEachIndexed { i, track ->
                Text("●  ${track.label}  ${track.minutes} 分钟", color = colors.track(i), style = type.bodyMedium)
            }
            Text(result.scores)
            Text("本周最硬核突破", style = type.labelLarge, color = colors.primary)
            Text(result.breakthrough?.label ?: "本周还在积累中", style = type.titleLarge)
            Text("已完成亮点", style = type.labelLarge, color = colors.primary)
            result.highlights.forEach { Text("✓  $it") }
        }
        Button({
            saving = true
            scope.launch {
                try {
                    withContext(Dispatchers.Default) {
                        val bitmap = ShowcaseBitmap.render(result, colors)
                        try { ShowcaseBitmap.saveToGallery(context, bitmap, week.start).getOrThrow() }
                        finally { bitmap.recycle() }
                    }
                    Toast.makeText(context, "画卷已保存到相册", Toast.LENGTH_SHORT).show()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    Toast.makeText(context, "保存失败，请检查存储空间", Toast.LENGTH_SHORT).show()
                } finally { saving = false }
            }
        }, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text("保存画卷图片") }
        OutlinedButton({ context.copyText(week.report()) }, Modifier.fillMaxWidth()) { Text("复制文字战报") }
    }
}

object ShowcaseBitmap {
    fun render(showcase: WeeklyShowcase, colors: ColorScheme): Bitmap = with(showcase) {
        fun line(text: String, size: Int, color: Color = colors.onSurface, lines: Int = 1, bold: Boolean = false): StaticLayout {
            val ink = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size.toFloat()
                this.color = color.toArgb()
                typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            return StaticLayout.Builder.obtain(text, 0, text.length, ink, 900)
                .setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build()
        }

        val header = listOf(
            line("DoneList   /   本周战果画卷", 48, colors.primary, bold = true),
            line(totals, 56, bold = true),
            line(scores, 40, colors.onSurfaceVariant)
        )
        val results = listOf(
            line("本周最硬核突破", 36, colors.primary, bold = true),
            line(breakthrough?.label ?: "本周还在积累中", 52, lines = 2, bold = true),
            line("已完成亮点", 36, colors.primary, bold = true)
        ) + highlights.take(6).map { line("✓  $it", 38, lines = 2) }
        // Reserve both margins, the distribution bar and all highlights before fitting track names.
        val margin = 86
        val barSpace = 84
        val gap = 18
        var height = margin * 2 + barSpace + (header + results).sumOf { it.height + gap }
        val legend = mutableListOf<StaticLayout>()
        for ((i, track) in tracks.withIndex()) {
            val label = line("●  ${track.minutes} 分钟   ${track.label}", 36, colors.track(i))
            val remaining = if (i == tracks.lastIndex) 0 else label.height + gap
            if (height + label.height + gap + remaining > 2600) {
                val more = line("另有 ${tracks.size - i} 条轨道", 32, colors.onSurfaceVariant)
                legend += more
                height += more.height + gap
                break
            }
            legend += label
            height += label.height + gap
        }

        val bitmap = Bitmap.createBitmap(1080, height.coerceAtMost(2600), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(colors.background.toArgb())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.surface.toArgb() }
        canvas.drawRoundRect(32f, 32f, 1048f, bitmap.height - 32f, 44f, 44f, paint)
        var y = margin
        fun draw(layout: StaticLayout) {
            canvas.save()
            canvas.translate(90f, y.toFloat())
            layout.draw(canvas)
            canvas.restore()
            y += layout.height + gap
        }
        header.forEach(::draw)
        var x = 90f
        paint.color = colors.surfaceVariant.toArgb()
        canvas.drawRect(x, y + 10f, 990f, y + 38f, paint)
        tracks.forEachIndexed { index, track ->
            val end = x + 900f * track.seconds / totalSeconds.coerceAtLeast(1)
            paint.color = colors.track(index).toArgb()
            canvas.drawRect(x, y + 10f, end, y + 38f, paint)
            x = end
        }
        y += barSpace
        legend.forEach(::draw)
        results.forEach(::draw)
        bitmap
    }

    suspend fun saveToGallery(context: Context, bitmap: Bitmap, weekStart: String): Result<Uri> {
        val resolver = context.contentResolver
        val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        var pending: Uri? = null
        return try {
            val saved = withContext(Dispatchers.IO) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "DoneList-$weekStart.png")
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/DoneList")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = checkNotNull(resolver.insert(images, values))
                pending = uri
                ensureActive()
                checkNotNull(resolver.openOutputStream(uri)).use { out ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                }
                ensureActive()
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                check(resolver.update(uri, values, null, null) == 1)
                uri
            }
            Result.success(saved)
        } catch (e: Throwable) {
            pending?.let { runCatching { resolver.delete(it, null, null) } }
            if (e is CancellationException || e !is Exception) throw e
            Result.failure(e)
        }
    }
}
