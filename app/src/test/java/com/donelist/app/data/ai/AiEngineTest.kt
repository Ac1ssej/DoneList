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

    private fun client(reply: (Interceptor.Chain) -> Pair<Int, String>): DeepSeekAiClient {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val (code, body) = reply(chain)
            Response.Builder().protocol(Protocol.HTTP_1_1).request(chain.request()).code(code)
                .message("test").body(body.toResponseBody()).build()
        }.build()
        return DeepSeekAiClient({ config }, http)
    }

    private fun wrapped(content: String) = """{"choices":[{"message":{"content":${JsonPrimitive(content)}}}]}"""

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

    @Test fun requestUsesConfiguredEndpointAndClampsUnicodeJson() = runBlocking {
        var request: Request? = null
        var timeouts = 0 to 0
        val ai = client {
            request = it.request()
            timeouts = it.connectTimeoutMillis() to it.readTimeoutMillis()
            200 to wrapped("""{"difficulty":8.5,"milestone":"KEY_NODE","reason":"${"研🧪".repeat(30)}"}""")
        }
        val result = ai.evaluateTask(input)
        assertEquals(5000 to 12000, timeouts)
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
        response = 200 to wrapped("总结")
        assertEquals(SummaryGeneration("总结", SummarySource.AI_ONLINE), ai.generateDailySummary(context))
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
        assertEquals(16, tokens)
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
            200 to wrapped("旧总结")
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
        val rows = listOf(item(" ", "1"), item(long, "9"), item("阶段无效", "1", "X"),
            item("错误类型", "\"1.2\""), item("整理笔记", "-1"), item("推导", "1.2"), item("第四条", "1"))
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
        assertEquals(15000, timeout)
        assertEquals("deepseek-flash", body.getValue("model").jsonPrimitive.content)
        assertEquals(420, body.getValue("max_tokens").jsonPrimitive.int)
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
        assertTrue(analyze("好").extractedTasks.single().title.contains("科研"))
        assertTrue(analyze("投入").intensityReason.length in 1..40)
        assertTrue(analyze("  ").extractedTasks.isEmpty())
    }
}
