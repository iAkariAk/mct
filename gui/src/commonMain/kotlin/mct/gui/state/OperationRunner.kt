package mct.gui.state

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import mct.LoggerLevel
import mct.gui.model.LogEntry

/** Runs one background operation at a time; a newer [launch] cancels the previous one and ignores its completion. */
class OperationRunner(
    private val scope: CoroutineScope,
    private val logs: LogConsoleState,
    private val snackbar: SnackbarHostState,
) {
    var isRunning by mutableStateOf(false)
        private set

    /** [isRunning] is shared, so a later unrelated run must not leave the panel showing "翻译进度 100% · 完成". */
    var isTranslating by mutableStateOf(false)
        private set

    private var job: Job? = null
    private var generation = 0L

    fun launch(isTranslation: Boolean = false, block: suspend CoroutineScope.() -> Unit) {
        val token = ++generation
        job?.cancel()
        logs.clear()
        isRunning = true
        isTranslating = isTranslation
        job = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                logs.add(LogEntry(null, "操作已被用户取消"))
                throw e
            } catch (e: Exception) {
                logs.add(LogEntry(LoggerLevel.Error, e.stackTraceToString()))
                scope.launch { snackbar.showSnackbar(e.message ?: "未知错误") }
            } finally {
                if (generation == token) {
                    isRunning = false
                    isTranslating = false
                    job = null
                }
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }
}
