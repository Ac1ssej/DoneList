package com.donelist.app.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.*
import androidx.glance.action.clickable
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.layout.*
import androidx.glance.text.*
import androidx.glance.unit.ColorProvider
import com.donelist.app.DoneListApplication
import com.donelist.app.MainActivity
import java.time.LocalDate

class DoneListWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = DoneListWidget()
}

class DoneListWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val container = (context.applicationContext as DoneListApplication).container
        val dao = container.database.dailySummaries()
        val day = LocalDate.now().toString()
        container.widgetDay.value = day
        val snapshot = dao.find(day)
        provideContent {
            val today by container.widgetDay.collectAsState()
            val summary by key(today) { remember { dao.observe(today) }.collectAsState(snapshot.takeIf { today == day }) }
            val green = ColorProvider(Color(0xFF2D6A4F))
            val intent = Intent(context, MainActivity::class.java)
            Column(GlanceModifier.fillMaxSize().background(Color(0xFFF7F6F2))
                .clickable(actionStartActivity(intent)).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(GlanceModifier.defaultWeight()) {
                        Text("行动力  ${summary?.actionScore ?: 0}", style = TextStyle(green, 20.sp, FontWeight.Bold))
                        Text("今日完成 ${summary?.doneCount ?: 0} 件", style = TextStyle(green, 13.sp))
                    }
                    Text("＋", modifier = GlanceModifier.clickable(actionStartActivity(
                        Intent(intent).setAction(MainActivity.QUICK_ADD).putExtra(MainActivity.QUICK_ADD, true))).padding(8.dp),
                        style = TextStyle(green, 26.sp, FontWeight.Bold))
                }
                val line = summary?.summaryText.orEmpty().trim().takeWhile { it !in "。！？!?\n" }
                Text(line.ifBlank { "记下今天做成的小事" }, maxLines = 1,
                    style = TextStyle(ColorProvider(Color(0xFF646B63)), 13.sp))
            }
        }
    }
}
