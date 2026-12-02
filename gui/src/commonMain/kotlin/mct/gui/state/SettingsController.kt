package mct.gui.state

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import mct.LoggerLevel
import mct.gui.model.GuiSettings
import mct.gui.model.LogEntry
import mct.gui.platform.ioDispatcher
import mct.gui.services.ApiSettings
import mct.gui.services.ThemeSettings
import mct.gui.services.apiSetting
import mct.gui.services.themeSetting
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private val AUTO_SAVE_DEBOUNCE = 3.seconds

/** Owns persisted UI settings under `~/.mct/`: the disk IO, deduplication against the last write, and debouncing. */
class SettingsController(
    private val logs: LogConsoleState,
    private val translation: TranslationController,
) {
    private var lastSaved: ApiSettings? = null
    private var lastSavedTheme: ThemeSettings? = null

    /** [derivedStateOf] caches the value, so unrelated edits recompute it without invalidating observers and the debounce keeps counting. */
    private val apiSnapshot = derivedStateOf { snapshot() }
    private val themeSnapshot = derivedStateOf { themeSnapshotOf() }

    fun snapshot() = ApiSettings(
        apiUrl = translation.state.apiUrl,
        model = translation.state.model,
        apiToken = translation.state.apiToken,
        useStreamApi = GuiSettings.useStreamApi,
        tokenThreshold = GuiSettings.tokenThreshold,
        temperature = GuiSettings.temperature,
        concurrency = GuiSettings.concurrency,
        concurrentByKind = GuiSettings.concurrentByKind,
        prettyOutput = GuiSettings.prettyOutput,
        engine = translation.state.engine,
        api = translation.state.api,
    )

    private fun themeSnapshotOf() = ThemeSettings(
        seedColorArgb = GuiSettings.seedColorArgb,
        isDynamicThemeEnabled = GuiSettings.isDynamicThemeEnabled,
        isRainbowTheme = GuiSettings.isRainbowTheme,
    )

    suspend fun load() = withContext(ioDispatcher) {
        val saved = apiSetting.loadOrNull()
        if (saved == null && apiSetting.exists()) {
            logs.add(LogEntry(LoggerLevel.Warning, "无法读取 ${apiSetting.path}，已使用默认 API 设置"))
        }
        val theme = themeSetting.loadOrNull()
        if (theme == null && themeSetting.exists()) {
            logs.add(LogEntry(LoggerLevel.Warning, "无法读取 ${themeSetting.path}，已使用默认主题设置"))
        }
        val api = saved ?: ApiSettings()
        val themeSettings = theme ?: ThemeSettings()
        withContext(Dispatchers.Main) {
            translation.state = translation.state.copy(
                apiUrl = api.apiUrl,
                model = api.model,
                apiToken = api.apiToken,
                engine = api.engine,
                api = api.api,
            )
            GuiSettings.temperature = api.temperature
            GuiSettings.useStreamApi = api.useStreamApi
            GuiSettings.tokenThreshold = api.tokenThreshold
            GuiSettings.concurrency = api.concurrency
            GuiSettings.concurrentByKind = api.concurrentByKind
            GuiSettings.prettyOutput = api.prettyOutput
            GuiSettings.seedColorArgb = themeSettings.seedColorArgb
            GuiSettings.isDynamicThemeEnabled = themeSettings.isDynamicThemeEnabled
            GuiSettings.isRainbowTheme = themeSettings.isRainbowTheme
            lastSaved = snapshot()
            lastSavedTheme = themeSnapshotOf()
            // Only after a real read: on a first run or a failed read the values are defaults, so saying "loaded" would mislead.
            if (saved != null && (api.apiUrl.isNotBlank() || api.apiToken.isNotBlank())) {
                logs.add(LogEntry(null, "已加载 API 设置 (${apiSetting.path})"))
            }
        }
    }

    /** The first snapshot is skipped so startup writes nothing; [debounce] is a test seam. */
    @OptIn(FlowPreview::class)
    suspend fun autoSave(debounce: Duration = AUTO_SAVE_DEBOUNCE) {
        snapshotFlow { apiSnapshot.value to themeSnapshot.value }
            .drop(1)
            .distinctUntilChanged()
            .debounce(debounce)
            .collect {
                // Read the payload at write time: a debounced value can predate an edit, and writing it after [flush] would undo that edit.
                val api = snapshot()
                val theme = themeSnapshotOf()
                if (!save(api)) {
                    logs.add(LogEntry(LoggerLevel.Warning, "自动保存 API 设置失败: ${apiSetting.path}"))
                }
                if (!saveTheme(theme)) {
                    logs.add(LogEntry(LoggerLevel.Warning, "自动保存主题设置失败: ${themeSetting.path}"))
                }
            }
    }

    /** Called on close: an edit made inside the debounce window would otherwise never reach disk. */
    suspend fun flush() {
        save(snapshot())
        saveTheme(themeSnapshotOf())
    }

    /** Serialises the api/theme writes, so a stale snapshot cannot land after a newer one. */
    private val writeLock = Mutex()

    private suspend fun save(settings: ApiSettings): Boolean = writeLock.withLock {
        if (settings == lastSaved) return@withLock true
        val saved = withContext(ioDispatcher) { apiSetting.save(settings) }
        if (saved) lastSaved = settings
        saved
    }

    private suspend fun saveTheme(settings: ThemeSettings): Boolean = writeLock.withLock {
        if (settings == lastSavedTheme) return@withLock true
        val saved = withContext(ioDispatcher) { themeSetting.save(settings) }
        if (saved) lastSavedTheme = settings
        saved
    }
}
