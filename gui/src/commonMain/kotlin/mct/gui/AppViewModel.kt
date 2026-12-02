package mct.gui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import mct.Env
import mct.Notifier
import mct.cli.NotifierHooks
import mct.extra.ai.AiSign
import mct.extra.ai.translator.TranslateSign
import mct.gui.model.*
import mct.gui.platform.platformFileSystem
import mct.gui.services.ClientManager
import mct.gui.services.GuiLogger
import mct.gui.state.*
import mct.on

/** Composition root: wires the state holders, owns their coroutine scope, and holds panel states; behaviour lives in the holders. */
class AppViewModel(clientManager: ClientManager) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var disposed = false

    val snackbarHostState = SnackbarHostState()

    val logs = LogConsoleState()
    val reasoning = ReasoningState()

    private val notifier = Notifier {
        on<TranslateSign> { onTranslateSign(it) }
        on<AiSign> { onAiSign(it) }
    }
    val env = Env(fs = platformFileSystem, logger = GuiLogger(logs::add), notifier = notifier)

    val translation = TranslationController(clientManager, env, logs, snackbarHostState, scope)
    val operations = OperationRunner(scope, logs, snackbarHostState)
    val settings = SettingsController(logs, translation)
    val project = ProjectController(env, scope, operations, snackbarHostState)
    val mapTool = MapToolController(env, operations)

    /** Extraction is the pipeline's first step, so it is what the app opens on. */
    var selectedTab by mutableStateOf(Tab.Extract)

    /** Chrome state: the settings sheet floats above the shell, so the shell cannot own it. */
    var settingsVisible by mutableStateOf(false)

    /** Whether the user wants the log console; the shell still hides it if the window is too short. */
    var consoleVisible by mutableStateOf(true)
    var extractState by mutableStateOf(ExtractState())
    var termExtractState by mutableStateOf(TermExtractState())
    var backfillState by mutableStateOf(BackfillState())
    var patchState by mutableStateOf(PatchState())
    var toolboxState by mutableStateOf(ToolboxState())

    init {
        // In-process CLI runs publish via NotifierHooks, separate from this VM's Notifier; subscribe so their signs reach the GUI.
        NotifierHooks.onTranslateSign(::onTranslateSign)
        NotifierHooks.onAiSign(::onAiSign)
        scope.launch(Dispatchers.Default) { logs.collect() }
        scope.launch { reasoning.collect() }
    }

    /** Sign callbacks arrive from IO workers; the holders hop back onto the UI dispatcher themselves. */
    private fun onTranslateSign(sign: TranslateSign) {
        if (disposed) return
        when (sign) {
            is TranslateSign.Progress -> translation.onProgress(sign)
        }
    }

    private fun onAiSign(sign: AiSign) {
        if (disposed) return
        when (sign) {
            is AiSign.ConsumeToken -> translation.onTokenConsume(sign.count)
            is AiSign.Reasoning -> reasoning.accept(sign)
        }
    }

    /** Must be called by the owning composable's `DisposableEffect` cleanup. */
    fun dispose() {
        disposed = true
        translation.close()
        // Android has no window-close hook, so a setting inside the auto-save debounce is flushed on a NonCancellable scope cancel cannot reach.
        CoroutineScope(Dispatchers.Main.immediate + NonCancellable).launch { settings.flush() }
        scope.cancel()
    }
}
