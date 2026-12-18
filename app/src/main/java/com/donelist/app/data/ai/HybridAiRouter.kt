package com.donelist.app.data.ai

import com.donelist.app.data.local.prefs.UserPreferences
import com.donelist.app.domain.model.AiMode
import kotlinx.coroutines.*

class HybridAiRouter(
    private val preferences: suspend () -> UserPreferences,
    private val online: AiEngine = DeepSeekAiClient(preferences),
    private val offline: AiEngine = OfflineAiEngine
) : AiEngine {
    suspend fun onlineEnabled() = preferences().run {
        aiMode == AiMode.ONLINE_WITH_FALLBACK && aiApiKey.isNotBlank()
    }

    private suspend fun <T> route(block: suspend AiEngine.() -> T): T {
        if (onlineEnabled()) {
            try {
                return online.block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
            }
        }
        return offline.block()
    }

    override suspend fun evaluateTask(input: TaskInput) = route { evaluateTask(input) }
    override suspend fun generateDailySummary(context: SummaryContext) = route { generateDailySummary(context) }
    override suspend fun testConnection() = online.testConnection()
}
