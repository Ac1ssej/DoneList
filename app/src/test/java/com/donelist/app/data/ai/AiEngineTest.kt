package com.donelist.app.data.ai

import com.donelist.app.data.local.prefs.UserPreferences
import com.donelist.app.domain.model.*
import java.net.SocketTimeoutException
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class AiEngineTest {
    private val config = UserPreferences(aiApiKey = "local-test", aiBaseUrl = "https://example.invalid/v1/")
    private val input = TaskInput("复现实验", "独立完成论文复现", "统一数据划分", RecordMode.MILESTONE,
        null, "", MilestoneLevel.EXPLORE)
    private val context = SummaryContext("2026-01-01", listOf(ScoredTask(input, 1.2, 10.8, "08:30", "研究", null)),
        listOf(FocusInput(FocusMode.COUNTDOWN, "学习", 1801, FlowState.STEADY, 1.0,
            1, "08:00-08:30", "完成实验", 1.0, FocusSource.TIMER)), 45, 1.05, 25.0, 4)

    private fun summary(timeline: String = "· 08:00-08:30｜学习｜完成实验", overview: String = "专注 99 小时") =
        "【今日总览】$overview\n【专注脉络】\n$timeline\n【成果与进展】复现实验\n【简评】投入稳定。"

    private fun client(reply: (Interceptor.Chain) -> Pair<Int, String>): DeepSeekAiClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val (code, body) = reply(chain)
            Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request()).code(code)
                .message("test").body(body.toResponseBody()).build()
        }.build()
        return DeepSeekAiClient({ config }, http)
    }

    private fun wrapped(content: String) = """{"choices":[{"finish_reason":"stop","message":{"content":${JsonPrimitive(content)}}}]}"""

    @Test fun offlineUsesSemanticWeightsAndSummarizesEvidence() = runBlocking {
        val result = OfflineAiEngine.evaluateTask(input)
        val easy = OfflineAiEngine.evaluateTask(input.copy(title = "打扫", detailNote = "", feynmanReflection = ""))
        assertTrue(result.difficulty > easy.difficulty)
        for (title in listOf("复现实验", "洛谷算法", "代码调试", "高数积分", "阅读", "跑步", "洗衣", "🙂".repeat(200))) {
            val evaluation = OfflineAiEngine.evaluateTask(input.copy(title = title, detailNote = ""))
            assertTrue(evaluation.difficulty in 0.6..2.0)
            assertTrue(evaluation.reason.codePointCount(0, evaluation.reason.length) in 1..40)
        }
        val summary = OfflineAiEngine.generateDailySummary(context)
        assertEquals(SummarySource.AI_OFFLINE, summary.source)
        listOf("复现实验", "统一数据划分", "30 分钟", "105%", "25 分", "4 天").forEach {
            assertTrue(summary.text, it in summary.text)
        }
    }

    @Test fun overviewFloorsTheLongSumAndOfflineTextAlwaysHasExactlyFourSections() = runBlocking {
        val first = context.focus.single()
        fun withSeconds(vararg seconds: Int) = context.copy(focus = seconds.mapIndexed { index, value ->
            first.copy(actualSeconds = value, orderIndex = index + 1)
        })
        fun line(vararg seconds: Int) = SummaryTemplate.overviewLine(withSeconds(*seconds))
        assertEquals("【今日总览】专注 0 分钟｜完成 1 项记录｜行动力 45 分", line())
        assertEquals(line(), line(59))
        assertEquals("【今日总览】专注 3 分钟（2 段，平均利用率 105%）｜行动力 45 分", line(91, 89))
        assertEquals("【今日总览】专注 1 小时（1 段，平均利用率 105%）｜行动力 45 分", line(3659))
        assertEquals("【今日总览】专注 4 小时 30 分钟（3 段，平均利用率 105%）｜行动力 45 分",
            line(5399, 5400, 5401))
        assertTrue("1193046 小时 28 分钟" in line(Int.MAX_VALUE, Int.MAX_VALUE))
        val solo = withSeconds()
        val text = OfflineAiEngine.generateDailySummary(solo).text
        assertTrue(text.startsWith(line() + "\n【专注脉络】\n· 今日以独立记录为主，无计时专注段。"))
        assertTrue("08:30 完成「复现实验」" in text)
        val notes = context.tasks.single().copy(task = input.copy(title = "复现\n【简评】", feynmanReflection = "【记录】"))
        for (day in listOf(solo, withSeconds(91, 89), context.copy(tasks = emptyList()), context.copy(tasks = listOf(notes)))) {
            val offline = OfflineAiEngine.generateDailySummary(day)
            assertEquals(SummarySource.AI_OFFLINE, offline.source)
            assertEquals(offline.text, SummaryTemplate.validateAndNormalize(offline.text, day))
            assertEquals(4, offline.text.count { it == '【' })
        }
    }

    @Test fun rejectsExtraInlineEmptyOrRepeatedHeadingsAndMissingTimeRanges() {
        val good = summary()
        for (bad in listOf("开头\n$good", good.replace("【专注脉络】", "【其他】"),
            good.replace("【简评】", "【简评】【简评】"), good + "\n【建议】更多",
            good.replace("【成果与进展】", "【今日总览】再来一次\n【成果与进展】"),
            good.replace("\n【简评】", "【简评】"), good.replace("复现实验", "  "),
            good.replace("投入稳定。", ""), summary(" "), summary(overview = ""),
            summary(overview = "第一次\n第二次"), good.replace("08:00-08:30", "无") + "08:00-08:30",
            good.replace("【成果与进展】", "【简评】").replace("【简评】投入", "【成果与进展】投入"))) {
            assertNull(bad, SummaryTemplate.validateAndNormalize(bad, context))
        }
        val duplicate = context.copy(focus = context.focus + context.focus.single().copy(orderIndex = 2))
        assertNull(SummaryTemplate.validateAndNormalize(good, duplicate))
    }

    @Test fun invalidSummaryRetriesOnceThenNormalizesOrFallsBackWithAllRangesInOrder() = runBlocking {
        val first = context.focus.single().copy(timeRange = "前日 23:45–00:15")
        val second = first.copy(timeRange = "23:30–次日 00:20", orderIndex = 2, actualSeconds = 3000)
        val day = context.copy(focus = listOf(first, second))
        val good = summary("· ${first.timeRange}｜复习\n· ${second.timeRange}｜整理")
        var calls = 0
        val retry = client { 200 to wrapped(if (++calls == 1) "自由格式" else good) }
        val online = HybridAiRouter({ config }, retry).generateDailySummary(day)
        assertEquals(2, calls)
        assertEquals(SummarySource.AI_ONLINE, online.source)
        assertEquals(good.replace("专注 99 小时", "专注 1 小时 20 分钟（2 段，平均利用率 105%）｜行动力 45 分"), online.text)
        for (bad in listOf("格式跑偏", summary(first.timeRange), good.replace("前日 ", ""),
            summary("· ${second.timeRange}\n· ${first.timeRange}"),
            summary("· ${second.timeRange}\n· ${first.timeRange}\n· ${second.timeRange}"))) {
            calls = 0
            val remote = client { calls++; 200 to wrapped(bad) }
            val result = HybridAiRouter({ config }, remote).generateDailySummary(day)
            assertEquals(2, calls)
            assertEquals("格式错误", remote.lastCall.value?.result)
            assertEquals(OfflineAiEngine.generateDailySummary(day), result)
            assertEquals(result.text, SummaryTemplate.validateAndNormalize(result.text, day))
        }
    }

    @Test fun requestUsesConfiguredEndpointAndClampsUnicodeJson() = runBlocking {
        var request: Request? = null
        var timeouts = 0 to 0
        val ai = client {
            request = it.request()
            timeouts = it.connectTimeoutMillis() to it.readTimeoutMillis()
            200 to wrapped("""{"difficulty":8.5,"milestone":"KEY_NODE","reason":"${"研🧪".repeat(30)}"}""")
        }
        val result = ai.evaluateTask(input)
        assertEquals(8000 to 30000, timeouts)
        assertEquals("https://example.invalid/v1/chat/completions", request!!.url.toString())
        assertEquals("Bearer local-test", request!!.header("Authorization"))
        val buffer = Buffer()
        request!!.body!!.writeTo(buffer)
        assertTrue("deepseek-flash" in buffer.readUtf8())
        assertEquals(2.0, result.difficulty, 0.0)
        assertEquals(MilestoneLevel.KEY_NODE, result.milestone)
        assertEquals("研🧪".repeat(20), result.reason)
        val low = ai.parseEvaluation("""{"difficulty":-1,"milestone":"HALFWAY","reason":"简单"}""", RecordMode.DURATION)
        assertEquals(0.6, low.difficulty, 0.0)
        assertNull(low.milestone)
    }

    @Test fun malformedPayloadOrHttpFailureFallsBackAndOfflineModeNeverCallsNetwork() = runBlocking {
        var calls = 0
        var prefs = config
        var response = 200 to wrapped("not JSON")
        val remote = client { calls++; response }
        val ai = HybridAiRouter({ prefs }, remote)
        val fallback = OfflineAiEngine.evaluateTask(input)
        for (invalid in listOf("not JSON", "{}", """{"difficulty":"1.2","reason":"测试","milestone":null}""",
            """{"difficulty":01,"reason":"测试","milestone":null}""",
            """{"difficulty":NaN,"reason":"测试","milestone":null}""",
            """{"difficulty":1,"reason":"测试","milestone":"BAD"}""")) {
            response = 200 to wrapped(invalid)
            assertEquals(fallback, ai.evaluateTask(input))
        }
        response = 500 to "{}"
        assertEquals(SummarySource.AI_OFFLINE, ai.generateDailySummary(context).source)
        response = 200 to wrapped(summary())
        assertEquals(SummaryGeneration(summary(overview = "专注 30 分钟（1 段，平均利用率 105%）｜行动力 45 分"),
            SummarySource.AI_ONLINE), ai.generateDailySummary(context))
        val before = calls
        prefs = config.copy(aiMode = AiMode.OFFLINE_ONLY)
        assertEquals(fallback, ai.evaluateTask(input))
        prefs = config.copy(aiApiKey = " ")
        assertEquals(fallback, ai.evaluateTask(input))
        assertEquals(before, calls)
    }

    @Test fun connectionProbeReportsLatencyAndSpecificFailures() = runBlocking {
        var status = 200
        var tokens = 0
        val ai = client {
            val body = Buffer()
            it.request().body!!.writeTo(body)
            tokens = Json.parseToJsonElement(body.readUtf8()).jsonObject.getValue("max_tokens").jsonPrimitive.int
            status to wrapped("OK")
        }
        val probe = ai.testConnection()
        assertTrue(probe.success && "ms" in probe.message)
        assertEquals(64, tokens)
        for (code in listOf(401, 402, 404)) {
            status = code
            val failure = ai.testConnection()
            assertFalse(failure.success)
            assertTrue(code.toString() in failure.message)
        }
        assertEquals("网络超时", client { throw SocketTimeoutException() }.testConnection().message)
    }

    @Test fun cancellationIsNeverConvertedToOfflineSuccess() = runBlocking {
        val cancelled = object : AiEngine by OfflineAiEngine {
            override suspend fun evaluateTask(input: TaskInput): TaskEvaluation = throw CancellationException()
            override suspend fun generateDailySummary(context: SummaryContext): SummaryGeneration = throw CancellationException()
        }
        val ai = HybridAiRouter({ config }, cancelled)
        assertTrue(runCatching { ai.evaluateTask(input) }.exceptionOrNull() is CancellationException)
        assertTrue(runCatching { ai.generateDailySummary(context) }.exceptionOrNull() is CancellationException)
    }

    @Test fun cancellingSummaryCancelsTheOkHttpCall() = runBlocking {
        val started = CompletableDeferred<Call>()
        val release = java.util.concurrent.CountDownLatch(1)
        val remote = client {
            started.complete(it.call())
            release.await(5, java.util.concurrent.TimeUnit.SECONDS)
            200 to wrapped(summary())
        }
        val ai = HybridAiRouter({ config }, remote)
        val pending = async { ai.generateDailySummary(context) }
        try {
            val call = withTimeout(5000) { started.await() }
            pending.cancelAndJoin()
            assertTrue(call.isCanceled())
            assertTrue(pending.isCancelled)
        } finally {
            release.countDown()
        }
    }

    private val reflection = FocusReflectionInput("科研", 1800, 1, 0, FocusSource.TIMER,
        "跑通实验", "08:00-08:30")

    @Test fun reflectionRequestValidatesNumbersClampsAndKeepsFirstThreeValidTasks() = runBlocking {
        val long = "研🧪".repeat(30)
        fun item(title: String, score: String, level: String = "KEY_NODE") =
            """{"title":"$title","detailNote":"细节","difficulty":$score,"milestoneLevel":"$level","reason":"$long"}"""
        val rows = listOf(item(long, "9"), item("整理笔记", "-1"), item("推导", "1.2"), item("第四条", "1"))
        val answer = """{"intensity":8,"intensityReason":"$long","extractedTasks":[${rows.joinToString()}]}"""
        var timeout = 0
        val buffer = Buffer()
        val remote = client {
            timeout = it.readTimeoutMillis()
            it.request().body!!.writeTo(buffer)
            200 to wrapped(answer)
        }
        val result = remote.analyzeFocusReflection(reflection)
        val body = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
        assertEquals(30000, timeout)
        assertEquals("deepseek-flash", body.getValue("model").jsonPrimitive.content)
        assertEquals(1536, body.getValue("max_tokens").jsonPrimitive.int)
        assertEquals("json_object", body.getValue("response_format").jsonObject.getValue("type").jsonPrimitive.content)
        val user = body.getValue("messages").jsonArray.last().jsonObject.getValue("content").jsonPrimitive.content
        assertEquals(reflection, Json.decodeFromString<FocusReflectionInput>(user))
        assertEquals(1.35, result.intensity, 0.0)
        assertEquals("研🧪".repeat(20), result.intensityReason)
        assertEquals(listOf("研🧪".repeat(15), "整理笔记", "推导"), result.extractedTasks.map { it.title })
        assertEquals(listOf(2.0, 0.6, 1.2), result.extractedTasks.map { it.difficulty })
        assertTrue(result.extractedTasks.all { it.reason == "研🧪".repeat(20) && it.detailNote == "细节" })
    }

    @Test fun malformedAnalysisFallsBackOnlyThroughRouterAndCancellationPropagates() = runBlocking {
        val valid = """{"intensity":0,"intensityReason":"一般","extractedTasks":[]}"""
        val remote = client { 200 to wrapped("not json") }
        assertEquals(0.65, remote.parseAnalysis(valid).intensity, 0.0)
        val invalid = listOf("{}", "{", valid.replace("[]", "{}"), valid.replace("[]", "[{}]"),
            valid.replace("一般", "  "), valid.replace("\"一般\"", "2")) +
            listOf("NaN", "1e999", "01", "\"1\"", "false", "null").map { valid.replace(":0", ":$it") }
        for (text in invalid) assertTrue(text, runCatching { remote.parseAnalysis(text) }.isFailure)
        val router = HybridAiRouter({ config }, remote)
        assertEquals(OfflineAiEngine.analyzeFocusReflection(reflection), router.analyzeFocusReflection(reflection))
        assertTrue(runCatching { router.analyzeOnline(reflection) }.isFailure)
        val cancelled = object : AiEngine by OfflineAiEngine {
            override suspend fun analyzeFocusReflection(input: FocusReflectionInput): FocusAnalysisResult =
                throw CancellationException()
        }
        val result = runCatching { HybridAiRouter({ config }, cancelled).analyzeFocusReflection(reflection) }
        assertTrue(result.exceptionOrNull() is CancellationException)
    }

    @Test fun cancellingReflectionCancelsOkHttpCall() = runBlocking {
        val started = CompletableDeferred<Call>()
        val release = java.util.concurrent.CountDownLatch(1)
        val remote = client {
            started.complete(it.call())
            release.await(5, java.util.concurrent.TimeUnit.SECONDS)
            200 to wrapped("{}")
        }
        val job = async { HybridAiRouter({ config }, remote).analyzeFocusReflection(reflection) }
        try {
            val call = withTimeout(5000) { started.await() }
            job.cancelAndJoin()
            assertTrue(job.isCancelled && call.isCanceled())
        } finally {
            release.countDown()
        }
    }

    @Test fun offlineReflectionUsesFlowAndExtractsActionsInsteadOfFeelings() = runBlocking {
        suspend fun analyze(text: String) = OfflineAiEngine.analyzeFocusReflection(reflection.copy(reflection = text))
        val high = analyze("很开心！跑通了模型。然后推导公式；完成了实验记录\n顺手整理笔记")
        val low = analyze("走神，刷手机，分心，卡壳很久，断断续续。")
        assertTrue(high.intensity in 1.01..1.25 && low.intensity in 0.75..0.99)
        assertEquals(listOf("跑通了模型", "推导公式", "实验记录"), high.extractedTasks.map { it.title })
        assertTrue(high.extractedTasks.first().difficulty > 1)
        assertEquals(MilestoneLevel.KEY_NODE, high.extractedTasks.first().milestoneLevel)
        assertTrue(analyze("好").extractedTasks.isEmpty())
        assertTrue(analyze("投入").intensityReason.length in 1..40)
        assertTrue(analyze("  ").extractedTasks.isEmpty())
    }

    @Test fun exactChineseExamplesKeepObjectsConditionsAndRejectNonActions() = runBlocking {
        suspend fun titles(text: String) = OfflineAiEngine.analyzeFocusReflection(reflection.copy(reflection = text))
            .extractedTasks.map { it.title }
        assertEquals(listOf("复习了栈、队列和链表，重点是边界条件"), titles("复习了栈、队列和链表，重点是边界条件。"))
        assertEquals(emptyList<String>(), titles("没完成实验，明天继续调试。"))
        assertEquals(emptyList<String>(), titles("好"))
        assertEquals(listOf("推导了公式"), titles("推导了公式，但还没证明收敛性。"))
        assertEquals(listOf("洛谷 P1886","整理了线代笔记"), titles("完成了洛谷 P1886，然后整理了线代笔记。"))
        assertEquals(3, titles("推导公式；推导公式；复习线代；实现接口；完成实验").size)
        val long = "推导" + "🌱".repeat(50)
        val result = OfflineAiEngine.analyzeFocusReflection(reflection.copy(reflection = long)).extractedTasks.single()
        assertEquals(long, result.detailNote)
        assertEquals(30, result.title.codePointCount(0, result.title.length))
    }

    @Test fun offlineKeepsCourseNamesAndRespectsFutureClauses() = runBlocking {
        suspend fun titles(text: String) = OfflineAiEngine.analyzeFocusReflection(reflection.copy(reflection = text))
            .extractedTasks.map { it.title }
        for (text in listOf("复习了操作系统和计算机网络", "今天学习了并查集和归并排序", "复习了线代，计算机网络和数据结构")) {
            assertEquals(listOf(text), titles(text))
        }
        assertEquals(listOf("并查集练习"), titles("完成了并查集练习。"))
        assertEquals(listOf("学习计划"), titles("完成了学习计划"))
        assertEquals(emptyList<String>(), titles("明天复习线代，整理错题。"))
        assertEquals(listOf("整理了笔记"), titles("没有做完实验，但整理了笔记。"))
        assertEquals(listOf("复习了线代", "计算了矩阵的行列式"), titles("复习了线代，并计算了矩阵的行列式。"))
    }

    @Test fun fullReflectionMatchesOnlyOwnershipAndKeepsEvidenceStrict() = runBlocking {
        val a = PlanItemPrompt("a", "LA-3", "", "线性代数", "矩阵", "数学", 1.3, "",
            listOf("基础解系", "证明收敛性"), "")
        val b = a.copy(id = "b", code = "CS-1", title = "补码", tag = "系统", substeps = listOf("ALU"))
        suspend fun analyze(text: String, tag: String = "", plans: List<PlanItemPrompt> = listOf(a, b)) =
            OfflineAiEngine.analyzeFocusReflection(reflection.copy(reflection = text, tag = tag, candidatePlanItems = plans))
        for (text in listOf("矩阵", "基础解系有点卡壳", "没有证明收敛性", "明天证明收敛性", "LA-3")) {
            val result = analyze(text)
            assertEquals(text, a.id, result.matchedPlanItemId)
            assertTrue(text, result.extractedTasks.isEmpty())
            assertTrue(text, result.matchedSubsteps.isEmpty() && result.matchedSubstepsByItem.values.all { it.isEmpty() })
        }
        assertEquals(a.id, analyze("线性代数", plans = listOf(a, b.copy(group = "计组"))).matchedPlanItemId)
        assertNull(analyze("线性代数").matchedPlanItemId)
        assertEquals(b.id, analyze("线性代数", tag = " 系统 ").matchedPlanItemId)
        assertEquals(a.id, analyze("基础解系", tag = "系统").matchedPlanItemId)
        assertEquals(b.id, analyze("基础解系、补码", tag = "数学").matchedPlanItemId)
        assertEquals(a.id, analyze("补码 LA-3", tag = "系统").matchedPlanItemId)
        assertEquals(b.id, analyze("alu").matchedPlanItemId)
        assertNull(analyze("VALUE LA-30").matchedPlanItemId)
        val tied = listOf(a.copy(ambiguousCode = true), b.copy(code = a.code, ambiguousCode = true))
        assertNull(analyze("LA-3", plans = tied).matchedPlanItemId)
        assertEquals(b.id, analyze("LA-3 补码", plans = tied).matchedPlanItemId)
        val mixed = analyze("基础解系还没完成。整理笔记。明天证明收敛性")
        assertEquals(a.id, mixed.matchedPlanItemId)
        assertEquals(listOf("整理笔记"), mixed.extractedTasks.map { it.title })
        assertTrue(mixed.matchedSubsteps.isEmpty())
    }

    @Test fun anchorAmbiguityLockAndStepEvidence() = runBlocking {
        val plan = PlanItemPrompt("p","LA-3","期末","数学","矩阵","线代",1.45,"",listOf("P39 补码","证明收敛性"),"")
        val both = listOf(plan,plan.copy(id = "b", code = "LA-30",title = "向量"))
        suspend fun run(text: String) = OfflineAiEngine.analyzeFocusReflection(reflection.copy(tag = "线代",
            candidatePlanItems = both, reflection = text))
        assertNull(run("复习了线代").matchedPlanItemId)
        assertEquals("b", run("完成了 LA-30").matchedPlanItemId)
        val result = run("独立推导了 LA-3 的补码，但还没证明收敛性")
        assertEquals(listOf("P39 补码"), result.matchedSubsteps)
        assertTrue(result.extractedTasks.single().difficulty > plan.difficultyAnchor)
        assertTrue(OfflineAiEngine.evaluateTask(input.copy(boundPlanItem = plan, title = "整理题解")).difficulty < 1.45)
        assertTrue(run("明天证明收敛性").matchedSubsteps.isEmpty())
        val response = """{"intensity":1,"intensityReason":"正常","extractedTasks":[],"matchedPlanItemId":"fake","matchedSubsteps":["幻觉"," P39 补码 "]}"""
        val ai = client { 200 to wrapped(response) }
        val auto = ai.analyzeFocusReflection(reflection.copy(candidatePlanItems = both))
        assertNull(auto.matchedPlanItemId)
        assertTrue(auto.matchedSubsteps.isEmpty())
        val locked = ai.analyzeFocusReflection(reflection.copy(boundPlanItem = plan, planMatchLocked = true))
        assertEquals("p", locked.matchedPlanItemId)
        assertEquals(listOf("P39 补码"), locked.matchedSubsteps)
    }

    @Test fun officialRetriesAndDiagnosticsAreBoundedAndRedacted() = runBlocking {
        val bodies = mutableListOf<JsonObject>()
        var status = 503
        var next = 200
        var reply = wrapped("OK")
        var retry = "0"
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = Buffer()
            chain.request().body!!.writeTo(buffer)
            bodies += Json.parseToJsonElement(buffer.readUtf8()).jsonObject
            val code = status
            status = next
            Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request()).code(code)
                .header("Retry-After", retry).message("test").body(reply.toResponseBody()).build()
        }.build()
        val ai = DeepSeekAiClient({ UserPreferences(aiApiKey = "local-test") }, http)
        assertTrue(ai.testConnection().success)
        assertEquals(2, bodies.size)
        assertEquals("disabled", bodies.first().getValue("thinking").jsonObject.getValue("type").jsonPrimitive.content)
        for (code in listOf(400,401,402,403,404,422,501,408,429,500,502,503,504)) {
            status = code
            next = code
            bodies.clear()
            assertTrue("$code" in ai.testConnection().message)
            assertEquals(if (code in listOf(408,429,500,502,503,504)) 2 else 1, bodies.size)
        }
        retry = "99"
        bodies.clear()
        assertFalse(ai.testConnection().success)
        assertEquals(1,bodies.size)
        retry = "0"
        status = 200
        next = 200
        for (body in listOf(wrapped("  "),wrapped("OK").replace("stop","length"),wrapped("NO"),"{}")) {
            bodies.clear()
            reply = body
            assertFalse(ai.testConnection().success)
            assertEquals(if (body.contains("  ") || "length" in body) 2 else 1,bodies.size)
            if ("length" in body) assertTrue(bodies.last().getValue("max_tokens").jsonPrimitive.int > 64)
        }
        reply = wrapped("private response")
        assertTrue(runCatching { ai.evaluateTask(input) }.isFailure)
        val info = requireNotNull(ai.lastCall.value)
        assertEquals(1,info.attempts)
        assertEquals("格式错误",info.result)
        assertFalse("local-test" in info.toString() || "private" in info.toString())
        assertEquals(512,bodies.last().getValue("max_tokens").jsonPrimitive.int)
        reply = wrapped(summary())
        ai.generateDailySummary(context)
        assertEquals(768,bodies.last().getValue("max_tokens").jsonPrimitive.int)
    }

    @Test fun cancellationDuringBackoffDoesNotPublishFailureOrTryAgain() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var calls = 0
        val ai = client { calls++; started.complete(Unit); 503 to "{}" }
        val job = launch { ai.testConnection() }
        started.await()
        delay(50)
        job.cancelAndJoin()
        assertEquals(1,calls)
        assertNull(ai.lastCall.value)
    }

    @Test fun transportClassificationAndStructureChecks() = runBlocking {
        for ((error,expected) in listOf(java.net.SocketException("secret") to "网络失败",
            SocketTimeoutException("secret") to "超时", javax.net.ssl.SSLHandshakeException("secret") to "证书或 TLS 错误")) {
            var count = 0
            val api = client { count++; throw error }
            assertFalse(api.testConnection().success)
            assertEquals(expected, api.lastCall.value?.result)
            assertEquals(if (error is javax.net.ssl.SSLException) 1 else 2,count)
        }
        val valid = """{"intensity":1,"intensityReason":"正常","extractedTasks":[],"matchedPlanItemId":null,"matchedSubsteps":[]}"""
        for (bad in listOf(valid.replace("null","1"),valid.replace("[]}", "[1]}"),
            valid.replace("[]", "[{}]"))) {
            val ai = client { 200 to wrapped(bad) }
            assertTrue(runCatching { ai.analyzeFocusReflection(reflection) }.isFailure)
            assertEquals("格式错误",ai.lastCall.value?.result)
            assertEquals(1,ai.lastCall.value?.attempts)
        }
        var called = false
        val api = client {
            called = true
            val buf = Buffer()
            it.request().body!!.writeTo(buf)
            assertFalse("thinking" in buf.readUtf8())
            200 to wrapped("OK")
        }
        assertFalse(api.probe(config.copy(aiBaseUrl = "http://example.invalid")).success)
        assertFalse(called)
        assertTrue(api.testConnection().success)
        assertTrue(called)
    }

    @Test fun truncationRaisesBudgetAndReasoningNeverReplacesBody() = runBlocking {
        val limits = mutableListOf<Int>()
        var body = wrapped("OK").replace("stop","length")
        val ai = client {
            val buffer = Buffer()
            it.request().body!!.writeTo(buffer)
            limits += Json.parseToJsonElement(buffer.readUtf8()).jsonObject.getValue("max_tokens").jsonPrimitive.int
            200 to if (limits.size == 1) body else wrapped("OK")
        }
        assertTrue(ai.testConnection().success)
        assertEquals(listOf(64,128),limits)
        var attempts = 0
        val empty = client {
            attempts++
            200 to """{"choices":[{"finish_reason":"stop","message":{"content":"","reasoning_content":"OK"}}]}"""
        }
        assertFalse(empty.testConnection().success)
        assertEquals("空回复",empty.lastCall.value?.result)
        assertEquals(2,attempts)
        val none = OfflineAiEngine.analyzeFocusReflection(reflection.copy(reflection = "明天推导公式并证明定理"))
        assertTrue(none.extractedTasks.isEmpty())
    }

    @Test fun perItemWeightsAndStepsRequireBoundIdsAndCompletePositiveNumbers() = runBlocking {
        val a = PlanItemPrompt("a", "CS-1", "", "", "补码", "", 1.0, "", listOf("补码"), "")
        val b = a.copy(id = "b", code = "LA-1", title = "矩阵", substeps = listOf("矩阵"))
        val input = reflection.copy(boundPlanItem = a, boundPlanItems = listOf(a, b), planMatchLocked = true)
        suspend fun run(weights: String): FocusAnalysisResult {
            val json = """{"intensity":1,"intensityReason":"正常","extractedTasks":[
                {"title":"线代","detailNote":"","difficulty":1,"milestoneLevel":"EXPLORE","reason":"计算","planItemId":"b"}],
                "matchedSubstepsByItem":{"a":["补码","矩阵"],"b":["矩阵"],"x":["错误"]},"itemAllocations":$weights}"""
            return client { 200 to wrapped(json) }.analyzeFocusReflection(input)
        }
        val valid = run("""{"a":1,"b":3}""")
        assertEquals(mapOf("a" to 1.0, "b" to 3.0), valid.itemAllocations)
        assertEquals(mapOf("a" to listOf("补码"), "b" to listOf("矩阵")), valid.matchedSubstepsByItem)
        assertEquals("b", valid.extractedTasks.single().planItemId)
        for (bad in listOf("{}", """{"x":1}""", """{"a":1}""", """{"a":1,"b":0}""", """{"a":1,"b":-2}""",
            """{"a":1,"b":"3"}""", """{"a":1,"b":1e999}""")) {
            assertTrue(bad, run(bad).itemAllocations.isEmpty())
        }
    }

    @Test fun explicitDurationsSplitOnlyTheUnassignedTimeAndRejectOverBudgetClaims() = runBlocking {
        val a = PlanItemPrompt("a", "CS-1", "", "", "补码", "", 1.0, "", listOf("补码"), "")
        val b = a.copy(id = "b", code = "LA-1", title = "矩阵", estimatedMinutes = 30, focusedSeconds = 600)
        val c = a.copy(id = "c", code = "MA-1", title = "积分", estimatedMinutes = 40)
        suspend fun weights(text: String) = OfflineAiEngine.analyzeFocusReflection(reflection.copy(actualSeconds = 3600,
            reflection = text, boundPlanItems = listOf(a, b, c), planMatchLocked = true)).itemAllocations
        for (time in listOf("半小时", "0.5 小时", "30 min", "30分钟", "30m")) {
            assertEquals(mapOf("a" to 1800.0, "b" to 600.0, "c" to 1200.0), weights("推导补码 $time，复习矩阵"))
        }
        assertTrue(weights("推导补码 60 分钟").isEmpty())
        assertTrue(weights("推导补码 31 分钟，复习矩阵半小时").isEmpty())
        assertTrue(weights("明天推导补码 30 分钟").isEmpty())
    }
}
