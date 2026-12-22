package com.donelist.app

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.lifecycle.Lifecycle
import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.model.*
import com.donelist.app.ui.navigation.DoneListApp
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.robolectric.Shadows.shadowOf

internal class MilestoneUiScenarios(
    private val compose: AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity>
) {
    private val container get() = (compose.activity.application as DoneListApplication).container
    private val db get() = container.database
    private val day = LocalDate.now()
    private val track = WeeklyPlan(id = "p", sourceKey = "math", sourceLabel = "数学",
        weekStart = day.toString(), weekEnd = day.toString(), createdAt = 1)
    private val a = PlanItem(id = "a", planId = track.id, code = "M-a1234567890", title = "积分推导",
        groupName = "高数", tag = "积分", energyLevel = EnergyLevel.HIGH, createdAt = 1)
    private val b = a.copy(id = "b", code = "LA-4", title = "矩阵计算", tag = "矩阵", sortOrder = 1)

    fun runAll() {
        compose.waitUntil(10000) { compose.onAllNodesWithText("保存任务").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("今日").performClick()
        val database = db
        runBlocking(kotlinx.coroutines.Dispatchers.IO) { database.clearAllTables() }
        skipCompletedRepreviewsQueueAndDoesNotCreateEmptyTrack()
        compose.onNodeWithContentDescription("返回").performClick()
        waitFor("帮我选")
        compose.onNodeWithText("今日").performClick()
        quickRecordExplicitBindingAndOptOutShowCleanLabel()
        completionUndoFiltersFoldingCleanCodesAndTiredEmptyRecommendation()
        repeatedBlueprintPrefillSwitchExtensionAndCompletionUseOneSession()
        compose.onNodeWithText("今日").performClick()
        manualMultiChoiceEnforcesFiveAndAllocationEditsConserveSeconds()
        longExtensionKeepsTheOrdinaryPreset()
        midnightAndCutoffRefreshOnTimerResumeBroadcastAndSettingChange()
    }

    private fun waitFor(text: String) = compose.waitUntil(10000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun tap(text: String) {
        waitFor(text)
        if (text in listOf("蓝图", "专注")) compose.onNodeWithText(text).performClick()
        else compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun tag(value: String) {
        compose.waitUntil(10000) { compose.onAllNodesWithTag(value).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(value).performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun eventually(predicate: suspend () -> Boolean) = compose.waitUntil(10000) {
        compose.waitForIdle()
        runBlocking { predicate() }
    }

    private fun seed(secondTrack: Boolean = false) = runBlocking {
        val plans = if (secondTrack) listOf(track, track.copy(id = "q", sourceKey = "cs", sourceLabel = "计系"))
            else listOf(track)
        db.plans().save(plans)
        db.plans().saveItems(listOf(a, b))
    }

    private fun midnightAndCutoffRefreshOnTimerResumeBroadcastAndSettingChange() = with(compose) {
        val date = LocalDate.of(2026, 12, 22)
        val zone = ZoneId.of("Asia/Shanghai")
        fun time(seconds: Long) = Clock.fixed(date.atStartOfDay(zone).plusSeconds(seconds).toInstant(), zone)
        fun heading(day: LocalDate) = day.format(DateTimeFormatter.ofPattern("M 月 d 日  EEEE", Locale.CHINA))
        var clock = time(-1)
        val screen = activity
        runBlocking { container.preferences.update { it.copy(dayCutoffHour = 3) } }
        runOnUiThread { screen.setContent { DoneListApp(screen.resumeTick, 0, clock = { clock }) } }
        waitFor(heading(date.minusDays(1)))
        val badge = "熬夜中 · 03:00 切日"
        onNodeWithText(badge).assertDoesNotExist()
        activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        clock = time(1)
        activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        waitFor(badge)
        waitFor(heading(date.minusDays(1)))
        tap("蓝图")
        tap("帮我选")
        onNodeWithText("疲惫收尾").assertIsSelected()
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).onLast()
            .performSemanticsAction(SemanticsActions.Dismiss)
        onNodeWithText("今日").performClick()
        waitFor(heading(date.minusDays(1)))
        clock = time(3 * 3600L - 1)
        screen.sendBroadcast(Intent(Intent.ACTION_TIME_CHANGED))
        waitForIdle()
        onNodeWithText(badge).assertExists()
        onNodeWithText(heading(date.minusDays(1))).assertExists()
        clock = time(3 * 3600L + 1)
        mainClock.advanceTimeBy(1700)
        waitFor(heading(date))
        onNodeWithText(badge).assertDoesNotExist()
        onNodeWithContentDescription("设置").performClick()
        waitFor("日切时间（熬夜模式）")
        for (choice in listOf("00:00（标准）", "01:00", "02:00", "03:00", "04:00")) onNodeWithText(choice).assertExists()
        tap("04:00")
        waitFor("熬夜中 · 04:00 切日")
        onNodeWithContentDescription("返回").performClick()
        waitFor(heading(date.minusDays(1)))
        clock = time(4 * 3600L + 1)
        screen.sendBroadcast(Intent(Intent.ACTION_TIMEZONE_CHANGED))
        waitFor(heading(date))
        onNodeWithText("熬夜中 · 04:00 切日").assertDoesNotExist()
        Unit
    }

    private fun completionUndoFiltersFoldingCleanCodesAndTiredEmptyRecommendation() = with(compose) {
        seed(secondTrack = true)
        tap("蓝图")
        waitFor(a.label)
        onNodeWithText(a.code, substring = true).assertDoesNotExist()
        onNodeWithText("外部", substring = true).assertDoesNotExist()
        onNodeWithContentDescription("下一周").performClick()
        tag("currentWeek")
        waitFor(a.label)
        onAllNodesWithText("0/60m").assertCountEquals(2)
        onNodeWithText("已专注", substring = true).assertDoesNotExist()
        tap("筛选")
        tap("低耗能")
        onNodeWithText(a.label).assertDoesNotExist()
        tap("低耗能")
        tap("全部精力")
        tap("高数")
        tap("专注")
        tap("蓝图")
        waitFor("高数")
        onNodeWithText(a.label).assertDoesNotExist()
        tap("高数")
        waitFor(a.label)
        tag("track-p")
        onNodeWithText(a.label).assertDoesNotExist()
        tap("专注")
        tap("蓝图")
        waitFor(" · 0/2 · 0.0h")
        onNodeWithText(a.label).assertDoesNotExist()
        onAllNodesWithContentDescription("轨道菜单").assertCountEquals(2)
        onNodeWithContentDescription("蓝图菜单").performClick()
        tap("全部折叠")
        onNodeWithContentDescription("蓝图菜单").performClick()
        tap("全部展开")
        waitFor(a.label)
        tap("隐藏已完成")
        waitFor("显示已完成 (0)")
        onNodeWithContentDescription("标记「${a.label}」已完成").performClick()
        waitFor("撤销")
        waitFor("显示已完成 (1)")
        onNodeWithText(a.label).assertDoesNotExist()
        tap("撤销")
        waitFor(a.label)
        eventually { db.plans().item(a.id)?.externalStatus == PlanItemStatus.PENDING }
        onNodeWithContentDescription("标记「${a.label}」已完成").performClick()
        waitFor("显示已完成 (1)")
        eventually { container.preferences.current().hideCompletedBlueprint }
        tap("显示已完成 (1)")
        waitFor(a.label)
        onNodeWithContentDescription("标记「${a.label}」未完成").assertExists()
        tap("帮我选")
        tap("疲惫收尾")
        waitFor("暂时没有合适的任务，先休息一下吧。")
        onNodeWithText("去专注").assertDoesNotExist()
        tap("精力充沛")
        tap("30m")
        tap("去专注  ›")
        waitFor("挂靠计划项 · ${b.label}")
        Unit
    }

    private fun skipCompletedRepreviewsQueueAndDoesNotCreateEmptyTrack() = with(compose) {
        tap("蓝图")
        waitFor("帮我选")
        onNodeWithContentDescription("添加到蓝图").performClick()
        tap("导入伴生 JSON")
        fun append(key: String, status: String) {
            tap("粘贴文本")
            onNodeWithTag("planJson").performTextInput("""{"planSchemaVersion":1,"sourceKey":"$key",
                "sourceLabel":"$key","weekStart":"$day","weekEnd":"$day","items":[{"code":"$key-1",
                "title":"推导$key","tag":"数学","estimatedMinutes":30,"difficultyAnchor":1.0,"status":"$status"}]}""")
            tap("加入队列")
        }
        append("AA", "DONE")
        waitFor("确认导入（1 份轨道）")
        tag("skipCompleted")
        waitFor("无有效任务，无需导入此轨道")
        onNodeWithText("确认导入（0 份轨道）").assertIsNotEnabled()
        append("BB", "PENDING")
        waitFor("确认导入（1 份轨道）")
        tag("skipCompleted")
        tag("skipCompleted")
        waitFor("新增 0 · 原地更新 0 · 跳过已完成 1 · 归档 0 · 移除 0")
        waitUntil(10000) { onAllNodes(hasText("确认导入（1 份轨道）") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        tap("确认导入（1 份轨道）")
        waitFor("BB-1 · 推导BB")
        val imported = runBlocking { db.plans().all().single() }
        assertEquals("BB", imported.sourceKey)
        runBlocking { container.plans.deletePlan(imported.id) }
        assertTrue(runBlocking { container.preferences.current().skipCompletedOnImport })
        waitFor("帮我选")
        onNodeWithContentDescription("添加到蓝图").performClick()
        tap("导入伴生 JSON")
        waitFor("不导入已完成任务")
        onNodeWithTag("skipCompleted").assertIsOn()
        Unit
    }

    private fun repeatedBlueprintPrefillSwitchExtensionAndCompletionUseOneSession() = with(compose) {
        seed()
        shadowOf(activity.application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        for (item in listOf(a, b, b)) {
            onNodeWithTag("tag").performTextReplacement("待覆盖")
            tap("蓝图")
            waitFor(a.label)
            onNode(hasScrollToIndexAction()).performScrollToNode(hasText(item.label))
            tap(item.label)
            tap("去专注")
            waitFor("挂靠计划项 · ${item.label}")
            onNodeWithTag("tag").assertTextContains(item.tag)
        }
        tap("倒计时")
        tap("25m")
        tap("挂靠计划项 · ${b.label}")
        tag("choice-a")
        tap("确认挂靠")
        waitFor("挂靠计划项 · ${b.label}、${a.label}")
        tap("开始")
        waitFor("暂停")
        val timer = runBlocking { container.activeFocus.current()!! }
        assertEquals(listOf("b", "a"), timer.planItemIds)
        assertEquals("b", timer.currentSegmentItemId)
        waitFor("＋ 追加")
        onNodeWithTag("switch-b").assertIsNotEnabled()
        tap("＋ 追加")
        waitFor("暂无可选任务")
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).onLast()
            .performSemanticsAction(SemanticsActions.Dismiss)
        tag("switch-a")
        waitFor("切换至「${a.label}」？")
        tap("仅切换")
        eventually { container.activeFocus.current()?.currentSegmentItemId == "a" }
        tag("switch-b")
        tap("仅切换")
        eventually { container.activeFocus.current()?.currentSegmentItemId == "b" }
        tap("暂停")
        waitFor("继续")
        fun advance(seconds: Int) = runBlocking {
            val paused = container.activeFocus.current()!!
            container.activeFocus.save(paused.copy(accumulatedSeconds = seconds, partialMs = 0,
                startedAtWallMs = timer.startedAtWallMs - seconds * 1000L))
        }
        advance(300)
        waitFor("20:00")
        tag("switch-a")
        tap("标完成并切换")
        eventually { db.plans().item("b")!!.externalStatus == PlanItemStatus.DONE }
        advance(600)
        waitFor("15:00")
        tap("提前结束并记录")
        waitFor("趁热续时 +15m")
        tap("趁热续时 +10m")
        waitFor("暂停")
        val extension = runBlocking { container.activeFocus.current()!! }
        assertTrue(extension.extendingExisting)
        assertEquals(timer.sessionId, extension.sessionId)
        assertEquals(1200, extension.plannedSeconds)
        tap("暂停")
        waitFor("继续")
        advance(660)
        waitFor("09:00")
        tap("提前结束并记录")
        tap("标记「${a.label}」已完成")
        tap("保存状态")
        eventually { db.plans().items().all { it.externalStatus == PlanItemStatus.DONE } }
        assertEquals(660, runBlocking { db.focusSessions().all().single().actualSeconds })
        assertEquals(660, runBlocking { db.plans().linksForSession(timer.sessionId).sumOf { it.allocatedSeconds } })
    }

    private fun manualMultiChoiceEnforcesFiveAndAllocationEditsConserveSeconds() = with(compose) {
        seed()
        runBlocking {
            db.plans().saveItems((1..4).map { b.copy(id = "x$it", code = "CS-$it", sortOrder = it + 2) })
        }
        tap("专注")
        tap("＋ 补录")
        waitUntil(10000) { onAllNodesWithText("挂靠计划项 · 自动匹配（写心得后识别）").fetchSemanticsNodes().size == 2 }
        onAllNodesWithText("挂靠计划项 · 自动匹配（写心得后识别）").onLast().performSemanticsAction(SemanticsActions.OnClick)
        for (id in listOf("a", "b", "x1", "x2", "x3")) tag("choice-$id")
        onNodeWithTag("choice-x4").assertIsNotEnabled()
        for (id in listOf("x1", "x2", "x3")) tag("choice-$id")
        tap("确认挂靠")
        tap("保存补录")
        eventually { db.focusSessions().all().any { it.source == FocusSource.MANUAL } }
        val row = runBlocking { db.focusSessions().all().single { it.source == FocusSource.MANUAL } }
        val allocated = runBlocking { db.plans().linksForSession(row.id) }
        val summary = "积分推导 ${allocated[0].allocatedSeconds / 60}m · LA-4 ${allocated[1].allocatedSeconds / 60}m"
        onNode(hasScrollToIndexAction()).performScrollToNode(hasText(summary))
        tap(summary)
        tap("时间分配")
        tag("shift-a-5")
        tag("shift-b-1")
        val expected = allocated.first().allocatedSeconds + 240
        waitFor("积分推导  ${expected / 60} 分 ${expected % 60} 秒")
        tap("锁定时间分配")
        eventually { db.focusSessions().find(row.id)!!.revision == row.revision + 1 }
        val links = runBlocking { db.plans().linksForSession(row.id) }
        assertEquals(listOf(expected, row.actualSeconds - expected), links.map { it.allocatedSeconds })
        assertTrue(links.all { it.allocationSource == AllocationSource.MANUAL })
        assertEquals(row.actualSeconds, links.sumOf { it.allocatedSeconds })
        tap("保存修改")
        Unit
    }

    private fun longExtensionKeepsTheOrdinaryPreset() = with(compose) {
        waitUntil(10000) { onAllNodesWithText("保存修改").fetchSemanticsNodes().isEmpty() }
        onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        tap("15m")
        waitFor("15:00")
        val end = System.currentTimeMillis()
        val long = FocusSession("long", day.toString(), FocusMode.COUNTDOWN, plannedSeconds = 14400,
            actualSeconds = 14400, startedAt = end - 14400000, endedAt = end)
        runBlocking { db.focusSessions().save(listOf(long)) }
        container.focus.rating.value = long
        tap("趁热续时 +15m")
        waitFor("暂停")
        assertEquals(255 * 60, runBlocking { container.activeFocus.current()!!.plannedSeconds })
        runBlocking { container.focus.reset() }
        waitFor("15:00")
        tap("开始")
        waitFor("暂停")
        assertEquals(900, runBlocking { container.activeFocus.current()!!.plannedSeconds })
        tap("重置")
        waitFor("开始")
    }

    private fun quickRecordExplicitBindingAndOptOutShowCleanLabel() = with(compose) {
        seed()
        onNodeWithContentDescription("随手记").performClick()
        onNodeWithTag("taskTitle").performTextInput("完成微积分")
        tap("挂靠计划项 · 自动匹配（写心得后识别）")
        tag("choice-a")
        val before = System.currentTimeMillis()
        tap("保存记录")
        eventually { db.doneRecords().all().size == 1 }
        val row = runBlocking { db.doneRecords().all().single() }
        assertTrue(row.planMatchLocked)
        assertEquals(a.id, row.planItemId)
        assertTrue(row.completedAt in before..System.currentTimeMillis())
        onNode(hasScrollToIndexAction()).performScrollToNode(hasText(a.label))
        onNodeWithText(a.code, substring = true).assertDoesNotExist()
        tap("完成微积分")
        tap("挂靠计划项 · ${a.label}")
        tap("不挂靠")
        tap("保存记录")
        eventually { db.doneRecords().find(row.id)?.let { it.planMatchLocked && it.planItemId == null } == true }
    }
}
