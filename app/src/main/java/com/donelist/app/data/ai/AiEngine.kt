package com.donelist.app.data.ai

import com.donelist.app.data.local.entity.DoneRecord
import com.donelist.app.domain.model.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface AiEngine {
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
data class ScoredTask(val task: TaskInput, val difficultyScore: Double, val taskRawScore: Double)

@Serializable
data class FocusInput(
    val mode: FocusMode, val tag: String, val actualSeconds: Int,
    val flowState: FlowState, val efficiencyFactor: Double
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
