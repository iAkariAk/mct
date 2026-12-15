package mct.gui.state

import androidx.compose.runtime.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mct.cli.cmd.project.*
import mct.gui.model.ProjectPatternPaths
import mct.gui.model.ProjectPatternSlot
import mct.gui.model.TranslationApiKind
import mct.gui.service.ProjectConfigWriteRequest
import mct.gui.services.GuiBackend
import mct.cli.cmd.project.TranslationEngine as ProjectTranslationEngineConfig

/** One [State] per field over a whole-config snapshot, since [ProjectConfig] is unstable and one keystroke must not invalidate the page. */
class ProjectConfigEditor(
    private val backend: GuiBackend,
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
    private var lastApiEngine: ProjectTranslationEngineConfig.Api? = null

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
    val apiKind = field {
        TranslationApiKind.of(
            it.translation.engine as? ProjectTranslationEngineConfig.Api
                ?: lastApiEngine
                ?: ProjectTranslationEngineConfig.Api.MTranServer.Default
        )
    }
    val apiUrl = field {
        (it.translation.engine as? ProjectTranslationEngineConfig.Api)?.apiUrlOrNull()
            ?: ProjectTranslationEngineConfig.Api.MTranServer.Default.apiUrl
    }
    val apiToken = field { (it.translation.engine as? ProjectTranslationEngineConfig.Api)?.primaryTokenOrNull() }
    val apiAppId = field { (it.translation.engine as? ProjectTranslationEngineConfig.Api)?.appIdOrNull() }
    val apiRegion = field { (it.translation.engine as? ProjectTranslationEngineConfig.Api)?.regionOrNull() }
    val apiMaxRetry = field {
        (it.translation.engine as? ProjectTranslationEngineConfig.Api)?.config?.maxRetry
            ?: ProjectTranslationEngineConfig.Api.ApiConfig.Default.maxRetry
    }
    val apiSource = field { (it.translation.engine as? ProjectTranslationEngineConfig.Api)?.config?.source }
    val apiTarget = field {
        (it.translation.engine as? ProjectTranslationEngineConfig.Api)?.config?.target
            ?: ProjectTranslationEngineConfig.Api.ApiConfig.Default.target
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
                (it.engine as? ProjectTranslationEngineConfig.Api)?.let { api -> lastApiEngine = api }
                ProjectTranslationEngineConfig.AI
            }

            ProjectEngineKind.Api -> it.engine as? ProjectTranslationEngineConfig.Api
                ?: lastApiEngine
                ?: ProjectTranslationEngineConfig.Api.MTranServer.Default
        }
        it.copy(engine = engine)
    }

    /** API settings of the current `translation.engine`; a no-op while the engine is AI. */
    private fun updateApi(transform: (ProjectTranslationEngineConfig.Api) -> ProjectTranslationEngineConfig.Api) = updateTranslation {
        val api = it.engine as? ProjectTranslationEngineConfig.Api ?: return@updateTranslation it
        val updated = transform(api)
        lastApiEngine = updated
        it.copy(engine = updated)
    }

    fun setApiUrl(value: String) = updateApi { it.withUrl(value) }
    fun setApiToken(value: String?) = updateApi { it.withToken(value) }
    fun setApiAppId(value: String?) = updateApi { it.withAppId(value) }
    fun setApiRegion(value: String?) = updateApi { it.withRegion(value) }

    fun selectApiEngineKind(kind: TranslationApiKind) = updateApi { api ->
        if (TranslationApiKind.of(api) == kind) return@updateApi api
        val config = api.config
        when (kind) {
            TranslationApiKind.MTranServer -> ProjectTranslationEngineConfig.Api.MTranServer(config = config)
            TranslationApiKind.Google -> ProjectTranslationEngineConfig.Api.Google(config = config)
            TranslationApiKind.AjaxGoogle -> ProjectTranslationEngineConfig.Api.AjaxGoogle(config = config)
            TranslationApiKind.Microsoft -> ProjectTranslationEngineConfig.Api.Microsoft(config = config)
            TranslationApiKind.Azure -> ProjectTranslationEngineConfig.Api.Azure(config = config)
            TranslationApiKind.DeepL -> ProjectTranslationEngineConfig.Api.Deepl(config = config)
            TranslationApiKind.Youdao -> ProjectTranslationEngineConfig.Api.Youdao(config = config)
            TranslationApiKind.Baidu -> ProjectTranslationEngineConfig.Api.Baidu(config = config)
            TranslationApiKind.Alibaba -> ProjectTranslationEngineConfig.Api.Alibaba(config = config)
        }
    }

    fun updateApiConfig(transform: (ProjectTranslationEngineConfig.Api.ApiConfig) -> ProjectTranslationEngineConfig.Api.ApiConfig) =
        updateApi { it.withConfig(transform(it.config)) }

    fun applyLoaded(loaded: ProjectConfig) {
        config = loaded
        lastApiEngine = loaded.translation.engine as? ProjectTranslationEngineConfig.Api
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
        runCatching { backend.writeProjectConfig(ProjectConfigWriteRequest(directory, snapshot)) }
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
    Api("API");

    companion object {
        fun of(engine: ProjectTranslationEngineConfig): ProjectEngineKind = when (engine) {
            ProjectTranslationEngineConfig.AI -> Ai
            is ProjectTranslationEngineConfig.Api -> Api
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

private fun ProjectTranslationEngineConfig.Api.withUrl(url: String): ProjectTranslationEngineConfig.Api = when (this) {
    is ProjectTranslationEngineConfig.Api.MTranServer -> copy(apiUrl = url)
    is ProjectTranslationEngineConfig.Api.Google -> copy(apiUrl = url)
    is ProjectTranslationEngineConfig.Api.AjaxGoogle -> copy(apiUrl = url)
    is ProjectTranslationEngineConfig.Api.Azure -> copy(apiUrl = url)
    is ProjectTranslationEngineConfig.Api.Youdao -> copy(apiUrl = url)
    is ProjectTranslationEngineConfig.Api.Baidu -> copy(apiUrl = url)
    is ProjectTranslationEngineConfig.Api.Microsoft,
    is ProjectTranslationEngineConfig.Api.Deepl,
    is ProjectTranslationEngineConfig.Api.Alibaba -> this
}

private fun ProjectTranslationEngineConfig.Api.withToken(token: String?): ProjectTranslationEngineConfig.Api = when (this) {
    is ProjectTranslationEngineConfig.Api.MTranServer -> copy(token = token)
    is ProjectTranslationEngineConfig.Api.Google -> copy(apiKey = token)
    is ProjectTranslationEngineConfig.Api.Azure -> copy(subscriptionKey = token.orEmpty())
    is ProjectTranslationEngineConfig.Api.Deepl -> copy(authKey = token.orEmpty())
    is ProjectTranslationEngineConfig.Api.Youdao -> copy(appKey = token.orEmpty())
    is ProjectTranslationEngineConfig.Api.Baidu -> copy(appKey = token.orEmpty())
    is ProjectTranslationEngineConfig.Api.Alibaba -> copy(accessKeySecret = token.orEmpty())
    is ProjectTranslationEngineConfig.Api.AjaxGoogle,
    is ProjectTranslationEngineConfig.Api.Microsoft -> this
}

private fun ProjectTranslationEngineConfig.Api.apiUrlOrNull(): String? = when (this) {
    is ProjectTranslationEngineConfig.Api.MTranServer -> apiUrl
    is ProjectTranslationEngineConfig.Api.Google -> apiUrl
    is ProjectTranslationEngineConfig.Api.AjaxGoogle -> apiUrl
    is ProjectTranslationEngineConfig.Api.Azure -> apiUrl
    is ProjectTranslationEngineConfig.Api.Youdao -> apiUrl
    is ProjectTranslationEngineConfig.Api.Baidu -> apiUrl
    is ProjectTranslationEngineConfig.Api.Microsoft,
    is ProjectTranslationEngineConfig.Api.Deepl,
    is ProjectTranslationEngineConfig.Api.Alibaba -> null
}

private fun ProjectTranslationEngineConfig.Api.primaryTokenOrNull(): String? = when (this) {
    is ProjectTranslationEngineConfig.Api.MTranServer -> token
    is ProjectTranslationEngineConfig.Api.Google -> apiKey
    is ProjectTranslationEngineConfig.Api.Azure -> subscriptionKey.ifBlank { null }
    is ProjectTranslationEngineConfig.Api.Deepl -> authKey.ifBlank { null }
    is ProjectTranslationEngineConfig.Api.Youdao -> appKey.ifBlank { null }
    is ProjectTranslationEngineConfig.Api.Baidu -> appKey.ifBlank { null }
    is ProjectTranslationEngineConfig.Api.Alibaba -> accessKeySecret.ifBlank { null }
    is ProjectTranslationEngineConfig.Api.AjaxGoogle,
    is ProjectTranslationEngineConfig.Api.Microsoft -> null
}

private fun ProjectTranslationEngineConfig.Api.appIdOrNull(): String? = when (this) {
    is ProjectTranslationEngineConfig.Api.Youdao -> appId
    is ProjectTranslationEngineConfig.Api.Baidu -> appId
    is ProjectTranslationEngineConfig.Api.Alibaba -> accessKeyId
    else -> null
}

private fun ProjectTranslationEngineConfig.Api.regionOrNull(): String? = when (this) {
    is ProjectTranslationEngineConfig.Api.Azure -> region
    else -> null
}

private fun ProjectTranslationEngineConfig.Api.withAppId(id: String?): ProjectTranslationEngineConfig.Api = when (this) {
    is ProjectTranslationEngineConfig.Api.Youdao -> copy(appId = id.orEmpty())
    is ProjectTranslationEngineConfig.Api.Baidu -> copy(appId = id.orEmpty())
    is ProjectTranslationEngineConfig.Api.Alibaba -> copy(accessKeyId = id.orEmpty())
    else -> this
}

private fun ProjectTranslationEngineConfig.Api.withRegion(region: String?): ProjectTranslationEngineConfig.Api = when (this) {
    is ProjectTranslationEngineConfig.Api.Azure -> copy(region = region)
    else -> this
}

private fun TranslationApiKind.Companion.of(api: ProjectTranslationEngineConfig.Api): TranslationApiKind = when (api) {
    is ProjectTranslationEngineConfig.Api.MTranServer -> TranslationApiKind.MTranServer
    is ProjectTranslationEngineConfig.Api.Google -> TranslationApiKind.Google
    is ProjectTranslationEngineConfig.Api.AjaxGoogle -> TranslationApiKind.AjaxGoogle
    is ProjectTranslationEngineConfig.Api.Microsoft -> TranslationApiKind.Microsoft
    is ProjectTranslationEngineConfig.Api.Azure -> TranslationApiKind.Azure
    is ProjectTranslationEngineConfig.Api.Deepl -> TranslationApiKind.DeepL
    is ProjectTranslationEngineConfig.Api.Youdao -> TranslationApiKind.Youdao
    is ProjectTranslationEngineConfig.Api.Baidu -> TranslationApiKind.Baidu
    is ProjectTranslationEngineConfig.Api.Alibaba -> TranslationApiKind.Alibaba
}

private fun ProjectTranslationEngineConfig.Api.withConfig(
    config: ProjectTranslationEngineConfig.Api.ApiConfig,
): ProjectTranslationEngineConfig.Api = when (this) {
    is ProjectTranslationEngineConfig.Api.MTranServer -> copy(config = config)
    is ProjectTranslationEngineConfig.Api.Google -> copy(config = config)
    is ProjectTranslationEngineConfig.Api.AjaxGoogle -> copy(config = config)
    is ProjectTranslationEngineConfig.Api.Microsoft -> copy(config = config)
    is ProjectTranslationEngineConfig.Api.Azure -> copy(config = config)
    is ProjectTranslationEngineConfig.Api.Deepl -> copy(config = config)
    is ProjectTranslationEngineConfig.Api.Youdao -> copy(config = config)
    is ProjectTranslationEngineConfig.Api.Baidu -> copy(config = config)
    is ProjectTranslationEngineConfig.Api.Alibaba -> copy(config = config)
}
