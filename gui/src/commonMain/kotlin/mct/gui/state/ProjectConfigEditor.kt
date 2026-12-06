package mct.gui.state

import androidx.compose.runtime.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mct.Env
import mct.cli.cmd.project.*
import mct.gui.model.ProjectPatternPaths
import mct.gui.model.TranslationApiKind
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
    val apiKind = field {
        TranslationApiKind.of(
            it.translation.engine as? TranslationEngine.Api
                ?: lastApiEngine
                ?: TranslationEngine.Api.MTranServer.Default
        )
    }
    val apiUrl = field {
        (it.translation.engine as? TranslationEngine.Api)?.apiUrlOrNull()
            ?: TranslationEngine.Api.MTranServer.Default.apiUrl
    }
    val apiToken = field { (it.translation.engine as? TranslationEngine.Api)?.primaryTokenOrNull() }
    val apiAppId = field { (it.translation.engine as? TranslationEngine.Api)?.appIdOrNull() }
    val apiRegion = field { (it.translation.engine as? TranslationEngine.Api)?.regionOrNull() }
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
    fun setApiAppId(value: String?) = updateApi { it.withAppId(value) }
    fun setApiRegion(value: String?) = updateApi { it.withRegion(value) }

    fun selectApiEngineKind(kind: TranslationApiKind) = updateApi { api ->
        if (TranslationApiKind.of(api) == kind) return@updateApi api
        val config = api.config
        when (kind) {
            TranslationApiKind.MTranServer -> TranslationEngine.Api.MTranServer(config = config)
            TranslationApiKind.Google -> TranslationEngine.Api.Google(config = config)
            TranslationApiKind.AjaxGoogle -> TranslationEngine.Api.AjaxGoogle(config = config)
            TranslationApiKind.Microsoft -> TranslationEngine.Api.Microsoft(config = config)
            TranslationApiKind.Azure -> TranslationEngine.Api.Azure(config = config)
            TranslationApiKind.DeepL -> TranslationEngine.Api.Deepl(config = config)
            TranslationApiKind.Youdao -> TranslationEngine.Api.Youdao(config = config)
            TranslationApiKind.Baidu -> TranslationEngine.Api.Baidu(config = config)
            TranslationApiKind.Alibaba -> TranslationEngine.Api.Alibaba(config = config)
        }
    }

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
    Api("API");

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
    is TranslationEngine.Api.Google -> copy(apiUrl = url)
    is TranslationEngine.Api.AjaxGoogle -> copy(apiUrl = url)
    is TranslationEngine.Api.Azure -> copy(apiUrl = url)
    is TranslationEngine.Api.Youdao -> copy(apiUrl = url)
    is TranslationEngine.Api.Baidu -> copy(apiUrl = url)
    is TranslationEngine.Api.Microsoft,
    is TranslationEngine.Api.Deepl,
    is TranslationEngine.Api.Alibaba -> this
}

private fun TranslationEngine.Api.withToken(token: String?): TranslationEngine.Api = when (this) {
    is TranslationEngine.Api.MTranServer -> copy(token = token)
    is TranslationEngine.Api.Google -> copy(apiKey = token)
    is TranslationEngine.Api.Azure -> copy(subscriptionKey = token.orEmpty())
    is TranslationEngine.Api.Deepl -> copy(authKey = token.orEmpty())
    is TranslationEngine.Api.Youdao -> copy(appKey = token.orEmpty())
    is TranslationEngine.Api.Baidu -> copy(appKey = token.orEmpty())
    is TranslationEngine.Api.Alibaba -> copy(accessKeySecret = token.orEmpty())
    is TranslationEngine.Api.AjaxGoogle,
    is TranslationEngine.Api.Microsoft -> this
}

private fun TranslationEngine.Api.apiUrlOrNull(): String? = when (this) {
    is TranslationEngine.Api.MTranServer -> apiUrl
    is TranslationEngine.Api.Google -> apiUrl
    is TranslationEngine.Api.AjaxGoogle -> apiUrl
    is TranslationEngine.Api.Azure -> apiUrl
    is TranslationEngine.Api.Youdao -> apiUrl
    is TranslationEngine.Api.Baidu -> apiUrl
    is TranslationEngine.Api.Microsoft,
    is TranslationEngine.Api.Deepl,
    is TranslationEngine.Api.Alibaba -> null
}

private fun TranslationEngine.Api.primaryTokenOrNull(): String? = when (this) {
    is TranslationEngine.Api.MTranServer -> token
    is TranslationEngine.Api.Google -> apiKey
    is TranslationEngine.Api.Azure -> subscriptionKey.ifBlank { null }
    is TranslationEngine.Api.Deepl -> authKey.ifBlank { null }
    is TranslationEngine.Api.Youdao -> appKey.ifBlank { null }
    is TranslationEngine.Api.Baidu -> appKey.ifBlank { null }
    is TranslationEngine.Api.Alibaba -> accessKeySecret.ifBlank { null }
    is TranslationEngine.Api.AjaxGoogle,
    is TranslationEngine.Api.Microsoft -> null
}

private fun TranslationEngine.Api.appIdOrNull(): String? = when (this) {
    is TranslationEngine.Api.Youdao -> appId
    is TranslationEngine.Api.Baidu -> appId
    is TranslationEngine.Api.Alibaba -> accessKeyId
    else -> null
}

private fun TranslationEngine.Api.regionOrNull(): String? = when (this) {
    is TranslationEngine.Api.Azure -> region
    else -> null
}

private fun TranslationEngine.Api.withAppId(id: String?): TranslationEngine.Api = when (this) {
    is TranslationEngine.Api.Youdao -> copy(appId = id.orEmpty())
    is TranslationEngine.Api.Baidu -> copy(appId = id.orEmpty())
    is TranslationEngine.Api.Alibaba -> copy(accessKeyId = id.orEmpty())
    else -> this
}

private fun TranslationEngine.Api.withRegion(region: String?): TranslationEngine.Api = when (this) {
    is TranslationEngine.Api.Azure -> copy(region = region)
    else -> this
}

private fun TranslationApiKind.Companion.of(api: TranslationEngine.Api): TranslationApiKind = when (api) {
    is TranslationEngine.Api.MTranServer -> TranslationApiKind.MTranServer
    is TranslationEngine.Api.Google -> TranslationApiKind.Google
    is TranslationEngine.Api.AjaxGoogle -> TranslationApiKind.AjaxGoogle
    is TranslationEngine.Api.Microsoft -> TranslationApiKind.Microsoft
    is TranslationEngine.Api.Azure -> TranslationApiKind.Azure
    is TranslationEngine.Api.Deepl -> TranslationApiKind.DeepL
    is TranslationEngine.Api.Youdao -> TranslationApiKind.Youdao
    is TranslationEngine.Api.Baidu -> TranslationApiKind.Baidu
    is TranslationEngine.Api.Alibaba -> TranslationApiKind.Alibaba
}

private fun TranslationEngine.Api.withConfig(
    config: TranslationEngine.Api.ApiConfig,
): TranslationEngine.Api = when (this) {
    is TranslationEngine.Api.MTranServer -> copy(config = config)
    is TranslationEngine.Api.Google -> copy(config = config)
    is TranslationEngine.Api.AjaxGoogle -> copy(config = config)
    is TranslationEngine.Api.Microsoft -> copy(config = config)
    is TranslationEngine.Api.Azure -> copy(config = config)
    is TranslationEngine.Api.Deepl -> copy(config = config)
    is TranslationEngine.Api.Youdao -> copy(config = config)
    is TranslationEngine.Api.Baidu -> copy(config = config)
    is TranslationEngine.Api.Alibaba -> copy(config = config)
}
