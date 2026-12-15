package mct.gui.service

import kotlinx.serialization.Serializable
import mct.cli.cmd.project.ProjectConfig
import mct.extra.translator.ai.MapInfo

/**
 * Wire contracts between the shared GUI and a backend (in-process on desktop/Android, a Worker on Web).
 * Only JSON-serializable data crosses this boundary; no Env, Raise, coroutines, closures or Compose state.
 */

@Serializable
data class AiSettings(
    val apiUrl: String? = null,
    val token: String = "",
    val model: String = "",
    val useStreamApi: Boolean = false,
    val temperature: Double? = null,
    val tokenThreshold: Int = 20 shl 10,
    val concurrency: Int = 1,
    val prettyOutput: Boolean = false,
)

@Serializable
data class ApiTranslateSettings(
    val kind: String = "mtran_server",
    val sourceLanguage: String = "",
    val targetLanguage: String = "",
    val url: String = "",
    val token: String = "",
    val appId: String = "",
    val region: String = "",
    val maxRetry: String = "",
    val concurrency: Int = 1,
    val concurrentByKind: Boolean = false,
)

@Serializable
data class TranslateRequest(
    val input: String,
    val output: String,
    val mappingOutput: String,
    val termOutput: String,
    val termPath: String? = null,
    val cachesPath: String? = null,
    val literatureStyle: String = "",
    val targetLanguage: String = "",
    val handleGradientAggressively: Boolean = false,
    val mapInfo: MapInfo = MapInfo.None,
    val extraPrompts: String? = null,
    val staticChecking: Boolean = false,
    val dataVersion: Int? = null,
    val engine: String = "ai",
    val api: ApiTranslateSettings = ApiTranslateSettings(),
    val ai: AiSettings = AiSettings(),
    val prettyOutput: Boolean = false,
)

@Serializable
data class TermExtractRequest(
    val input: String,
    val output: String,
    val termPath: String? = null,
    val targetLanguage: String = "",
    val literatureStyle: String = "",
    val mapInfo: MapInfo = MapInfo.None,
    val extraPrompts: String? = null,
    val ai: AiSettings = AiSettings(),
)

@Serializable
data class BackfillRequest(
    val input: String,
    val replacements: String,
    val mode: String,
)

@Serializable
data class PatchCreateRequest(
    val input: String,
    val mapping: String,
    val output: String,
    val kind: String,
    val format: String,
    val validation: Boolean,
    val patterns: PatternSnapshot = PatternSnapshot(),
    val prettyOutput: Boolean = false,
)

@Serializable
data class PatchApplyRequest(
    val input: String,
    val patch: String,
    val format: String,
    val strategy: String,
)

@Serializable
data class ConvertRequest(
    val input: String,
    val output: String,
    val inputFormat: String,
    val outputFormat: String,
    val compression: String,
    val compressionLevel: Int? = null,
    val pretty: Boolean = false,
    val batch: Boolean = false,
    val currentDirectory: String = "",
)

@Serializable
data class ExportSnbtRequest(val input: String, val output: String)

@Serializable
data class FlattenPoolRequest(val input: String, val output: String, val kind: String, val simply: Boolean)

@Serializable
data class UnflattenPoolRequest(
    val input: String,
    val mapping: String,
    val output: String,
    val dataVersion: Int? = null,
)

@Serializable
data class GenerateMtlxRequest(val pool: String, val output: String, val source: String)

@Serializable
data class TranslateMtlxRequest(val mtlx: String, val pool: String, val output: String)

@Serializable
data class ReplaceAllRequest(
    val input: String,
    val output: String,
    val replacement: String,
    val dataVersion: Int? = null,
)

@Serializable
data class ExportSchemaRequest(val kind: String, val output: String)

@Serializable
data class PatternInspectRequest(val patterns: PatternSnapshot)

@Serializable
data class PatternNode(
    val label: String,
    val value: String = "",
    val children: List<PatternNode> = emptyList(),
    val layout: Layout = Layout.Tree,
) {
    enum class Layout { Tree, Section, Command, Flow, Regex, Group, Path, File }
}

@Serializable
data class SaveMapRequest<T>(val path: String, val map: T)

@Serializable
data class WriteImageRequest(val path: String, val bytes: ByteArray)

@Serializable
data class PointerTestRequest(
    val kind: String,
    val patternPath: String? = null,
    val noBuiltin: Boolean = false,
    val pointer: String,
)

@Serializable
data class CommandTestRequest(val input: String, val patterns: PatternSnapshot)

@Serializable
data class OfficialLangRequest(
    val version: String,
    val output: String,
    val concurrency: Int = 20,
)

@Serializable
data class CombineLangRequest(val source: String, val target: String, val output: String)

@Serializable
data class AiProbeResult(val models: List<String> = emptyList(), val error: String? = null)

@Serializable
data class OptimizePromptRequest(val prompt: String, val ai: AiSettings)

@Serializable
data class TextEntry(val source: String, val target: String? = null)

@Serializable
data class ProjectTextRequest(val directory: String, val path: String = "")

@Serializable
data class ProjectWriteRequest(
    val directory: String,
    val path: String,
    val entries: List<TextEntry>,
    val pretty: Boolean,
)

@Serializable
data class ProjectConfigWriteRequest(
    val directory: String,
    val config: ProjectConfig,
)

@Serializable
data class ProjectInitRequest(
    val directory: String,
    val name: String,
    val source: String,
    val engine: String,
)

@Serializable
data class ProjectActionRequest(val directory: String, val action: String)

/** Worker-to-GUI events, attributed to the active task by the transport. */
@Serializable
sealed interface BackendEvent {
    @Serializable
    data class Progress(val value: Float) : BackendEvent

    @Serializable
    data class Tokens(val count: Int) : BackendEvent

    @Serializable
    data class Reasoning(val content: String, val id: Int, val terminated: Boolean = false) : BackendEvent

    @Serializable
    data class Log(val level: Int, val message: String) : BackendEvent
}
