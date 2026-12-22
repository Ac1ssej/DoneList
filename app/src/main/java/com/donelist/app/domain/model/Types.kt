package com.donelist.app.domain.model

import kotlinx.serialization.Serializable

@Serializable enum class RecordMode { QUANTIFIABLE, MILESTONE, DURATION }
@Serializable enum class MilestoneLevel { EXPLORE, HALFWAY, KEY_NODE, BREAKTHROUGH }
@Serializable enum class DifficultySource { AI_ONLINE, AI_OFFLINE, HABIT_DEFAULT, USER_MANUAL }
@Serializable enum class FocusMode { COUNTDOWN, STOPWATCH }
@Serializable enum class FocusSource { TIMER, MANUAL }
@Serializable enum class ExtractionStatus { NONE, PENDING, DONE, FAILED }
@Serializable enum class ColorPalette { EMERALD, OCEAN, TERRACOTTA, WISTERIA, GRAPHITE }
@Serializable enum class FlowState { HIGH_FLOW, STEADY, DISTRACTED }
@Serializable enum class SummarySource { AI_ONLINE, AI_OFFLINE, USER_EDITED, EMPTY }
@Serializable enum class ThemeMode { SYSTEM, LIGHT, DARK }
@Serializable enum class AiMode { ONLINE_WITH_FALLBACK, OFFLINE_ONLY }
@Serializable enum class PlanPriority { MUST, NORMAL, OPTIONAL }
@Serializable enum class EnergyLevel { HIGH, MEDIUM, LOW }
@Serializable enum class PlanItemStatus { PENDING, DONE }

@Serializable enum class AllocationSource { WEIGHTED, AI, CHECKPOINT, MANUAL }
