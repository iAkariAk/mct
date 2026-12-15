package mct.gui.services

import kotlinx.serialization.Serializable
import mct.Logger
import mct.LoggerLevel
import mct.gui.model.ApiTranslateState
import mct.gui.model.LogEntry
import mct.gui.model.ProjectHistory
import mct.gui.model.TranslationEngine
import mct.gui.util.setting

@Serializable
data class ApiSettings(
    val apiUrl: String = "",
    val model: String = "gpt-4o",
    val apiToken: String = "",
    val useStreamApi: Boolean = false,
    val tokenThreshold: Int = 20 shl 10,
    val temperature: Double? = null,
    val concurrency: Int = 1,
    val concurrentByKind: Boolean = false,
    val prettyOutput: Boolean = false,
    val engine: TranslationEngine = TranslationEngine.Ai,
    val api: ApiTranslateState = ApiTranslateState(),
)

val apiSetting = setting<ApiSettings>("api-settings", ::ApiSettings)

@Serializable
data class ThemeSettings(
    val seedColorArgb: Int = 0,
    val isDynamicThemeEnabled: Boolean = false,
    val isRainbowTheme: Boolean = false,
)

val themeSetting = setting<ThemeSettings>("theme-settings", ::ThemeSettings)

/** Newest first. */
val projectHistorySetting = setting<ProjectHistory>("projects", ::ProjectHistory)

class GuiLogger(
    private val onLog: (LogEntry) -> Unit,
) : Logger(LoggerLevel.Verbose) {
    override fun log(level: LoggerLevel, message: String) {
        onLog(LogEntry(level, message))
    }
}
