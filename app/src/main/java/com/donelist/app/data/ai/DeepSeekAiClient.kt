package com.donelist.app.data.ai

import com.donelist.app.data.local.prefs.UserPreferences
import com.donelist.app.domain.model.*
import java.io.*
import java.net.*
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

data class AiCallInfo(val type: String, val elapsedMs: Long, val attempts: Int, val result: String)

class DeepSeekAiClient(
    private val preferences: suspend () -> UserPreferences,
    client: OkHttpClient = OkHttpClient()
) : AiEngine {
    val lastCall = MutableStateFlow<AiCallInfo?>(null)
    private val http = client.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            // OkHttp otherwise follows a 503 with Retry-After: 0 even when connection retries are off.
            if (response.code == 503 && response.header("Retry-After")?.matches(Regex("0+")) == true)
                response.newBuilder().removeHeader("Retry-After").build() else response
        }.build()
    private val calibration = """仅语义明确时挂靠候选，临时杂事返回 null。锁定时沿用 boundPlanItem.id 或不挂靠。
        以 difficultyAnchor、difficultyContext 为基准，题解照抄降低，独立攻克难点略升，难度 0.6–2.0。
        对照 substeps 和 doneCriteria 判定阶段，matchedSubsteps 仅填真正推进的子步骤原文。
        否定、计划、感受、提及和卡点不能点亮步骤或提升阶段。阶段限 EXPLORE、HALFWAY、KEY_NODE、BREAKTHROUGH。"""

    override suspend fun analyzeFocusReflection(input: FocusReflectionInput) = request(
        "心得", """分析投入强度，按顺序去重提取最多三项实际推进或完成的动作。一个动作的并列对象合为一项。
            逗号、顿号、连接词和“完成了”本身不构成分割依据。独立动作各有对象才拆，保留题号、条件和必要细节。
            不提取否定、计划、感受或卡点，不凑成果，无成果返回空数组。强度 0.65–1.35，标题最多30字，依据最多40字。
            $calibration
            若有 boundPlanItems，每项成果的 planItemId 只能取其中一个 id。按各项实际时长或主次为全部绑定 id
            填写 itemAllocations 正数权重，matchedSubstepsByItem 按 id 分别列出对应任务的子步骤原文。
            未绑定时仅使用 matchedPlanItemId 和 matchedSubsteps。只返回 JSON。
            {"intensity":1.1,"intensityReason":"投入依据","extractedTasks":[{"title":"成果标题","detailNote":"细节","difficulty":1.2,"milestoneLevel":"KEY_NODE","reason":"难度依据","planItemId":null}],"matchedPlanItemId":null,"matchedSubsteps":[],"itemAllocations":{},"matchedSubstepsByItem":{}}""",
        Json.encodeToString(input), 1536, true
    ) { parseAnalysis(it).sanitize(input) }

    override suspend fun evaluateTask(input: TaskInput) = request(
        "评测", """评估已完成事项，非阶段任务 milestone 填 null。$calibration 只返回 JSON。
            {"difficulty":1.45,"milestone":"KEY_NODE","reason":"28字内中文依据","matchedPlanItemId":null,"matchedSubsteps":[]}""",
        Json.encodeToString(input), 512, true
    ) { parseEvaluation(it, input.recordMode).sanitize(input) }

    override suspend fun generateDailySummary(context: SummaryContext) = request(
        "总结", """用自然、简短的中文回顾已完成的事项。只输出以下四段，每个标题必须另起一行、按序各出现一次，正文非空。
            【今日总览】专注总时长、段数、平均利用率和行动力，仅写一行
            【专注脉络】
            · timeRange｜标签｜具体进展
            【成果与进展】蓝图进展与独立完成摘要
            【简评】结合近 7 日均值和投入状态客观复盘 1～2 句
            逐段按 orderIndex 正序逐字保留 timeRange（含前日/次日），严禁颠倒、遗漏或合并专注段。
            按 sourceFocusOrder 关联成果，结合 completedTime 回顾独立事项。仅依据真实记录和蓝图进展。
            无专注时脉络写「· 今日以独立记录为主，无计时专注段。」不重复总览，不添加其他【】标题，不编造事实或待办。""".trimIndent(),
        context.payload(), 768
    ) {
        val text = SummaryTemplate.validateAndNormalize(it, context) ?: throw Failure("格式错误", retry = true)
        SummaryGeneration(text, SummarySource.AI_ONLINE)
    }

    override suspend fun testConnection() = probe(preferences())

    suspend fun probe(config: UserPreferences): ConnectionTestResult {
        val start = System.nanoTime()
        return try {
            request("测试", "仅回复 OK", "测试", 64, draft = config) { require(it == "OK") }
            ConnectionTestResult(true, "连接成功 · ${elapsed(start)} ms")
        } catch (e: Failure) {
            ConnectionTestResult(false, if (e.label == "超时") "网络超时" else e.label)
        }
    }

    private fun elapsed(start: Long) = (System.nanoTime() - start) / 1_000_000
    private class Failure(val label: String, val retry: Boolean = false, val waitMs: Long = 300) : IOException(label)
    private fun classify(e: Exception) = when (e) {
        is Failure -> e
        is SocketTimeoutException, is InterruptedIOException -> Failure("超时", true)
        is SSLException, is java.security.cert.CertificateException -> Failure("证书或 TLS 错误")
        is EOFException, is SocketException, is UnknownHostException -> Failure("网络失败", true)
        is IOException -> Failure("网络失败", e !is ProtocolException)
        else -> Failure("格式错误")
    }

    private suspend fun <T : Any> request(
        type: String, system: String, user: String, tokens: Int, jsonOnly: Boolean = false,
        draft: UserPreferences? = null, parse: (String) -> T
    ): T {
        val start = System.nanoTime()
        var attempts = 0
        try {
            val result = withTimeoutOrNull(60_000) {
                val settings = draft ?: preferences()
                if (settings.aiApiKey.isBlank()) throw Failure("请先填写 API Key")
                val url = Request.Builder().url(settings.aiBaseUrl.trimEnd('/') + "/chat/completions").build().url
                if (!url.isHttps) throw Failure("接口必须使用 HTTPS")
                var limit = tokens
                repeat(2) {
                    ensureActive()
                    val body = buildJsonObject {
                        put("model", settings.aiModel)
                        put("max_tokens", limit)
                        if (url.host == "api.deepseek.com" && settings.aiModel in
                            setOf("deepseek-flash", "deepseek-pro", "deepseek-v4-flash", "deepseek-v4-pro"))
                            putJsonObject("thinking") { put("type", "disabled") }
                        if (jsonOnly) putJsonObject("response_format") { put("type", "json_object") }
                        putJsonArray("messages") {
                            addJsonObject { put("role", "system"); put("content", system) }
                            addJsonObject { put("role", "user"); put("content", user) }
                        }
                    }
                    val request = Request.Builder().url(url).header("Authorization", "Bearer " + settings.aiApiKey)
                        .post(body.toString().toRequestBody("application/json".toMediaType())).build()
                    attempts++
                    try {
                        return@withTimeoutOrNull parse(content(send(request)))
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        ensureActive()
                        val failure = classify(e)
                        if (attempts >= 2 || !failure.retry || failure.waitMs >= 60_000 - elapsed(start)) throw failure
                        if (failure.label == "截断") limit *= 2
                        delay(failure.waitMs)
                    }
                }
                throw Failure("网络失败")
            } ?: throw Failure("超时")
            currentCoroutineContext().ensureActive()
            lastCall.value = AiCallInfo(type, elapsed(start), attempts, "成功")
            return result
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            currentCoroutineContext().ensureActive()
            val failure = classify(e)
            lastCall.value = AiCallInfo(type, elapsed(start), attempts, failure.label)
            throw failure
        }
    }

    private fun retryDelay(header: String?): Long {
        if (header == null) return 300
        val seconds = header.toLongOrNull()
        if (seconds != null) return (seconds.coerceIn(0,60) * 1000).coerceAtLeast(300)
        return runCatching {
            (ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
                - System.currentTimeMillis()).coerceAtLeast(300)
        }.getOrDefault(300)
    }

    private suspend fun send(request: Request) = suspendCancellableCoroutine<String> { continuation ->
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) {
                continuation.resumeWith(runCatching {
                    response.use {
                        if (!it.isSuccessful) throw Failure("HTTP ${it.code}",
                            it.code in listOf(408,429,500,502,503,504), retryDelay(it.header("Retry-After")))
                        it.body?.string().orEmpty()
                    }
                })
            }
        })
    }

    private fun content(raw: String): String {
        if (raw.isBlank()) throw Failure("空回复", true)
        val choice = Json.parseToJsonElement(raw).jsonObject.getValue("choices").jsonArray.first().jsonObject
        when (choice.text("finish_reason")) {
            "length" -> throw Failure("截断", true)
            "stop" -> Unit
            else -> throw Failure("格式错误")
        }
        val message = choice.getValue("message").jsonObject
        if (message["content"] == JsonNull) throw Failure("空回复", true)
        return requireNotNull(message.text("content")).ifBlank { throw Failure("空回复", true) }
    }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
    private fun JsonObject.number(key: String): Double {
        val value = getValue(key).jsonPrimitive
        require(!value.isString && value.content.matches(Regex("""-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?""")))
        return value.double.also { require(it.isFinite()) }
    }
    private fun JsonObject.reason(key: String) = requireNotNull(text(key)?.takeIf { it.isNotBlank() }).limitChars(40)
    private fun JsonObject.id() = when (get("matchedPlanItemId")) {
        JsonNull, null -> null
        else -> requireNotNull(text("matchedPlanItemId"))
    }
    private fun JsonObject.steps() = get("matchedSubsteps")?.jsonArray.orEmpty().map {
        require(it is JsonPrimitive && it.isString)
        it.content
    }

    internal fun parseAnalysis(content: String): FocusAnalysisResult {
        val obj = Json.parseToJsonElement(content).jsonObject
        val tasks = obj.getValue("extractedTasks").jsonArray.map {
            val row = it.jsonObject
            val title = requireNotNull(row.text("title")?.takeIf(String::isNotBlank))
            ExtractedTaskItem(title.limitChars(30), requireNotNull(row.text("detailNote")),
                row.number("difficulty").coerceIn(0.6,2.0), MilestoneLevel.valueOf(requireNotNull(row.text("milestoneLevel"))),
                row.reason("reason"), row.text("planItemId"))
        }.distinctBy { it.title.lowercase() }.take(3)
        val weights = obj["itemAllocations"] as? JsonObject
        val allocations = weights?.mapValues { (id, _) ->
            runCatching { weights.number(id) }.getOrDefault(Double.NaN)
        }.orEmpty()
        val steps = (obj["matchedSubstepsByItem"] as? JsonObject)?.mapValues { (_, values) ->
            (values as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        }.orEmpty()
        return FocusAnalysisResult(obj.number("intensity").coerceIn(0.65,1.35), obj.reason("intensityReason"),
            tasks, obj.id(), obj.steps(), allocations, steps)
    }

    internal fun parseEvaluation(content: String, mode: RecordMode): TaskEvaluation {
        val obj = Json.parseToJsonElement(content).jsonObject
        val milestone = if (obj.getValue("milestone") == JsonNull) null else
            MilestoneLevel.valueOf(requireNotNull(obj.text("milestone")))
        return TaskEvaluation(obj.number("difficulty").coerceIn(0.6,2.0),
            milestone.takeIf { mode == RecordMode.MILESTONE }, obj.reason("reason"),
            DifficultySource.AI_ONLINE, obj.id(), obj.steps())
    }
}
