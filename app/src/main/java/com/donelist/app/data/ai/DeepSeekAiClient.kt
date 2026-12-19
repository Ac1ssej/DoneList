package com.donelist.app.data.ai

import com.donelist.app.data.local.prefs.UserPreferences
import com.donelist.app.domain.engine.ActionScoreConfig
import com.donelist.app.domain.model.*
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

class DeepSeekAiClient(
    private val preferences: suspend () -> UserPreferences,
    client: OkHttpClient = OkHttpClient()
) : AiEngine {
    private val http = client.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).followRedirects(false).build()

    private val reflectionHttp = http.newBuilder().readTimeout(15, TimeUnit.SECONDS).build()
    private val number = Regex("-?(0|[1-9][0-9]*)([.][0-9]+)?([eE][+-]?[0-9]+)?")

    override suspend fun analyzeFocusReflection(input: FocusReflectionInput): FocusAnalysisResult {
        val content = request(
            """根据专注心得分析投入强度，提取最多三项已完成的成果，不编造、不列待办。仅返回 JSON。
                {"intensity":1.1,"intensityReason":"投入依据","extractedTasks":[{"title":"成果标题","detailNote":"细节","difficulty":1.2,"milestoneLevel":"KEY_NODE","reason":"难度依据"}]}
                intensity 范围 0.65 到 1.35，difficulty 范围 0.6 到 2.0。标题最多30字，两种依据各不超过40字。
                milestoneLevel 限 EXPLORE、HALFWAY、KEY_NODE、BREAKTHROUGH。无成果时 extractedTasks 为 []。""".trimIndent(),
            Json.encodeToString(input), 420, jsonOnly = true, transport = reflectionHttp
        )
        return parseAnalysis(content)
    }

    private fun JsonObject.text(key: String): String? =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()

    private fun JsonObject.finiteNumber(key: String): Double? =
        (get(key) as? JsonPrimitive)?.takeIf { !it.isString && number.matches(it.content) }
            ?.doubleOrNull?.takeIf { it.isFinite() }

    internal fun parseAnalysis(content: String): FocusAnalysisResult {
        val obj = Json.parseToJsonElement(content).jsonObject
        val intensity = requireNotNull(obj.finiteNumber("intensity"))
        val reason = requireNotNull(obj.text("intensityReason")?.takeIf { it.isNotEmpty() })
        val rows = requireNotNull(obj["extractedTasks"] as? JsonArray)
        val tasks = rows.asSequence().mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            val title = row.text("title")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val detail = row.text("detailNote") ?: return@mapNotNull null
            val difficulty = row.finiteNumber("difficulty") ?: return@mapNotNull null
            val level = MilestoneLevel.entries.find { it.name == row.text("milestoneLevel") } ?: return@mapNotNull null
            val why = row.text("reason") ?: return@mapNotNull null
            ExtractedTaskItem(title.limitChars(30), detail,
                difficulty.coerceIn(ActionScoreConfig.DIFFICULTY_MIN, ActionScoreConfig.DIFFICULTY_MAX),
                level, why.limitChars(40))
        }.take(3).toList()
        require(rows.isEmpty() || tasks.isNotEmpty()) { "返回的成果格式无效" }
        return FocusAnalysisResult(intensity.coerceIn(ActionScoreConfig.EFFICIENCY_MIN, ActionScoreConfig.EFFICIENCY_MAX),
            reason.limitChars(40), tasks)
    }

    override suspend fun evaluateTask(input: TaskInput): TaskEvaluation {
        val content = request(
            """评估已完成事项的难度，只返回 JSON，格式为 {"difficulty":1.45,"milestone":"KEY_NODE","reason":"28字内中文依据"}。难度范围 0.6 到 2.0。阶段限 EXPLORE、HALFWAY、KEY_NODE、BREAKTHROUGH，非阶段任务填 null。""",
            Json.encodeToString(input), 160, jsonOnly = true
        )
        return parseEvaluation(content, input.recordMode)
    }

    override suspend fun generateDailySummary(context: SummaryContext) = SummaryGeneration(
        request("用自然、简短的中文回顾当天成果、收获和专注效率，参考近七日均值与活跃天数。严格按照 orderIndex 与 timeRange 的时间先后顺序串联各段专注，严禁颠倒顺序。按 sourceFocusOrder 关联成果，结合 completedTime 回顾独立事项。只依据记录，不编造事实，不列待办。仅输出正文。",
            context.payload(), 500), SummarySource.AI_ONLINE
    )

    override suspend fun testConnection(): ConnectionTestResult {
        val start = System.nanoTime()
        return try {
            request("仅回复 OK", "测试", 16)
            ConnectionTestResult(true, "连接成功 · ${(System.nanoTime() - start) / 1_000_000} ms")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            ConnectionTestResult(false, when (e) {
                is SocketTimeoutException -> "网络超时"
                is ApiError -> e.message.orEmpty()
                is IllegalArgumentException -> "请检查接口地址与返回格式"
                else -> "无法连接，请检查网络与接口地址"
            })
        }
    }

    private suspend fun request(
        system: String, user: String, tokens: Int, jsonOnly: Boolean = false, transport: OkHttpClient = http
    ): String {
        val settings = preferences()
        if (settings.aiApiKey.isBlank()) throw ApiError("请先填写 API Key")
        val body = buildJsonObject {
            put("model", settings.aiModel)
            put("max_tokens", tokens)
            if (jsonOnly) putJsonObject("response_format") { put("type", "json_object") }
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", system) }
                addJsonObject { put("role", "user"); put("content", user) }
            }
        }
        val request = Request.Builder().url(settings.aiBaseUrl.trimEnd('/') + "/chat/completions")
            .header("Authorization", "Bearer " + settings.aiApiKey)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val raw = suspendCancellableCoroutine<String> { continuation ->
            val call = transport.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)
                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching {
                        response.use {
                            if (!it.isSuccessful) throw ApiError(when (it.code) {
                                401 -> "401 · Key 无效"
                                402 -> "402 · 余额不足"
                                404 -> "404 · 模型或端点错误"
                                else -> "服务返回 HTTP ${it.code}"
                            })
                            it.body?.string().orEmpty()
                        }
                    })
                }
            })
        }
        val content = Json.parseToJsonElement(raw).jsonObject["choices"]?.jsonArray
            ?.firstOrNull()?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonPrimitive
        return content?.takeIf { it.isString && it.content.isNotBlank() }?.content?.trim()
            ?: throw ApiError("接口未返回有效内容")
    }

    private class ApiError(message: String) : IOException(message)

    @Serializable
    private data class Evaluation(val difficulty: Double, val milestone: MilestoneLevel?, val reason: String)

    internal fun parseEvaluation(content: String, mode: RecordMode): TaskEvaluation {
        val obj = Json.parseToJsonElement(content).jsonObject
        require(obj.finiteNumber("difficulty") != null) {
            "难度必须为 JSON 数字"
        }
        val result = Json.decodeFromJsonElement<Evaluation>(obj)
        require(result.difficulty.isFinite() && result.reason.isNotBlank()) { "评测结果缺少有效难度或依据" }
        return TaskEvaluation(
            result.difficulty.coerceIn(ActionScoreConfig.DIFFICULTY_MIN, ActionScoreConfig.DIFFICULTY_MAX),
            result.milestone.takeIf { mode == RecordMode.MILESTONE },
            result.reason.trim().limitChars(40), DifficultySource.AI_ONLINE
        )
    }
}
