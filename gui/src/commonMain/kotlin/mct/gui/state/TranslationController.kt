package mct.gui.state

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import mct.gui.model.LogEntry
import mct.gui.model.TranslateState
import mct.gui.service.AiSettings
import mct.gui.services.GuiBackend
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** Translate-panel state plus the AI client lifecycle, which now belongs to the backend (in-process or Worker). */
@OptIn(ExperimentalAtomicApi::class)
class TranslationController(
    private val backend: GuiBackend,
    private val logs: LogConsoleState,
    private val snackbar: SnackbarHostState,
    private val scope: CoroutineScope,
) {
    var state by mutableStateOf(TranslateState())

    var progress by mutableFloatStateOf(0f)
    var status by mutableStateOf("")
    var lastTokenConsume by mutableIntStateOf(0)
    var totalTokenConsume by mutableLongStateOf(0)

    private val disposed = AtomicBoolean(false)

    /** Credentials whose probe succeeded; a repeated setup with the same pair is a no-op. */
    private var lastProbedCredentials: Pair<String, String>? = null

    private var optimizeJob: Job? = null

    fun onProgress(value: Float) = scope.launch {
        progress = value
        status = if (value >= 1f) "完成" else "翻译中..."
    }

    fun onTokenConsume(count: Int) = scope.launch {
        lastTokenConsume = count
        totalTokenConsume += count
    }

    fun resetProgress() {
        progress = 0f
        status = ""
    }

    private fun aiSettings() = AiSettings(
        apiUrl = state.apiUrl.ifBlank { null },
        token = state.apiToken,
        model = state.model,
        useStreamApi = mct.gui.model.GuiSettings.useStreamApi,
        temperature = mct.gui.model.GuiSettings.temperature,
        tokenThreshold = mct.gui.model.GuiSettings.tokenThreshold,
        concurrency = mct.gui.model.GuiSettings.concurrency,
        prettyOutput = mct.gui.model.GuiSettings.prettyOutput,
    )

    suspend fun setupApiClient() {
        val url = state.apiUrl.ifBlank { null }
        val token = state.apiToken
        if (token.isBlank()) {
            backend.closeAi()
            lastProbedCredentials = null
            state = state.copy(availableModels = emptyList(), isModelsLoading = false)
            return
        }

        if (lastProbedCredentials == (url.orEmpty() to token)) {
            setupChatCompletion()
            return
        }

        state = state.copy(isModelsLoading = true)
        try {
            val probed = backend.probeAi(aiSettings())
            currentCoroutineContext().ensureActive()
            if (disposed.load() || state.apiUrl.ifBlank { null } != url || state.apiToken != token) return
            state = state.copy(availableModels = probed.models, isModelsLoading = false)
            probed.error?.let { logs.add(LogEntry(mct.LoggerLevel.Warning, it)) }
            lastProbedCredentials = url.orEmpty() to token
            setupChatCompletion()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (state.apiUrl.ifBlank { null } == url && state.apiToken == token) {
                state = state.copy(availableModels = emptyList(), isModelsLoading = false)
                logs.add(LogEntry(mct.LoggerLevel.Error, "API 连接失败: ${e.message}"))
            }
            lastProbedCredentials = null
        }
    }

    suspend fun setupChatCompletion() {
        if (state.apiToken.isBlank() || state.model.isBlank()) return
        val models = state.availableModels
        if (models.isNotEmpty() && state.model !in models) return
        runCatching { backend.configureAi(aiSettings()) }
            .onFailure { logs.add(LogEntry(mct.LoggerLevel.Warning, "切换模型失败: ${it.message}")) }
    }

    /** Launched on [scope], not a composition scope, so leaving the tab cannot cancel a paid request. */
    fun optimizeLiteratureStyle() {
        if (optimizeJob?.isActive == true) return
        if (state.apiToken.isBlank()) {
            logs.add(LogEntry(mct.LoggerLevel.Error, "请先在 API 设置中连接"))
            return
        }
        val current = state.literatureStyle
        state = state.copy(isOptimizing = true)
        optimizeJob = scope.launch {
            try {
                val improved = runCatching { backend.optimizePrompt(mct.gui.service.OptimizePromptRequest(current, aiSettings())) }
                    .onFailure {
                        logs.add(LogEntry(mct.LoggerLevel.Error, "优化失败: ${it.message}"))
                        snackbar.showSnackbar("优化失败: ${it.message}")
                    }
                    .getOrNull()
                if (improved != null) state = state.copy(literatureStyle = improved)
            } finally {
                state = state.copy(isOptimizing = false)
            }
        }
    }

    fun close() {
        disposed.store(true)
        scope.launch { runCatching { backend.closeAi() } }
    }
}
