package com.donelist.app.domain.engine

object ActionScoreConfig {
    const val SCORE_RULES_VERSION = 2
    const val FOCUS_EXTRACT_CAP = 48.0
    const val TASK_UNIT_WEIGHT = 20.0
    const val DIFFICULTY_MIN = 0.6
    const val DIFFICULTY_MAX = 2.0

    // 量化型/时长型饱和曲线：r=1 时精确等于 1.0，上限 1.65
    const val QUANT_CAP = 1.65
    const val MIN_REFERENCE = 0.01
    val QUANT_DECAY_K = kotlin.math.ln(1.65 / 0.65) // ≈ 0.9315582
    const val DEFAULT_DURATION_REF_MINUTES = 60.0

    // 阶段推进型四档系数
    const val MILESTONE_EXPLORE = 0.45
    const val MILESTONE_HALFWAY = 0.80
    const val MILESTONE_KEY_NODE = 1.15
    const val MILESTONE_BREAKTHROUGH = 1.50

    // 专注效率与基础投入（全按秒数与浮点运算）
    const val MIN_VALID_FOCUS_SECONDS = 60
    const val PAUSE_PENALTY = 0.03
    const val RESET_PENALTY = 0.05
    const val STABILITY_MIN = 0.80
    const val COMPLETION_WEIGHT = 0.25
    const val HIGH_FLOW = 1.15
    const val DISTRACTED = 0.85
    const val EFFICIENCY_MIN = 0.65
    const val EFFICIENCY_MAX = 1.35
    const val DAILY_EFFICIENCY_MIN = 0.70
    const val DAILY_EFFICIENCY_MAX = 1.35
    const val FOCUS_BASE_CAP = 30.0
    const val FOCUS_BASE_TAU_SECONDS = 7200.0 // 120 分钟

    // 当日总行动力有界饱和映射 (0..100)
    const val DAILY_SCORE_MAX = 100.0
    const val DAILY_SCORE_TAU = 85.0
}
