package mct.gui.state

import androidx.compose.runtime.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mct.Env
import mct.cli.cmd.project.*
import mct.gui.model.ProjectPatternPaths
import mct.gui.model.ProjectPatternSlot
import mct.gui.services.writeProjectConfig

/** One [State] per field over a whole-config snapshot, since [ProjectConfig] is unstable and one keystroke must not invalidate the page. */
class ProjectConfigEditor(
    private val env: Env,
    /** Project root, i.e. the directory holding `mct.toml`. */
    val directory: String,
) {
    private var config by mutableStateOf(ProjectConfig(name = ""))

    /** False until the file has been read; the page shows a placeholder rather than stale fields. */
    var isLoaded by mutableStateOf(false)
        private set

    var loadError by mutableStateOf<String?>(null)
        private set

    var isDirty by mutableStateOf(false)
        private set

    var isSaving by mutableStateOf(false)
        private set

    /** Serialises saves so two of them cannot write `mct.toml` at once. */
    private val saveLock = Mutex()

    /** The API value dropped from the snapshot while the engine is AI, so switching back restores what the user typed. */
    private var lastApiEngine: TranslationEngine.Api? = null

    private fun <T> field(get: (ProjectConfig) -> T): State<T> = derivedStateOf { get(config) }

    val name = field { it.name }
    val version = field { it.version }
    val description = field { it.description }

    /** `data_version`, written by `project init`; `null` means the CLI treats the version as unknown. */
    val dataVersion = field { it.dataVersion }

    val mappings = field { it.mappings }
    val mtlx = field { it.mtlx }
    val terms = field { it.terms }
    val prettyJson = field { it.prettyJson }

    val patternSlots: List<ProjectPatternSlotEditor> = ProjectPatternSlot.entries.map { slot ->
        ProjectPatternSlotEditor(
            slot = slot,
            value = field { it.patterns.toPaths(slot) },
            write = { paths -> update { it.copy(patterns = it.patterns.withPaths(slot, paths)) } },
        )
    }

    val mapInfo = field { it.mapInfo }

    val aiApiUrl = field { it.ai.apiUrl }
    val aiToken = field { it.ai.token }
    val aiModel = field { it.ai.model }
    val aiUseStreamApi = field { it.ai.useStreamApi }
    val aiTokenThreshold = field { it.ai.tokenThreshold }
    val aiLiteratureStyle = field { it.ai.literatureStyle }
    val aiTargetLanguage = field { it.ai.targetLanguage }
    val aiExtraPrompts = field { it.ai.extraPrompts }
    val aiTemperature = field { it.ai.temperature }
    val aiHandleGradient = field { it.ai.handleGradientAggressively }
    val aiHttpLogging = field { it.ai.enableHttpLogging }
    val aiThinkingOutput = field { it.ai.enableThinkingOutput }
    val aiStaticChecking = field { it.ai.staticChecking }

    val engineKind = field { ProjectEngineKind.of(it.translation.engine) }
    val apiUrl = field {
        (it.translation.engine as? TranslationEngine.Api.MTranServer)?.apiUrl
            ?: TranslationEngine.Api.MTranServer.Default.apiUrl
    }
    val apiToken = field { (it.translation.engine as? TranslationEngine.Api.MTranServer)?.token }
    val apiMaxRetry = field {
        (it.translation.engine as? TranslationEngine.Api)?.config?.maxRetry
            ?: TranslationEngine.Api.ApiConfig.Default.maxRetry
    }
    val apiSource = field { (it.translation.engine as? TranslationEngine.Api)?.config?.source }
    val apiTarget = field {
        (it.translation.engine as? TranslationEngine.Api)?.config?.target
            ?: TranslationEngine.Api.ApiConfig.Default.target
    }
    val concurrency = field { it.translation.concurrency }
    val concurrentByKind = field { it.translation.concurrentByKind }

    val patchName = field { it.patch.name }
    val patchKind = field { it.patch.kind }

    fun update(transform: (ProjectConfig) -> ProjectConfig) {
        config = transform(config)
        isDirty = true
    }

    fun updateAi(transform: (AIConfig) -> AIConfig) = update { it.copy(ai = transform(it.ai)) }

    fun updateTranslation(transform: (TranslationConfig) -> TranslationConfig) =
        update { it.copy(translation = transform(it.translation)) }

    fun updatePatch(transform: (PatchConfig) -> PatchConfig) = update { it.copy(patch = transform(it.patch)) }

    /** Keeps the entered API settings across a switch to AI and back. */
    fun selectEngineKind(kind: ProjectEngineKind) = updateTranslation {
        val engine = when (kind) {
            ProjectEngineKind.Ai -> {
                (it.engine as? TranslationEngine.Api)?.let { api -> lastApiEngine = api }
                TranslationEngine.AI
            }

            ProjectEngineKind.Api -> it.engine as? TranslationEngine.Api
                ?: lastApiEngine
                ?: TranslationEngine.Api.MTranServer.Default
        }
        it.copy(engine = engine)
    }

    /** API settings of the current `translation.engine`; a no-op while the engine is AI. */
    private fun updateApi(transform: (TranslationEngine.Api) -> TranslationEngine.Api) = updateTranslation {
        val api = it.engine as? TranslationEngine.Api ?: return@updateTranslation it
        val updated = transform(api)
        lastApiEngine = updated
        it.copy(engine = updated)
    }

    fun setApiUrl(value: String) = updateApi { it.withUrl(value) }
    fun setApiToken(value: String?) = updateApi { it.withToken(value) }
    fun updateApiConfig(transform: (TranslationEngine.Api.ApiConfig) -> TranslationEngine.Api.ApiConfig) =
        updateApi { it.withConfig(transform(it.config)) }

    fun applyLoaded(loaded: ProjectConfig) {
        config = loaded
        lastApiEngine = loaded.translation.engine as? TranslationEngine.Api
        loadError = null
        isLoaded = true
        isDirty = false
    }

    fun failLoad(message: String) {
        isLoaded = false
        loadError = message
    }

    suspend fun save(): Result<Unit> = saveLock.withLock {
        val snapshot = config
        isSaving = true
        runCatching { context(env) { writeProjectConfig(directory, snapshot) } }
            .onSuccess { if (config == snapshot) isDirty = false }
            .also { isSaving = false }
    }
}

class ProjectPatternSlotEditor internal constructor(
    val slot: ProjectPatternSlot,
    private val value: State<ProjectPatternPaths>,
    private val write: (ProjectPatternPaths) -> Unit,
) {
    val paths: State<List<String>> = derivedStateOf { value.value.paths }

    val hasBuiltin: State<Boolean> = derivedStateOf { value.value.hasBuiltin }

    fun addPath(path: String) {
        val current = value.value.paths
        if (path.isBlank() || path in current) return
        write(value.value.copy(paths = current + path))
    }

    fun removePath(path: String) = write(value.value.copy(paths = value.value.paths - path))

    fun setHasBuiltin(enabled: Boolean) = write(value.value.copy(hasBuiltin = enabled))

    fun replacePaths(paths: List<String>) = write(value.value.copy(paths = paths))
}

enum class ProjectEngineKind(val label: String) {
    Ai("AI"),
    Api("API（MTranServer）");

    companion object {
        fun of(engine: TranslationEngine): ProjectEngineKind = when (engine) {
            TranslationEngine.AI -> Ai
            is TranslationEngine.Api -> Api
        }
    }
}

// The CLI stores pattern categories in three shapes; these map them onto one.
private fun PatternsConfig.toPaths(slot: ProjectPatternSlot): ProjectPatternPaths = when (slot) {
    ProjectPatternSlot.Nbt -> nbt.toPaths()
    ProjectPatternSlot.McJson -> mcjson.toPaths()
    ProjectPatternSlot.Command -> command.toPaths()
    ProjectPatternSlot.CommandData -> commandData.toPaths()
    ProjectPatternSlot.CommandComponent -> commandComponent.toPaths()
    ProjectPatternSlot.CommandRegex -> ProjectPatternPaths(commandRegex.toList(), hasBuiltin = false)
    ProjectPatternSlot.Cext -> ProjectPatternPaths(cext, hasBuiltin = false)
}

private fun PatternsConfig.withPaths(slot: ProjectPatternSlot, paths: ProjectPatternPaths): PatternsConfig =
    when (slot) {
        ProjectPatternSlot.Nbt -> copy(nbt = paths.toPatternWithBuiltin())
        ProjectPatternSlot.McJson -> copy(mcjson = paths.toPatternWithBuiltin())
        ProjectPatternSlot.Command -> copy(command = paths.toPatternWithBuiltin())
        ProjectPatternSlot.CommandData -> copy(commandData = paths.toPatternWithBuiltin())
        ProjectPatternSlot.CommandComponent -> copy(commandComponent = paths.toPatternWithBuiltin())
        ProjectPatternSlot.CommandRegex -> copy(commandRegex = paths.paths.toSet())
        ProjectPatternSlot.Cext -> copy(cext = paths.paths)
    }

private fun PatternWithBuiltin<Set<String>>.toPaths() = ProjectPatternPaths(patterns.toList(), hasBuiltin)

private fun ProjectPatternPaths.toPatternWithBuiltin() = PatternWithBuiltin(paths.toSet(), hasBuiltin)

private fun TranslationEngine.Api.withUrl(url: String): TranslationEngine.Api = when (this) {
    is TranslationEngine.Api.MTranServer -> copy(apiUrl = url)
}

private fun TranslationEngine.Api.withToken(token: String?): TranslationEngine.Api = when (this) {
    is TranslationEngine.Api.MTranServer -> copy(token = token)
}

private fun TranslationEngine.Api.withConfig(
    config: TranslationEngine.Api.ApiConfig,
): TranslationEngine.Api = when (this) {
    is TranslationEngine.Api.MTranServer -> copy(config = config)
}
