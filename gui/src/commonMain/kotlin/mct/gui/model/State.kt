package mct.gui.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import mct.MCTPattern
import mct.extra.translator.ai.MapInfo
import mct.model.patch.PatchValidationFailureStrategy
import mct.model.patch.PathKind

/** A bare name resolves against each command's cwd (`/` on Android), so an absolute path under `appWorkingDirectory` stays writable. */
internal fun defaultOutputPath(fileName: String): String =
    mct.gui.util.joinPath(mct.gui.platform.appWorkingDirectory, fileName)

enum class PointerKind(val key: String, val label: String) {
    Region("region", "Region"),
    McJson("mcjson", "MCJson"),
}

enum class ToolboxOperation(val title: String, val actionLabel: String) {
    PointerTest("DataPointer 匹配测试", "测试匹配"),
    ExportSnbt("导出 Region SNBT", "导出 SNBT"),
    FlattenPool("展开文本池", "展开"),
    UnflattenPool("压缩文本池", "压缩"),
    GenerateMtlx("生成 MTLX 模板", "生成"),
    TranslateMtlx("翻译 MTLX", "翻译"),
    ReplaceAll("批量替换", "生成替换"),
    ExportSchema("导出 Schema", "导出"),
    CommandTest("Command Pattern 测试", "测试"),
    DownloadOfficialLanguage("下载官方语言", "下载"),
    CombineOfficialLanguage("合并官方语言", "合并"),

    /** `mct kit convert`, run in process: the CLI owns the conversion, the GUI only collects options. */
    Convert("格式转换", "转换"),

    /** `mct kit map`: decodes into a held [mct.map.MapFile] that preview and edit act on via [mct.gui.state.MapToolController]. */
    MapFile("地图查看与编辑", "加载地图"),

    /** Renders a text component the way the game would, to check a translation before it ships. */
    ComponentPreview("文本组件预览", "预览"),

    /** `mct test pattern`: merges the configured and built-in rules and dumps the result. */
    PatternInspect("生效规则查看", "查看规则"),
}

/** Container formats `mct kit convert` moves data between; [key] is its `--*-format` value. */
enum class ConvertFormat(val key: String, val label: String) {
    Auto("auto", "自动"),
    Json("json", "JSON"),
    Snbt("snbt", "SNBT"),
    Nbt("nbt", "NBT"),
}

enum class ConvertCompression(val key: String, val label: String) {
    None("none", "不压缩"),
    Gzip("gzip", "Gzip"),
    Zlib("zlib", "Zlib"),
}

/** Image containers the map tool writes; the extensions are the ones `mct kit map` recognises. */
enum class MapImageFormat(val label: String, val extension: String) {
    Png("PNG", "png"),
    Bmp("BMP", "bmp"),
    Jpeg("JPEG", "jpg"),
    Gif("GIF", "gif"),
}

enum class SchemaKind(val key: String, val label: String) {
    Command("command", "Command Pattern"),
    DataPointer("data_pointer", "DataPointer Pattern"),
    CommandRegex("command_regex", "Command Regex Pattern"),
}

/** Outer form of a pasted text component. [Auto] tries JSON first and SNBT second, like the CLI. */
enum class ComponentFormat(val label: String) {
    Auto("自动"),
    Json("JSON"),
    Snbt("SNBT"),
}

/** Translation engine. For [Api], [ApiTranslateState.kind] selects the concrete service. */
@Serializable
enum class TranslationEngine(val label: String) {
    @SerialName("ai")
    Ai("AI 翻译"),

    @SerialName("api")
    Api("API 翻译"),
}

@Serializable
enum class TranslationApiKind(val label: String) {
    @SerialName("mtran_server")
    MTranServer("MTranServer"),

    @SerialName("google")
    Google("Google"),

    @SerialName("ajax_google")
    AjaxGoogle("AjaxGoogle"),

    @SerialName("microsoft")
    Microsoft("Microsoft"),

    @SerialName("azure")
    Azure("Azure"),

    @SerialName("deepl")
    DeepL("DeepL"),

    @SerialName("youdao")
    Youdao("Youdao"),

    @SerialName("baidu")
    Baidu("Baidu"),

    @SerialName("alibaba")
    Alibaba("Alibaba");

    val key: String
        get() = when (this) {
            MTranServer -> "mtran_server"
            Google -> "google"
            AjaxGoogle -> "ajax_google"
            Microsoft -> "microsoft"
            Azure -> "azure"
            DeepL -> "deepl"
            Youdao -> "youdao"
            Baidu -> "baidu"
            Alibaba -> "alibaba"
        }

    val defaultUrl: String?
        get() = when (this) {
            MTranServer -> "http://127.0.0.1:8989"
            Google -> "https://translate-pa.googleapis.com"
            AjaxGoogle -> "https://translate.googleapis.com"
            Azure -> "https://api.cognitive.microsofttranslator.com"
            Youdao -> "https://openapi.youdao.com/v2/api"
            Baidu -> "https://fanyi-api.baidu.com/api/trans/vip/translate"
            Microsoft, DeepL, Alibaba -> null
        }

    val requiresUrl: Boolean get() = defaultUrl != null
    val hasToken: Boolean get() = this != AjaxGoogle && this != Microsoft
    val requiresToken: Boolean get() = this in setOf(Azure, DeepL, Youdao, Baidu, Alibaba)
    val requiresAppId: Boolean get() = this in setOf(Youdao, Baidu, Alibaba)
    val tokenLabel: String
        get() = when (this) {
            MTranServer -> "访问令牌（可选）"
            Google -> "API Key（可选）"
            Azure -> "Subscription Key"
            DeepL -> "Auth Key"
            Youdao, Baidu -> "App Key"
            Alibaba -> "Access Key Secret"
            AjaxGoogle, Microsoft -> ""
        }

    val appIdLabel: String
        get() = if (this == Alibaba) "Access Key ID" else "App ID"
}

@Serializable
@Immutable
data class ApiTranslateState(
    val kind: TranslationApiKind = TranslationApiKind.MTranServer,
    val url: String = TranslationApiKind.MTranServer.defaultUrl.orEmpty(),
    val token: String = "",
    val appId: String = "",
    val region: String = "",
    val sourceLanguage: String = "",
    val targetLanguage: String = "zh-CN",
    val maxRetry: String = mct.cli.cmd.project.TranslationEngine.Api.ApiConfig.Default.maxRetry.toString(),
)

enum class MtlxSource(val label: String) {
    Pool("文本池"),
    Mapping("翻译映射"),
}

enum class PatchSection(val label: String) {
    Create("创建补丁"),
    Apply("应用补丁"),
}

enum class PatchKind(val label: String, val value: PathKind) {
    Immediate("立即求值", PathKind.Immediate),
    Deferred("延迟求值", PathKind.Deferred),
}

enum class PatchFormat(val label: String, val extension: String) {
    Mctp("MCTP", "mctp"),
    Json("JSON", "json"),
    Cbor("CBOR", "cbor"),
}

enum class PatchStrategy(val label: String, val value: PatchValidationFailureStrategy) {
    Ignore("忽略校验", PatchValidationFailureStrategy.Ignore),
    Warning("警告并继续", PatchValidationFailureStrategy.Warning),
    Failure("校验失败则中止", PatchValidationFailureStrategy.Failure),
}

@Immutable
data class MCTPatternEntry(
    val path: String = "",
    val useBuiltin: Boolean = true,
    val filtering: Boolean = true,
)

/** UI state for [MCTPattern]; every construction goes through [mct.gui.services.composePattern]. */
@Immutable
data class MCTPatternState(
    val entries: Map<MCTPatternSlot, MCTPatternEntry> = emptyMap(),
) {
    operator fun get(slot: MCTPatternSlot): MCTPatternEntry = entries[slot] ?: MCTPatternEntry()

    fun with(slot: MCTPatternSlot, entry: MCTPatternEntry): MCTPatternState =
        copy(entries = entries + (slot to entry))
}

@Immutable
data class ExtractState(
    val input: String = "",
    val output: String = defaultOutputPath("extractions.json"),
    val mode: RunMode = RunMode.Region,
    val patterns: MCTPatternState = MCTPatternState(),
)

@Immutable
data class PatchCreateState(
    val input: String = "",
    val mapping: String = "mappings.json",
    val output: String = defaultOutputPath("patch.json"),
    val kind: PatchKind = PatchKind.Immediate,
    val format: PatchFormat = PatchFormat.Json,
    val validation: Boolean = true,
    val patterns: MCTPatternState = MCTPatternState(),
)

@Immutable
data class PatchApplyState(
    val input: String = "",
    val patch: String = "",
    val format: PatchFormat = PatchFormat.Json,
    val strategy: PatchStrategy = PatchStrategy.Warning,
)

@Immutable
data class PatchState(
    val section: PatchSection = PatchSection.Create,
    val create: PatchCreateState = PatchCreateState(),
    val apply: PatchApplyState = PatchApplyState(),
)

@Immutable
data class TranslateState(
    val input: String = "extractions.json",
    val output: String = defaultOutputPath("replacements.json"),
    val mappingOutput: String = "mappings.json",
    val termOutput: String = "terms.json",
    val cachesPath: String = "",
    val apiUrl: String = "",
    val apiToken: String = "",
    val model: String = "gpt-4o",
    val availableModels: List<String> = emptyList(),
    val isModelsLoading: Boolean = false,
    val existingTermPath: String = "",
    val literatureStyle: String = mct.extra.translator.ai.LLMTranslationPrompts.literatureStyle,
    val targetLanguage: String = mct.extra.translator.ai.LLMTranslationPrompts.targetLanguage,
    val isOptimizing: Boolean = false,
    val handleGradientAggressively: Boolean = mct.extra.translator.ai.LLMTranslationPrompts.handleGradientAggressively,
    val mapInfo: MapInfo = mct.extra.translator.ai.LLMTranslationPrompts.mapInfo,
    val extraPrompts: String = mct.extra.translator.ai.LLMTranslationPrompts.extraPrompts.orEmpty(),

    /** `--data-version` of the CLI's AI translate; blank means unknown, which is the CLI default. */
    val dataVersion: String = "",
    val staticChecking: Boolean = mct.extra.translator.ai.LLMTranslationPrompts.staticChecking,
    val engine: TranslationEngine = TranslationEngine.Ai,
    val api: ApiTranslateState = ApiTranslateState(),
)

@Immutable
data class BackfillState(
    val input: String = "",
    val replacements: String = "replacements.json",
    val mode: RunMode = RunMode.Region,
)

@Immutable
data class TermExtractState(
    val input: String = "extractions.json",
    val output: String = defaultOutputPath("terms.json"),
    val existingTermPath: String = "",
    val targetLanguage: String = mct.extra.translator.ai.LLMTranslationPrompts.targetLanguage,
    val literatureStyle: String = mct.extra.translator.ai.LLMTranslationPrompts.literatureStyle,
    val mapInfo: MapInfo = mct.extra.translator.ai.LLMTranslationPrompts.mapInfo,
    val extraPrompts: String = mct.extra.translator.ai.LLMTranslationPrompts.extraPrompts.orEmpty(),
)

/** Fields of `mct kit convert`, handed to the CLI; [ConvertFormat.Auto] is rejected without an output path, so batch mode needs an explicit [outputFormat]. */
@Immutable
data class ConvertToolState(
    val input: String = "",
    val output: String = defaultOutputPath("converted.json"),
    val inputFormat: ConvertFormat = ConvertFormat.Auto,
    val outputFormat: ConvertFormat = ConvertFormat.Auto,
    val compression: ConvertCompression = ConvertCompression.None,
    /** 1..9, or blank for the CLI's default level. */
    val compressionLevel: String = "",
    val pretty: Boolean = false,
    /** Treat [input] as a regex and convert every file it matches under [currentDirectory]. */
    val batch: Boolean = false,
    val currentDirectory: String = "",
)

@Immutable
data class MapToolState(
    val input: String = "",
    val imageOutput: String = "",
    val imageFormat: MapImageFormat = MapImageFormat.Png,
)

/** A snackbar would be hidden behind the map page's own scroll, so the outcome is shown in-page. */
@Immutable
data class MapToolStatus(val text: String, val error: Boolean = false)

@Immutable
data class ToolboxState(
    val pointerKind: PointerKind = PointerKind.Region,
    val pointerPatternPath: String = "",
    val noBuiltin: Boolean = false,
    val pointerInput: String = "",
    val pointerResult: String? = null,
    val exportInput: String = "",
    val exportOutput: String = "",
    val activeOperation: ToolboxOperation? = null,
    val poolInput: String = "extractions.json",
    val poolOutput: String = "text-pool.json",
    val poolKind: RunMode = RunMode.Region,
    val poolSimply: Boolean = false,
    val mappingInput: String = "mappings.json",
    /** `--data-version` of the pool/replace tools; unlike the translate page, blank assumes the newest version (`Int.MAX_VALUE`). */
    val dataVersion: String = "",
    val mtlxInput: String = "translation.mtlx",
    val mtlxSource: MtlxSource = MtlxSource.Pool,
    val replacement: String = "\"MCT\"",
    val schemaKind: SchemaKind = SchemaKind.Command,
    val commandInput: String = "",
    val commandPatterns: MCTPatternState = MCTPatternState(),
    val commandResult: String = "",
    val componentInput: String = "",
    val componentFormat: ComponentFormat = ComponentFormat.Auto,
    val patternMode: RunMode = RunMode.Region,
    val patternPatterns: MCTPatternState = MCTPatternState(),
    val patternResult: List<mct.gui.service.PatternNode> = emptyList(),
    val officialSourceLanguage: String = "",
    val officialTargetLanguage: String = "",
    val officialMinecraftVersion: String = "latest",
    val officialOutput: String = "",
    val officialConcurrency: String = "20",
    val convert: ConvertToolState = ConvertToolState(),
    val map: MapToolState = MapToolState(),
)
