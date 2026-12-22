package com.donelist.app

import androidx.compose.ui.test.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.donelist.app.data.local.entity.*
import com.donelist.app.domain.model.ColorPalette
import com.donelist.app.domain.model.FocusSource
import com.donelist.app.domain.model.RecordMode
import com.donelist.app.domain.model.ThemeMode
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class TodayUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @After fun releaseDatabase() {
        val app = compose.activity.application as DoneListApplication
        compose.activityRule.scenario.close()
        runBlocking { app.container.close() }
    }

    private fun clickInDialog(label: String) {
        compose.onNodeWithText(label).performScrollTo().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun waitFor(text: String) {
        compose.waitUntil(10000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun dismiss() = with(compose) {
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))[0]
            .performSemanticsAction(SemanticsActions.Dismiss)
        waitForIdle()
    }

    @Test fun endToEndWithSharedApplicationState() {
        fullScreenMapSpendsOneStampAndUnlocksFreeSecret()
        legacyHabitCalendarAndTagHistory()
        quickEntryEditDeleteBreakdownAndLockedSummary()
        paletteSettingsAndStopwatchThresholds()
        manualReflectionFlowsToTodayTagsAndJournal()
        blueprintPasteConflictsAndDiagnosticsAreVisible()
        blueprintDocumentsTimerManualBindingAndClipboard()
        MilestoneUiScenarios(compose).runAll()
    }

    private fun quickEntryEditDeleteBreakdownAndLockedSummary() = with(compose) {
        val db = (activity.application as DoneListApplication).container.database
        assertTrue(activity.hasWindowFocus() || activity.window.decorView.isAttachedToWindow)
        onNodeWithContentDescription("随手记").performClick()
        onNodeWithText("改为补录一段专注 →").assertExists()
        onNodeWithText("阶段推进").assertDoesNotExist()
        onNodeWithTag("taskTitle").performTextInput("每日刷题")
        onNodeWithTag("tag").performTextInput("算法")
        onNodeWithTag("takeaway").performTextInput("先看约束")
        clickInDialog("保存记录")
        waitFor("已完成  1")
        runBlocking {
            val record = db.doneRecords().forDay(LocalDate.now().toString()).single()
            assertEquals(RecordMode.MILESTONE, record.recordMode)
            assertEquals("算法", record.tag)
            assertEquals("先看约束", record.feynmanReflection)
        }
        onNodeWithText("难度", substring = true).assertExists()
        onNodeWithText("+", substring = true).assertDoesNotExist()
        onNodeWithText("每日刷题").performScrollTo().performClick()
        waitFor("编辑记录")
        runOnUiThread { activity.onNewIntent(android.content.Intent().putExtra(MainActivity.QUICK_ADD, true)) }
        waitFor("随手记")
        onNodeWithTag("taskTitle").assert(!hasText("每日刷题"))
        dismiss()
        onNodeWithText("每日刷题").performScrollTo().performClick()
        onNodeWithTag("taskTitle").performTextReplacement("刷题复盘")
        clickInDialog("保存记录")
        waitFor("刷题复盘")
        runBlocking {
            val record = db.doneRecords().forDay(LocalDate.now().toString()).single()
            assertEquals("刷题复盘", record.title)
            assertEquals(2L, record.revision)
            assertTrue(record.userEdited)
        }
        onNodeWithText("刷题复盘").performScrollTo().performClick()
        clickInDialog("删除记录")
        onNodeWithText("删除").performSemanticsAction(SemanticsActions.OnClick)
        waitFor("已完成  0")
        runBlocking { assertEquals(0, db.doneRecords().forDay(LocalDate.now().toString()).size) }
        runOnUiThread { activity.onNewIntent(android.content.Intent().putExtra(MainActivity.QUICK_ADD, true)) }
        waitFor("随手记")
        onNodeWithTag("taskTitle").performTextInput("复现实验")
        clickInDialog("保存记录")
        waitFor("已完成  1")
        waitFor("离线")
        onNodeWithContentDescription("编辑总结").performClick()
        onAllNodes(hasSetTextAction())[0].performTextReplacement("本日实验记录")
        clickInDialog("保存")
        waitFor("本日实验记录")
        onNodeWithContentDescription("刷新总结").performClick()
        waitFor("有新 AI 建议 · 查看 / 采纳")
        onNodeWithText("本日实验记录").assertExists()
        onNodeWithText("有新 AI 建议 · 查看 / 采纳").performClick()
        clickInDialog("采纳并解除锁定")
        waitFor("离线")
        onNodeWithText("查看构成  ＋").performClick()
        onNodeWithText("行动力构成拆解").assertExists()
        for (label in listOf("专注等效分钟", "成果与随手记等效分钟", "总等效分钟")) {
            onNodeWithText(label, substring = true).assertExists()
        }
        onNodeWithText("最高 30 分", substring = true).assertDoesNotExist()
        Unit
    }

    private fun paletteSettingsAndStopwatchThresholds() = with(compose) {
        val container = (activity.application as DoneListApplication).container
        waitFor("已完成  1")
        onNodeWithContentDescription("调色盘").performClick()
        onNodeWithContentDescription("深海靛青").performSemanticsAction(SemanticsActions.OnClick)
        waitFor("深海靛青")
        onNodeWithContentDescription("深海靛青").assertIsSelected()
        assertEquals(ColorPalette.OCEAN, runBlocking { container.preferences.current().colorPalette })
        dismiss()
        onNodeWithContentDescription("设置").performClick()
        waitFor("设置与数据")
        onNodeWithText("deepseek-flash").assertExists()
        onNodeWithText("测试连接").assertIsNotEnabled()
        clickInDialog("保存设置")
        onNodeWithContentDescription("深海靛青").performScrollTo().assertIsSelected()
        onNodeWithText("深色").performScrollTo().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(5000) { onAllNodes(hasText("深色") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(ThemeMode.DARK, runBlocking { container.preferences.current().themeMode })
        onNodeWithText("自动本地快照").performScrollTo().assertIsDisplayed()
        onNodeWithText("导出 JSON").performScrollTo().assertIsEnabled()
        onNodeWithText("导入 JSON").assertIsEnabled()
        clickInDialog("按 v3 重算历史行动力")
        waitFor("按 v3 重算全部历史行动力？")
        onNodeWithText("确认重算").performClick()
        waitFor("已按 v3 重算 2 天行动力")
        assertTrue(runBlocking { container.backup.snapshots().any { it.name.startsWith("pre_recalc_") } })
        runOnUiThread { activity.onNewIntent(android.content.Intent().putExtra(MainActivity.QUICK_ADD, true)) }
        waitFor("随手记")
        onNodeWithTag("taskTitle").assert(!hasText("复现实验"))
        onNodeWithText("设置与数据").assertDoesNotExist()
        dismiss()
        onNodeWithText("专注").performClick()
        onNodeWithText("25:00").assertIsDisplayed()
        onNodeWithText("番茄").assertDoesNotExist()
        onNodeWithTag("breakReminder").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        waitUntil(5000) { onAllNodes(hasTestTag("breakReminder") and isOn()).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(runBlocking { container.preferences.current().countdownBreakReminder })
        onNodeWithText("45m").performClick()
        onNodeWithText("45:00").assertIsDisplayed()
        onNodeWithText("正计时").performClick()
        onNodeWithText("00:00").assertIsDisplayed()
        onNodeWithText("正计时满 1 分钟后计入专注记录").assertIsDisplayed()
        org.robolectric.Shadows.shadowOf(activity.application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        onNodeWithText("开始").performClick()
        waitFor("暂停")
        onNodeWithText("秒计入有效专注", substring = true).assertExists()
        onNodeWithText("暂停").performClick()
        waitFor("继续")
        runBlocking {
            val paused = requireNotNull(container.activeFocus.current())
            container.activeFocus.save(paused.copy(accumulatedSeconds = 60, startedAtWallMs = paused.startedAtWallMs - 60000))
        }
        waitFor("已达计入阈值，可随时结束并记录")
        onNodeWithText("提前结束并记录").performScrollTo().performClick()
        waitFor("刚才这段专注怎么样？")
        assertEquals(60, runBlocking { container.database.focusSessions().all().single().actualSeconds })
        onNodeWithText("暂不写心得").performScrollTo().performClick()
        waitFor("开始")
        onNodeWithText("开始").performScrollTo().performClick()
        waitFor("暂停")
        onNodeWithText("重置").performClick()
        waitFor("开始")
        assertEquals(null, runBlocking { container.activeFocus.current() })
    }

    private fun manualReflectionFlowsToTodayTagsAndJournal() = with(compose) {
        val container = (activity.application as DoneListApplication).container
        val db = container.database
        val text = "跑通模型。推导公式"
        onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        waitFor("＋ 补录")
        onNodeWithText("＋ 补录").performClick()
        onNodeWithText("90m").performSemanticsAction(SemanticsActions.OnClick)
        onAllNodesWithTag("tag").onLast().performTextInput("数值分析")
        onNodeWithTag("reflection").performTextInput(text)
        clickInDialog("保存并 AI 整理")
        waitUntil(10000) { onAllNodesWithText("补录专注").fetchSemanticsNodes().isEmpty() }
        runBlocking {
            val row = db.focusSessions().all().single { it.source == FocusSource.MANUAL }
            assertEquals(text, row.reflection)
            assertEquals("数值分析", row.tag)
            assertEquals(5400, row.actualSeconds)
            assertEquals(FocusSource.MANUAL, row.source)
            val tasks = db.doneRecords().forDay(LocalDate.now().toString()).filter { it.sourceFocusId != null }
            assertEquals(2, tasks.size)
            assertTrue(tasks.all { it.isAiExtracted && it.sourceFocusId == row.id && it.completedAt == row.endedAt })
        }
        onNodeWithText("今日").performClick()
        waitFor("已完成  3")
        onNode(hasScrollToIndexAction()).performScrollToNode(hasText("跑通模型"))
        onAllNodesWithText("AI 提取", substring = true).onFirst().assertExists()
        onNodeWithText("回顾").performClick()
        waitFor("按日历")
        onNodeWithText("按标签趋势").performClick()
        waitFor("累计专注 90 分钟  ·  完成 2 件")
        onNodeWithText("心得与复盘").performClick()
        waitFor(text)
        onNodeWithText("专注心得 · 数值分析").assertExists()
        Unit
    }

    private fun legacyHabitCalendarAndTagHistory() = with(compose) {
        val app = activity.application as DoneListApplication
        val today = LocalDate.now()
        val past = today.minusDays(7)
        runBlocking {
            val habit = Habit(name = "每日刷题", category = "学习", recordMode = RecordMode.QUANTIFIABLE,
                unitLabel = "题", createdAt = 1)
            app.container.done.saveHabit(habit)
            app.container.done.add(DoneRecord(
                dateKey = past.toString(), title = "单调队列", tag = habit.name, habitId = habit.id,
                recordMode = RecordMode.QUANTIFIABLE, quantity = 1.0, unitLabel = "题",
                feynmanReflection = "先淘汰过期下标", completedAt = 1
            ), manual = 1.0)
            app.container.done.archive(habit.id)
        }
        onNodeWithText("回顾").performClick()
        fun waitForMonth(day: LocalDate) = waitFor("${day.year} 年 ${day.monthValue} 月")
        fun previousMonth() {
            onNodeWithContentDescription("上个月").performSemanticsAction(SemanticsActions.OnClick)
            waitForMonth(today.minusMonths(1))
        }
        waitForMonth(today)
        previousMonth()
        onNodeWithText("今天").performSemanticsAction(SemanticsActions.OnClick)
        waitForMonth(today)
        if (YearMonth.from(past) != YearMonth.from(today)) previousMonth()
        assertEquals(7, runBlocking { app.container.database.dailySummaries().find(past.toString())!!.actionScore })
        val date = "$past，行动力 7"
        waitUntil(5000) { onAllNodesWithContentDescription(date).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription(date).performSemanticsAction(SemanticsActions.OnClick)
        waitFor("行动力  7")
        val calendar = onNode(hasScrollToIndexAction())
        calendar.performScrollToNode(hasText("＋  补记"))
        onNodeWithText("＋  补记").performScrollTo().performClick()
        onNodeWithText("补记 · $past").assertExists()
        // A summary arriving while the editor is open can push records outside the lazy viewport.
        val summary = "今天完成了单调队列练习。\n".repeat(8)
        runBlocking { app.container.done.saveSummary(past.toString(), summary) }
        waitFor(summary)
        onAllNodes(hasSetTextAction())[0].performTextInput("补记阅读")
        clickInDialog("保存记录")
        calendar.performScrollToNode(hasText("＋  补记"))
        waitFor("已完成  2")
        runBlocking {
            val added = app.container.database.doneRecords().forDay(past.toString()).single { it.title == "补记阅读" }
            val localDate = java.time.Instant.ofEpochMilli(added.completedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            assertEquals(past, localDate)
        }
        calendar.performScrollToNode(hasText("补记阅读"))
        onNodeWithText("补记阅读").performScrollTo().performClick()
        onNodeWithText("编辑记录").assertExists()
        clickInDialog("删除记录")
        onNodeWithText("删除").performSemanticsAction(SemanticsActions.OnClick)
        waitFor("已完成  1")
        onNodeWithText("按标签趋势").performClick()
        waitFor("每日刷题")
        waitFor("累计专注 0 分钟  ·  完成 1 件")
        onNodeWithText("单调队列").assertExists()
        onNodeWithText("心得与复盘").performClick()
        waitFor("先淘汰过期下标")
        onNodeWithText("今日").performClick()
        waitFor("已完成  0")
    }

    private fun fullScreenMapSpendsOneStampAndUnlocksFreeSecret() = with(compose) {
        val db = (activity.application as DoneListApplication).container.database
        val past = LocalDate.now().minusDays(7)
        runBlocking { db.dailySummaries().save(listOf(DailySummary(past.toString(), actionScore = 85, doneCount = 1, updatedAt = 1))) }
        onNodeWithText("成长").performClick()
        waitFor("行动力")
        onNode(hasScrollToIndexAction()).performScrollToNode(hasText("成长地图"))
        onNodeWithText("累计投入").assertExists()
        onNodeWithText("0 分钟").assertExists()
        onNodeWithText("耐力运动").assertDoesNotExist()
        val list = onNode(hasScrollToIndexAction())
        val date = "$past，行动力 85"
        list.performScrollToNode(hasContentDescription(date))
        onNodeWithContentDescription(date).performSemanticsAction(SemanticsActions.OnClick)
        waitFor("$past  ·  85 分")
        list.performScrollToNode(hasText("成长地图"))
        onNodeWithText("成长地图").performScrollTo().performClick()
        waitFor("居中")
        onNodeWithText("回顾").assertDoesNotExist()
        onNodeWithText("✦ 1").assertExists()
        val camp = onNodeWithContentDescription("启程营地，已点亮")
        val initial = camp.fetchSemanticsNode().positionInRoot
        val canvas = onNodeWithTag("mapCanvas")
        canvas.performTouchInput { swipe(center, center + Offset(50f, 120f)) }
        assertTrue(camp.fetchSemanticsNode().positionInRoot.y > initial.y)
        onNodeWithText("居中").performClick()
        assertEquals(initial, camp.fetchSemanticsNode().positionInRoot)
        val trail = onNodeWithContentDescription("晨光林径，可点亮")
        val width = trail.fetchSemanticsNode().boundsInRoot.width
        canvas.performTouchInput {
            pinch(centerLeft * .25f + center * .75f, centerRight * .25f + center * .75f,
                centerLeft * .35f + center * .65f, centerRight * .35f + center * .65f)
        }
        assertTrue(trail.fetchSemanticsNode().boundsInRoot.width > width)
        onNodeWithText("居中").performClick()
        onNodeWithContentDescription("晨光林径，可点亮").performClick()
        clickInDialog("消耗 1 枚星印 · 点亮地标")
        waitFor("已点亮")
        onNodeWithText("100 XP  ·  专注 0 分钟", substring = true).assertExists()
        dismiss()
        waitFor("✦ 0")
        onNodeWithContentDescription("晨光林径，已点亮").assertExists()
        onNodeWithContentDescription("破晓峰巅，可点亮").performClick()
        clickInDialog("成就达成 · 免费点亮秘境")
        waitFor("已点亮")
        dismiss()
        onNodeWithText("✦ 0").assertExists()
        onNodeWithText("居中").performClick()
        onNodeWithContentDescription("返回").performClick()
        waitFor("已点亮 3 / 16")
        runBlocking {
            val rows = db.landmarks().all().associateBy { it.nodeId }
            assertEquals(1, rows.getValue("trail_dawn").costStamps)
            assertEquals(0, rows.getValue("secret_peak").costStamps)
            assertEquals(100L, rows.getValue("trail_dawn").xpSnapshot)
        }
    }

    private fun blueprintDocumentsTimerManualBindingAndClipboard() = with(compose) {
        val container = (activity.application as DoneListApplication).container
        val db = container.database
        val today = LocalDate.now()
        fun file(key: String): android.net.Uri {
            val file = java.io.File(activity.cacheDir,"$key.donelist.json")
            file.writeText("""{"planSchemaVersion":1,"sourceKey":"$key","sourceLabel":"轨道$key",
                "weekStart":"$today","weekEnd":"$today","items":[{"code":"$key-1","title":"补码$key",
                "tag":"计系","estimatedMinutes":45,"difficultyAnchor":1.3,"externalStatus":"DONE","substeps":["推导补码"]}]}""")
            return android.net.Uri.fromFile(file)
        }
        val clip = activity.getSystemService(android.content.ClipboardManager::class.java)
        fun copied() = clip.primaryClip!!.getItemAt(0).text.toString()
        fun select(text: String) = onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)
        for (tab in listOf("蓝图","专注","回顾","成长")) onNodeWithText(tab).assertExists()
        onNodeWithText("蓝图").performClick()
        waitFor("导入伴生 JSON（支持多选）")
        select("复制 AI 伴生提示词")
        assertTrue("planSchemaVersion" in copied())
        select("导入伴生 JSON（支持多选）")
        waitFor("选择 JSON 文件（可多选）")
        onNodeWithText("成长").assertDoesNotExist()
        select("选择 JSON 文件（可多选）")
        val shadow = org.robolectric.Shadows.shadowOf(activity)
        val intent = shadow.nextStartedActivityForResult.intent
        assertTrue(intent.getBooleanExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE,false))
        val data = android.content.Intent().apply {
            clipData = android.content.ClipData.newRawUri("test",file("A")).apply {
                addItem(android.content.ClipData.Item(file("B")))
            }
        }
        runOnUiThread { shadow.receiveResult(intent, android.app.Activity.RESULT_OK, data) }
        waitFor("确认导入（2 份轨道）")
        onNodeWithText("确认导入（2 份轨道）").assertIsEnabled()
        // A concurrent import changes the first preview. Refresh both without partially applying B.
        runBlocking {
            val document = com.donelist.app.data.repository.PlanJsonParser.parse(
                java.io.File(activity.cacheDir,"A.donelist.json").readText())
            container.plans.commit(listOf(container.plans.preview(document)))
        }
        select("确认导入（2 份轨道）")
        waitFor("导入未完成，已刷新预览。请核对差异和可用空间后再确认。")
        assertEquals(1, runBlocking { db.plans().all().size })
        waitFor("轨道A · 更新已有轨道")
        select("确认导入（2 份轨道）")
        waitFor("A-1 · 补码A")
        assertEquals(2,runBlocking { db.plans().all().size })
        assertTrue(runBlocking { db.focusSessions().all().none { it.planItemId != null } })
        select("战果")
        waitFor("保存画卷图片")
        clickInDialog("复制文字战报")
        dismiss()
        assertTrue("补码A" in copied() && "补码B" in copied())
        select("A-1 · 补码A")
        clickInDialog("复制速记行")
        assertTrue("| 轨道A |" in copied())
        clickInDialog("补录专注")
        waitFor("保存补录")
        clickInDialog("保存补录")
        waitUntil(10000) { onAllNodesWithText("保存补录").fetchSemanticsNodes().isEmpty() }
        val row = runBlocking { db.focusSessions().all().single { it.planItemId != null } }
        assertTrue(row.planMatchLocked && row.planItemId != null)
        select("A-1 · 补码A")
        clickInDialog("去专注")
        waitFor("挂靠计划项 · A-1 · 补码A")
        onNodeWithTag("tag").assertTextContains("计系")
        select("挂靠计划项 · A-1 · 补码A")
        clickInDialog("不挂靠")
        select("挂靠计划项 · 不挂靠")
        clickInDialog("自动匹配")
        waitFor("挂靠计划项 · 自动匹配（写心得后识别）")
        onNode(hasScrollToIndexAction()).performScrollToNode(hasText("A-1 · 补码A"))
        select("A-1 · 补码A")
        onNodeWithTag("choice-${row.planItemId}").assertDoesNotExist()
        onNodeWithText("已选 · A-1 · 补码A").assertExists()
        clickInDialog("显示已完成项 (2)")
        onNodeWithTag("choice-${row.planItemId}").performSemanticsAction(SemanticsActions.OnClick)
        clickInDialog("B-1 · 补码B")
        clickInDialog("确认挂靠")
        waitUntil(10000) { waitForIdle(); runBlocking { db.focusSessions().find(row.id)!!.planItemId != row.planItemId } }
        waitFor("B-1 · 补码B")
        select("B-1 · 补码B")
        clickInDialog("不挂靠")
        waitUntil(10000) { waitForIdle(); runBlocking { db.focusSessions().find(row.id)!!.planItemId == null } }
        onNodeWithText("蓝图").performClick()
        onNodeWithContentDescription("添加到蓝图").performClick()
        select("手动添加任务")
        onNodeWithTag("planTitle").performTextInput("手算加法")
        onNodeWithTag("tag").performTextInput("硬件")
        clickInDialog("进阶校准")
        onAllNodesWithText("高脑力").onLast().performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        clickInDialog("保存任务")
        waitUntil(10000) { runBlocking { db.plans().items().size == 3 } }
        val added = runBlocking { db.plans().items().single { it.title == "手算加法" } }
        assertEquals("HIGH",added.energyLevel.name)
        assertEquals(60,added.estimatedMinutes)
        assertTrue(added.code.startsWith("M-"))
    }

    private fun blueprintPasteConflictsAndDiagnosticsAreVisible() = with(compose) {
        val container = (activity.application as DoneListApplication).container
        container.deepSeek.lastCall.value = com.donelist.app.data.ai.AiCallInfo("心得",321,2,"超时")
        waitUntil(10000) { onAllNodes(hasContentDescription("设置") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("设置").performClick()
        waitFor("设置与数据")
        waitFor("最近一次 · 心得 · 321 ms · 2 次 · 超时，已回退")
        onNodeWithContentDescription("返回").performClick()
        onNodeWithText("蓝图").performClick()
        waitFor("帮我选")
        onNodeWithContentDescription("添加到蓝图").performClick()
        onNodeWithText("导入伴生 JSON").performClick()
        waitFor("粘贴文本")
        val raw = requireNotNull(javaClass.getResource("/finals.donelist.json")).readText()
        for (i in 1..2) {
            onNodeWithText("粘贴文本").performClick()
            onNodeWithTag("planJson").performTextInput(raw)
            clickInDialog("加入队列")
            waitFor("确认导入（$i 份轨道）")
        }
        onNodeWithText("确认导入（2 份轨道）").assertIsNotEnabled()
        onAllNodesWithText("移除").onFirst().performSemanticsAction(SemanticsActions.OnClick)
        waitFor("确认导入（1 份轨道）")
        onNodeWithText("确认导入（1 份轨道）").assertIsEnabled()
        onNodeWithContentDescription("返回").performClick()
        waitFor("帮我选")
        onNodeWithText("今日").performClick()
        waitFor("已完成  3")
        Unit
    }
}
