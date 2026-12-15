package mct.gui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import mct.LoggerLevel
import mct.gui.model.*
import mct.gui.platform.createGuiBackend
import mct.gui.service.BackendEvent
import mct.gui.services.GuiBackend
import mct.gui.state.*

/** Composition root: wires the state holders, owns their coroutine scope, and holds panel states; behavior lives in the holders. */
class AppViewModel {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var disposed = false

    val snackbarHostState = SnackbarHostState()

    val logs = LogConsoleState()
    val reasoning = ReasoningState()

    val backend: GuiBackend = createGuiBackend(::onEvent)

    val translation = TranslationController(backend, logs, snackbarHostState, scope)
    val operations = OperationRunner(scope, logs, snackbarHostState)
    val settings = SettingsController(logs, translation)
    val project = ProjectController(backend, scope, operations, snackbarHostState)
    val mapTool = MapToolController(backend, operations)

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
        scope.launch(Dispatchers.Default) { logs.collect() }
        scope.launch { reasoning.collect() }
    }

    /** Backend events arrive from IO workers; the holders hop back onto the UI dispatcher themselves. */
    private fun onEvent(event: BackendEvent) {
        if (disposed) return
        when (event) {
            is BackendEvent.Progress -> translation.onProgress(event.value)
            is BackendEvent.Tokens -> translation.onTokenConsume(event.count)
            is BackendEvent.Reasoning -> reasoning.accept(
                ReasoningUpdate(event.content, event.id, event.terminated),
            )
            is BackendEvent.Log -> logs.add(
                LogEntry(
                    LoggerLevel.entries.getOrNull(event.level),
                    event.message,
                ),
            )
        }
    }

    /** Must be called by the owning composable's `DisposableEffect` cleanup. */
    fun dispose() {
        disposed = true
        translation.close()
        backend.close()
        // Android has no window-close hook, so a setting inside the auto-save debounce is flushed on a NonCancellable scope cancel cannot reach.
        CoroutineScope(Dispatchers.Main.immediate + NonCancellable).launch { settings.flush() }
        scope.cancel()
    }
}
