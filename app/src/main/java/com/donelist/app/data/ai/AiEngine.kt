package com.donelist.app.data.ai

import com.donelist.app.data.local.entity.DoneRecord
import com.donelist.app.data.local.entity.FocusSession
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.donelist.app.domain.engine.LogicalDay
import com.donelist.app.domain.model.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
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
    val milestoneLevel: MilestoneLevel?,
    val tag: String = "", val boundPlanItem: PlanItemPrompt? = null,
    val candidatePlanItems: List<PlanItemPrompt> = emptyList()
)

fun DoneRecord.input() = TaskInput(title, detailNote, feynmanReflection, recordMode, quantity, unitLabel, milestoneLevel, tag)

@Serializable
data class FocusReflectionInput(
    val tag: String, val actualSeconds: Int, val pauseCount: Int, val resetCount: Int,
    val source: FocusSource, val reflection: String, val timeRange: String,
    val boundPlanItem: PlanItemPrompt? = null, val candidatePlanItems: List<PlanItemPrompt> = emptyList(),
    val planMatchLocked: Boolean = false,
    val boundPlanItems: List<PlanItemPrompt> = emptyList()
) {
    internal val bindings get() = boundPlanItems.ifEmpty { listOfNotNull(boundPlanItem) }
}

data class ExtractedTaskItem(
    val title: String, val detailNote: String, val difficulty: Double,
    val milestoneLevel: MilestoneLevel, val reason: String, val planItemId: String? = null
)

data class FocusAnalysisResult(
    val intensity: Double, val intensityReason: String, val extractedTasks: List<ExtractedTaskItem>,
    val matchedPlanItemId: String? = null, val matchedSubsteps: List<String> = emptyList(),
    val itemAllocations: Map<String, Double> = emptyMap(),
    val matchedSubstepsByItem: Map<String, List<String>> = emptyMap()
)

private val hourMinute = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
internal fun localTime(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(hourMinute)
internal fun FocusSession.analysisInput() = FocusReflectionInput(
    tag, actualSeconds, pauseCount, resetCount, source, reflection, LogicalDay.formatTimeRange(dateKey, startedAt, endedAt)
)

@Serializable
data class ScoredTask(
    val task: TaskInput, val difficultyScore: Double, val taskRawScore: Double,
    val completedTime: String, val tag: String, val sourceFocusOrder: Int?,
    val planCode: String = "", val planTitle: String = ""
)

@Serializable
data class FocusInput(
    val mode: FocusMode, val tag: String, val actualSeconds: Int,
    val flowState: FlowState, val efficiencyFactor: Double,
    val orderIndex: Int, val timeRange: String, val reflection: String, val aiIntensity: Double, val source: FocusSource,
    val planCode: String = "", val planTitle: String = ""
)

@Serializable
data class SummaryContext(
    val dateKey: String, val tasks: List<ScoredTask>, val focus: List<FocusInput>,
    val actionScore: Int, val focusEfficiency: Double,
    val sevenDayAverage: Double, val activeDays: Int,
    val weeklyPlans: List<WeeklyPlanSummaryInput> = emptyList()
) {
    fun payload() = Json.encodeToString(this)
}

data class TaskEvaluation(
    val difficulty: Double, val milestone: MilestoneLevel?, val reason: String, val source: DifficultySource,
    val matchedPlanItemId: String? = null, val matchedSubsteps: List<String> = emptyList()
)

data class SummaryGeneration(val text: String, val source: SummarySource)
data class ConnectionTestResult(val success: Boolean, val message: String)

internal fun String.limitChars(max: Int) =
    if (codePointCount(0, length) <= max) this else substring(0, offsetByCodePoints(0, max))

@Serializable
data class PlanItemPrompt(
    val id: String, val code: String, val sourceLabel: String, val group: String, val title: String,
    val tag: String, val difficultyAnchor: Double, val difficultyContext: String,
    val substeps: List<String>, val doneCriteria: String, val externalNote: String = "",
    @Transient val ambiguousTag: Boolean = false, @Transient val ambiguousCode: Boolean = false,
    val version: Long = 0, @Transient val archived: Boolean = false,
    val estimatedMinutes: Int = 60, @Transient val focusedSeconds: Long = 0
)

@Serializable
data class WeeklyPlanSummaryInput(
    val sourceLabel: String, val weekTheme: String, val weeklyContext: String, val items: List<PlanProgress>
)

@Serializable
data class PlanProgress(val code: String, val title: String, val minutes: Long, val estimatedMinutes: Int)
