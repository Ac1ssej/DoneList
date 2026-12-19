package com.donelist.app.data.ai

import com.donelist.app.data.local.entity.DoneRecord
import com.donelist.app.data.local.entity.FocusSession
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.donelist.app.domain.model.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface AiEngine {
    suspend fun analyzeFocusReflection(input: FocusReflectionInput): FocusAnalysisResult
    suspend fun evaluateTask(input: TaskInput): TaskEvaluation
    suspend fun generateDailySummary(context: SummaryContext): SummaryGeneration
    suspend fun testConnection(): ConnectionTestResult
}

@Serializable
data class TaskInput(
    val title: String, val detailNote: String, val feynmanReflection: String,
    val recordMode: RecordMode, val quantity: Double?, val unitLabel: String,
    val milestoneLevel: MilestoneLevel?
)

fun DoneRecord.input() = TaskInput(title, detailNote, feynmanReflection, recordMode, quantity, unitLabel, milestoneLevel)

@Serializable
data class FocusReflectionInput(
    val tag: String, val actualSeconds: Int, val pauseCount: Int, val resetCount: Int,
    val source: FocusSource, val reflection: String, val timeRange: String
)

data class ExtractedTaskItem(
    val title: String, val detailNote: String, val difficulty: Double,
    val milestoneLevel: MilestoneLevel, val reason: String
)

data class FocusAnalysisResult(
    val intensity: Double, val intensityReason: String, val extractedTasks: List<ExtractedTaskItem>
)

private val hourMinute = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
internal fun localTime(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(hourMinute)
internal fun FocusSession.timeRange() = "${localTime(startedAt)}-${localTime(endedAt)}"
internal fun FocusSession.analysisInput() = FocusReflectionInput(
    tag, actualSeconds, pauseCount, resetCount, source, reflection, timeRange()
)

@Serializable
data class ScoredTask(
    val task: TaskInput, val difficultyScore: Double, val taskRawScore: Double,
    val completedTime: String, val tag: String, val sourceFocusOrder: Int?
)

@Serializable
data class FocusInput(
    val mode: FocusMode, val tag: String, val actualSeconds: Int,
    val flowState: FlowState, val efficiencyFactor: Double,
    val orderIndex: Int, val timeRange: String, val reflection: String, val aiIntensity: Double, val source: FocusSource
)

@Serializable
data class SummaryContext(
    val dateKey: String, val tasks: List<ScoredTask>, val focus: List<FocusInput>,
    val actionScore: Int, val focusEfficiency: Double,
    val sevenDayAverage: Double, val activeDays: Int
) {
    fun payload() = Json.encodeToString(this)
}

data class TaskEvaluation(
    val difficulty: Double, val milestone: MilestoneLevel?, val reason: String, val source: DifficultySource
)

data class SummaryGeneration(val text: String, val source: SummarySource)
data class ConnectionTestResult(val success: Boolean, val message: String)

internal fun String.limitChars(max: Int) =
    if (codePointCount(0, length) <= max) this else substring(0, offsetByCodePoints(0, max))
