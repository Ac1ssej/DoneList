package com.donelist.app

import android.content.Intent
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import com.donelist.app.ui.blueprint.AllocationControls
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.model.*
import com.donelist.app.ui.blueprint.allocationAt
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.shadows.ShadowToast
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class V3UiTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as DoneListApplication
    private val container get() = app.container
    private val db get() = container.database
    private val day = LocalDate.now().toString()
    private val plan = WeeklyPlan(id = "p", sourceKey = "math", sourceLabel = "数学",
        weekStart = day, weekEnd = day, createdAt = 1)
    private val a = PlanItem(id = "a", planId = "p", title = "矩阵", code = "A", groupName = "线代", createdAt = 1)
    private val b = a.copy(id = "b", title = "积分", code = "B", groupName = "高数", tag = "微分")

    @After fun close() = runBlocking { container.close() }

    private fun launch(quick: Boolean = false) = ActivityScenario.launch<MainActivity>(
        Intent(app, MainActivity::class.java).putExtra(MainActivity.QUICK_ADD, quick))

    private fun waitFor(text: String) = compose.waitUntil(10000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun tap(text: String) {
        waitFor(text)
        if (text in listOf("专注", "蓝图", "今日")) compose.onNodeWithText(text).performClick()
        else compose.onNode(hasText(text) and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun tag(id: String) {
        compose.waitUntil(10000) { compose.onAllNodesWithTag(id).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(id).performSemanticsAction(SemanticsActions.OnClick)
    }

    @Test fun coldStartPickerAndReflectionWithSharedApplicationState() {
        coldQuickAddLimitsTagsAndRequestsOnlySameResolution()
        pickerKeepsFilteredSelectionsAndRunningTimerConsumesPrefill()
        sliderOnlySaveAndStaleRevisionRetainsDraft()
        fiveSlidersRespectMinuteSnapAndZeroEndpoints()
    }

    private fun coldQuickAddLimitsTagsAndRequestsOnlySameResolution() = with(compose) {
        val display = app.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val current = display.mode
        fun mode(id: Int, hz: Float, width: Int = current.physicalWidth) =
            ShadowDisplayManager.ModeBuilder.modeBuilder(id).setWidth(width).setHeight(current.physicalHeight)
                .setRefreshRate(hz).build()
        ShadowDisplayManager.setSupportedModes(display.displayId, current, mode(20, 90f), mode(21, 120f),
            mode(22, 144f, current.physicalWidth * 2))
        runBlocking {
            db.doneRecords().save((1..7).map {
                DoneRecord(dateKey = "2026-01-01", title = "记录", recordMode = RecordMode.MILESTONE,
                    tag = "学习$it", completedAt = it.toLong())
            })
        }
        launch(quick = true).use { scenario ->
            waitFor("随手记")
            scenario.onActivity {
                it.requestHighRefreshRate(display)
                assertEquals("${display.mode} modes=${display.supportedModes.toList()}", 21, it.window.attributes.preferredDisplayModeId)
                assertFalse(it.intent.hasExtra(MainActivity.QUICK_ADD))
            }
            waitFor("学习7")
            onNodeWithText("学习6").assertExists()
            onNodeWithText("学习5").assertDoesNotExist()
            onNodeWithTag("tag").performTextInput("学")
            for (i in 3..7) onNodeWithText("学习$i").assertExists()
            onNodeWithText("学习2").assertDoesNotExist()
            onNodeWithTag("tag").performTextReplacement("习1")
            onNodeWithText("学习1").assertExists()
        }
    }

    private fun pickerKeepsFilteredSelectionsAndRunningTimerConsumesPrefill() = with(compose) {
        val c = a.copy(id = "c", title = "缓存", planId = "q", code = "C")
        runBlocking {
            db.plans().save(listOf(plan, plan.copy(id = "q", sourceKey = "cs", sourceLabel = "计系")))
            db.plans().saveItems(listOf(a, b, c))
        }
        launch().use {
            tap("专注")
            tap("挂靠计划项 · 自动匹配（写心得后识别）")
            tag("choice-c")
            tap("数学")
            tap("线代")
            tag("choice-a")
            tap("高数")
            onNodeWithTag("choice-a").assertDoesNotExist()
            for (query in listOf("积分", "B", "高数", "微分")) {
                onNodeWithTag("planSearch").performTextReplacement(query)
                onNodeWithTag("choice-b").assertExists()
            }
            tap("确认挂靠")
            waitFor("挂靠计划项 · ${c.label}、${a.label}")
            org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            tap("开始")
            tap("＋ 追加")
            tag("choice-b")
            tap("标完成并切换")
            waitFor("● ${b.label}")
            assertEquals(listOf("c", "a", "b"), runBlocking { container.activeFocus.current()!!.planItemIds })
            assertEquals(PlanItemStatus.DONE, runBlocking { db.plans().item("c")!!.externalStatus })
            tap("蓝图")
            tap(a.label)
            tap("去专注")
            waitFor("暂停")
            waitUntil(5000) { waitForIdle(); ShadowToast.getTextOfLatestToast() == "请先结束当前专注" }
            assertEquals("b", runBlocking { container.activeFocus.current()!!.currentSegmentItemId })
            tap("重置")
            waitFor("开始")
            tap("今日")
            tap("专注")
            waitFor("挂靠计划项 · 自动匹配（写心得后识别）")
        }
    }

    private fun sliderOnlySaveAndStaleRevisionRetainsDraft() = with(compose) {
        val end = System.currentTimeMillis()
        val row = FocusSession("s", day, FocusMode.STOPWATCH, plannedSeconds = 0, actualSeconds = 901,
            startedAt = end - 901000, endedAt = end, planItemId = "a", planMatchLocked = true)
        runBlocking {
            db.plans().save(listOf(plan))
            db.plans().saveItems(listOf(a, b))
            db.focusSessions().save(listOf(row))
            db.plans().saveLinks(listOf(FocusPlanLink("s", "a", 451), FocusPlanLink("s", "b", 450, sortOrder = 1)))
        }
        container.focus.rating.value = row
        launch().use {
            tap("专注")
            waitUntil(10000) { onAllNodesWithTag("allocation-a").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("allocation-b").assertDoesNotExist()
            onNodeWithText("保存状态").assertIsNotEnabled()
            fun set(value: Float) = onNodeWithTag("allocation-a").performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
            set(901f)
            waitFor("${b.label}  0 分 0 秒")
            set(0f)
            waitFor("${b.label}  15 分 1 秒")
            set(595f)
            waitFor("${b.label}  5 分 1 秒")
            tap("保存状态")
            waitUntil(10000) { waitForIdle(); container.focus.rating.value == null }
            val saved = runBlocking { db.focusSessions().find("s")!! }
            assertEquals(row.revision + 1, saved.revision)
            val links = runBlocking { db.plans().linksForSession("s") }
            assertEquals(listOf(600, 301), links.map { it.allocatedSeconds })
            assertTrue(links.all { it.allocationSource == AllocationSource.MANUAL })
            waitFor("开始")
            container.focus.rating.value = row
            waitFor("刚才这段专注怎么样？")
            set(60f)
            onNodeWithTag("reflection").performTextInput("保留我的草稿")
            tap("保存并 AI 整理")
            waitFor("保存失败，专注可能已更新或正在续时。请核对后重试。")
            onNodeWithTag("reflection").assertTextContains("保留我的草稿")
            waitFor("${a.label}  1 分 0 秒")
            assertEquals(row, container.focus.rating.value)
            assertEquals(links, runBlocking { db.plans().linksForSession("s") })
        }
    }
    private fun fiveSlidersRespectMinuteSnapAndZeroEndpoints() = with(compose) {
        val items = (1..5).map { a.copy(id = it.toString()) }
        val values = mutableStateOf(items.associate { it.id to if (it.id == "1") 61 else 0 })
        launch().use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    androidx.compose.foundation.layout.Column {
                        AllocationControls(61, items, values.value) { values.value = it }
                    }
                }
            }
            fun move(id: Int, seconds: Float) {
                onNodeWithTag("allocation-$id").performSemanticsAction(SemanticsActions.SetProgress) { it(seconds) }
                waitForIdle()
                assertEquals(61, values.value.values.sum())
            }
            move(1, 0f)
            assertEquals(listOf(0, 16, 15, 15, 15), values.value.values.toList())
            move(5, 59f)
            assertEquals(60, values.value["5"])
            move(5, 61f)
            assertEquals(listOf(0, 0, 0, 0, 61), values.value.values.toList())
        }
    }

}

class AllocationControlsTest {
    @Test fun endpointsRemaindersAndZeroWeightsConserveEverySecond() {
        for (total in listOf(0, 61, 901)) for (size in 2..5) {
            var values = (1..size).associate { "$it" to if (it == 1) total else 0 }
            for (key in values.keys) for (seconds in listOf(total, 0, 60, total + 300, -60)) {
                values = allocationAt(total, values, key, seconds)
                assertEquals(total, values.values.sum())
                assertEquals(seconds.coerceIn(0, total), values[key])
                assertTrue(values.values.all { it >= 0 })
            }
        }
        val split = allocationAt(901, mapOf("a" to 901, "b" to 0, "c" to 0, "d" to 0, "e" to 0), "a", 60)
        assertEquals(listOf(60, 211, 210, 210, 210), split.values.toList())
    }
}
