package mct.cli.cmd.project

import com.akuleshov7.ktoml.annotations.TomlComments
import com.akuleshov7.ktoml.annotations.TomlInlineTable
import com.akuleshov7.ktoml.annotations.TomlMultiline
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import mct.*
import mct.cext.CextPattern
import mct.cli.panic
import mct.cli.util.EnvvarString
import mct.command.*
import mct.dp.compile
import mct.dp.compileWith
import mct.dp.mcjson.BuiltinMCJsonPatterns
import mct.extra.ai.ChatCompletionCall
import mct.extra.ai.TOKEN_COUNT_THRESHOLD
import mct.extra.translator.Translator
import mct.extra.translator.ai.LLMTranslationPrompts
import mct.extra.translator.ai.LLMTranslator
import mct.extra.translator.ai.MapInfo
import mct.extra.translator.ai.TermTable
import mct.extra.translator.api.AjaxGoogleTranslation
import mct.extra.translator.api.AlibabaTranslation
import mct.extra.translator.api.ApiTranslator
import mct.extra.translator.api.AzureTranslation
import mct.extra.translator.api.BaiduTranslation
import mct.extra.translator.api.DeeplTranslation
import mct.extra.translator.api.GoogleTranslation
import mct.extra.translator.api.MTranServerTranslation
import mct.extra.translator.api.MicrosoftTranslation
import mct.extra.translator.api.TranslationApi
import mct.extra.translator.api.YoudaoTranslation
import mct.model.patch.PathKind
import mct.nbt.BuiltinNbtPatterns
import mct.pointer.DataPointerPattern
import mct.util.io.readJson
import okio.Path

object ProjectConfigDefaults {
    var translateEngine: TranslationEngine = TranslationEngine.AI
}

@Serializable
@SerialName("project")
data class ProjectConfig(
    @TomlComments("Project name")
    val name: String,

    @TomlComments("Project version")
    val version: String? = null,

    @TomlComments("Project description")
    val description: String? = null,

    @TomlComments("Minecraft data version")
    @SerialName("data_version")
    val dataVersion: Int? = null,

    @TomlComments("Path to the translation mapping JSON file (source -> target)")
    val mappings: String = "mappings.json",

    @TomlComments("Path to the MTLX file (default: null -> not to use MTLX")
    val mtlx: String? = null,

    @TomlComments("Path to the term table JSON file")
    val terms: String = "terms.json",

    @TomlComments("Use pretty-printed JSON output")
    @SerialName("pretty_json")
    val prettyJson: Boolean = true,

    @TomlComments("Extraction pattern configuration")
    val patterns: PatternsConfig = PatternsConfig.Empty,

    @TomlComments("Provide map info to help LLM better understand context")
    @SerialName("map_info")
    val mapInfo: MapInfo = MapInfo.None,

    @TomlComments("AI translation configuration")
    val ai: AIConfig = AIConfig.Default,

    @TomlComments("Api translation configuration")
    val translation: TranslationConfig = TranslationConfig.Default,

    @TomlComments("MCT Patch configuration")
    val patch: PatchConfig = PatchConfig.Default,

    @TomlComments("MCT core configuration")
    val mct: MCTConfig = MCTConfig.Default,
)

@Serializable
@TomlInlineTable
data class PatternWithBuiltin<T>(
    val patterns: T,
    @SerialName("has_builtin")
    val hasBuiltin: Boolean = true
)

@Serializable
@SerialName("patterns")
data class PatternsConfig(
    @TomlComments("Paths to region data-pointer pattern JSON files (extract texts from block entities, signs, etc.)")
    val nbt: PatternWithBuiltin<Set<String>> = PatternWithBuiltin(emptySet()),

    @TomlComments("Paths to mcjson data-pointer pattern JSON files")
    val mcjson: PatternWithBuiltin<Set<String>> = PatternWithBuiltin(emptySet()),

    @TomlComments("Paths to command extract pattern JSON files")
    val command: PatternWithBuiltin<Set<String>> = PatternWithBuiltin(emptySet()),

    @SerialName("command_data")
    @TomlComments("Paths to command SNBT data-pointer pattern JSON files (extract data from command arguments)")
    val commandData: PatternWithBuiltin<Set<String>> = PatternWithBuiltin(emptySet()),

    @SerialName("command_component")
    @TomlComments("Paths to command component pattern JSON files (extract data from command arguments which has component)")
    val commandComponent: PatternWithBuiltin<Set<String>> = PatternWithBuiltin(emptySet()),

    @SerialName("command_regex")
    @TomlComments("Paths to command regex pattern JSON files")
    val commandRegex: Set<String> = emptySet(),

    @SerialName("cext")
    @TomlComments("Paths to cext pattern JSON files")
    val cext: List<String> = emptyList(),
) {
    companion object {
        val Empty = PatternsConfig()
    }

    context(_: FSHolder)
    private fun requirePath(workdir: Path, relPath: String, label: String): Path {
        val path = workdir / relPath
        if (!fs.exists(path)) panic("$label file not found: $path")
        return path
    }


    context(_: FSHolder)
    fun evaluate(projectDir: Path): MCTPattern {
        val nbtPatterns = nbt.patterns.flatMap {
            requirePath(projectDir, it, "Region pattern").readJson<List<DataPointerPattern>>()
        }.let { if (nbt.hasBuiltin) BuiltinNbtPatterns + it else it }

        val commandPatterns = command.patterns.flatMap {
            requirePath(projectDir, it, "Command pattern").readJson<List<CommandExtractPattern>>()
        }.let { if (command.hasBuiltin) it.compileWith(BuiltinCommandPatterns) else it.compile() }

        val mcjsonPatterns = mcjson.patterns.flatMap {
            requirePath(projectDir, it, "MCJson pattern").readJson<List<DataPointerPattern>>()
        }.let { if (mcjson.hasBuiltin) BuiltinMCJsonPatterns + it else it }

        val commandComponentPatterns = commandComponent.patterns.flatMap {
            requirePath(projectDir, it, "Command Component pattern").readJson<List<ComponentPattern>>()
        }.let { if (commandComponent.hasBuiltin) BuiltinMinecraftComponentPatterns + it else it }

        val commandDataPatterns = commandData.patterns.flatMap {
            requirePath(projectDir, it, "Command Data pattern").readJson<List<DataPointerPattern>>()
        }.let { if (commandData.hasBuiltin) BuiltinCommandDataPatterns + it else it }


        val commandRegexPatterns = commandRegex.flatMap {
            requirePath(projectDir, it, "Command Regex pattern").readJson<List<CommandRegexPattern>>()
        }

        val cextPattern = cext.map {
            requirePath(projectDir, it, "Cext pattern").readJson<CextPattern>()
        }.let {
            CextPattern(
                optIn = it.flatMap(CextPattern::optIn), customs = it.flatMap(CextPattern::customs)
            )
        }
        return MCTPattern(
            nbt = nbtPatterns,
            mcjson = mcjsonPatterns,
            command = commandPatterns,
            commandData = commandDataPatterns,
            commandComponent = commandComponentPatterns,
            commandRegex = commandRegexPatterns,
            cext = cextPattern
        )
    }
}

@Serializable
sealed class TranslationEngine {
    @Serializable
    @SerialName("ai")
    data object AI : TranslationEngine() {
        fun createTranslator(call: ChatCompletionCall, config: ProjectConfig, existingTerms: TermTable): LLMTranslator {
            val ai = config.ai
            val translation = config.translation
            return LLMTranslator(
                call = call,
                customizedPrompts = LLMTranslationPrompts(
                    literatureStyle = ai.literatureStyle,
                    targetLanguage = ai.targetLanguage,
                    handleGradientAggressively = ai.handleGradientAggressively,
                    mapInfo = config.mapInfo,
                    extraPrompts = ai.extraPrompts,
                    staticChecking = ai.staticChecking,
                ),
                defaultTerms = existingTerms,
                tokenThreshold = ai.tokenThreshold,
                concurrency = translation.concurrency
            )
        }
    }

    @Serializable
    @SerialName("api")
    sealed class Api : TranslationEngine() {
        @Serializable
        data class ApiConfig(
            @SerialName("max_retry")
            val maxRetry: Int = Translator.MAX_RETRY_COUNT,
            @TomlComments("Source language code (BCP 47), auto when empty")
            val source: String? = null,
            @TomlComments("Target language code (BCP 47)")
            val target: String = "zh-CN",
        ) {
            companion object {
                val Default = ApiConfig()
            }
        }

        abstract val config: ApiConfig

        abstract fun display(): String

        override fun toString(): String =
            "${display()}{maxRetry=${config.maxRetry}, from=${config.source}, to=${config.target}}"

        @Serializable
        @SerialName("MTranServer")
        data class MTranServer(
            @SerialName("api_url")
            val apiUrl: String = "http://127.0.0.1:8989",
            val token: String? = null,
            @TomlComments("The concurrency for chunked large texts")
            val concurrency: Int = 1,
            @TomlInlineTable
            override val config: ApiConfig = ApiConfig.Default,
        ) : Api() {
            companion object {
                val Default = MTranServer()
            }

            override fun createApi(): TranslationApi =
                MTranServerTranslation(
                    apiUrl,
                    token,
                    concurrency,
                    config.maxRetry,
                    config.source,
                    config.target
                )

            override fun display(): String = "MTranServer($apiUrl)"

        }

        @Serializable
        @SerialName("Google")
        data class Google(
            @TomlComments("Google frontend API key; omit to use the public key")
            @SerialName("api_key")
            val apiKey: String? = null,
            @SerialName("api_url")
            val apiUrl: String = "https://translate-pa.googleapis.com",
            @TomlInlineTable
            override val config: ApiConfig = ApiConfig.Default,
        ) : Api() {
            companion object {
                val Default = Google()
            }

            override fun createApi(): TranslationApi =
                if (apiKey.isNullOrBlank()) {
                    GoogleTranslation(
                        apiUrl = apiUrl,
                        maxRetry = config.maxRetry,
                        sourceLanguage = config.source,
                        targetLanguage = config.target
                    )
                } else {
                    GoogleTranslation(
                        apiKey = apiKey,
                        apiUrl = apiUrl,
                        maxRetry = config.maxRetry,
                        sourceLanguage = config.source,
                        targetLanguage = config.target
                    )
                }

            override fun display(): String = "Google($apiUrl)"
        }

        @Serializable
        @SerialName("AjaxGoogle")
        data class AjaxGoogle(
            @SerialName("api_url")
            val apiUrl: String = "https://translate.googleapis.com",
            @TomlInlineTable
            override val config: ApiConfig = ApiConfig.Default,
        ) : Api() {
            companion object {
                val Default = AjaxGoogle()
            }

            override fun createApi(): TranslationApi =
                AjaxGoogleTranslation(
                    apiUrl = apiUrl,
                    maxRetry = config.maxRetry,
                    sourceLanguage = config.source,
                    targetLanguage = config.target
                )

            override fun display(): String = "AjaxGoogle($apiUrl)"
        }

        @Serializable
        @SerialName("Microsoft")
        data class Microsoft(
            @TomlInlineTable
            override val config: ApiConfig = ApiConfig.Default,
        ) : Api() {
            companion object {
                val Default = Microsoft()
            }

            override fun createApi(): TranslationApi =
                MicrosoftTranslation(
                    maxRetry = config.maxRetry,
                    sourceLanguage = config.source,
                    targetLanguage = config.target
                )

            override fun display(): String = "Microsoft(Bing)"
        }

        @Serializable
        @SerialName("Azure")
        data class Azure(
            @TomlComments("Azure Translator subscription key")
            @SerialName("subscription_key")
            val subscriptionKey: String = "",
            @TomlComments("Azure Translator region, optional")
            val region: String? = null,
            @SerialName("api_url")
            val apiUrl: String = "https://api.cognitive.microsofttranslator.com",
            @TomlInlineTable
            override val config: ApiConfig = ApiConfig.Default,
        ) : Api() {
            companion object {
                val Default = Azure()
            }

            override fun createApi(): TranslationApi =
                AzureTranslation(
                    subscriptionKey = subscriptionKey,
                    region = region,
                    apiUrl = apiUrl,
                    maxRetry = config.maxRetry,
                    sourceLanguage = config.source,
                    targetLanguage = config.target
                )

            override fun display(): String = "Azure($apiUrl)"
        }

        @Serializable
        @SerialName("DeepL")
        data class Deepl(
            @TomlComments("DeepL authentication key")
            @SerialName("auth_key")
            val authKey: String = "",
            @TomlInlineTable
            override val config: ApiConfig = ApiConfig.Default,
        ) : Api() {
            companion object {
                val Default = Deepl()
            }

            override fun createApi(): TranslationApi =
                DeeplTranslation(
                    authKey = authKey,
                    maxRetry = config.maxRetry,
                    sourceLanguage = config.source,
                    targetLanguage = config.target
                )

            override fun display(): String = "DeepL"
        }

        @Serializable
        @SerialName("Youdao")
        data class Youdao(
            @TomlComments("Youdao application ID")
            @SerialName("app_id")
            val appId: String = "",
            @TomlComments("Youdao application secret")
            @SerialName("app_key")
            val appKey: String = "",
            @SerialName("api_url")
            val apiUrl: String = "https://openapi.youdao.com/v2/api",
            @TomlInlineTable
            override val config: ApiConfig = ApiConfig.Default,
        ) : Api() {
            companion object {
                val Default = Youdao()
            }

            override fun createApi(): TranslationApi =
                YoudaoTranslation(
                    appId = appId,
                    appKey = appKey,
                    apiUrl = apiUrl,
                    maxRetry = config.maxRetry,
                    sourceLanguage = config.source,
                    targetLanguage = config.target
                )

            override fun display(): String = "Youdao"
        }

        @Serializable
        @SerialName("Baidu")
        data class Baidu(
            @TomlComments("Baidu application ID")
            @SerialName("app_id")
            val appId: String = "",
            @TomlComments("Baidu application secret")
            @SerialName("app_key")
            val appKey: String = "",
            @SerialName("api_url")
            val apiUrl: String = "https://fanyi-api.baidu.com/api/trans/vip/translate",
            @TomlInlineTable
            override val config: ApiConfig = ApiConfig.Default,
        ) : Api() {
            companion object {
                val Default = Baidu()
            }

            override fun createApi(): TranslationApi =
                BaiduTranslation(
                    appId = appId,
                    appKey = appKey,
                    apiUrl = apiUrl,
                    maxRetry = config.maxRetry,
                    sourceLanguage = config.source,
                    targetLanguage = config.target
                )

            override fun display(): String = "Baidu"
        }

        @Serializable
        @SerialName("Alibaba")
        data class Alibaba(
            @TomlComments("Alibaba Cloud access key ID")
            @SerialName("access_key_id")
            val accessKeyId: String = "",
            @TomlComments("Alibaba Cloud access key secret")
            @SerialName("access_key_secret")
            val accessKeySecret: String = "",
            @TomlInlineTable
            override val config: ApiConfig = ApiConfig.Default,
        ) : Api() {
            companion object {
                val Default = Alibaba()
            }

            override fun createApi(): TranslationApi =
                AlibabaTranslation(
                    accessKeyId = accessKeyId,
                    accessKeySecret = accessKeySecret,
                    maxRetry = config.maxRetry,
                    sourceLanguage = config.source,
                    targetLanguage = config.target
                )

            override fun display(): String = "Alibaba"
        }

        abstract fun createApi(): TranslationApi

        context(_: EnvHolder)
        fun createTranslator(): Translator = ApiTranslator(createApi(), env)
    }
}

@Serializable
@SerialName("translation")
data class TranslationConfig(
    @TomlComments("The engine used to translate text")
    val engine: TranslationEngine = ProjectConfigDefaults.translateEngine,

    @TomlComments("Translate chunks concurrently. (WARN: parallelism will cause terms to be ineffective when using AI engine; default: 1)")
    val concurrency: Int = 1,

    @TomlComments("Translate different kinds of extraction concurrently. (WARN: parallelism will cause terms to be ineffective when using AI engine; default: false)")
    @SerialName("concurrent_by_kind")
    val concurrentByKind: Boolean = false,
) {
    companion object {
        val Default = TranslationConfig()
    }
}

@Serializable
@SerialName("ai")
data class AIConfig(
    @SerialName("api_url")
    @TomlComments("OpenAI-compatible API base URL (e.g. https://api.openai.com/v1/ or https://api.deepseek.com/v1/). Use @XXX to refer to your envvar.")
    val apiUrl: EnvvarString = "https://api.openai.com/v1/",

    @TomlComments("API access token. Use @XXX to refer to your envvar.")
    val token: EnvvarString = "Token / API Key",

    @TomlComments("Model name (e.g. gpt-5-luna, deepseek-flash). Use @XXX to refer to your envvar.")
    val model: EnvvarString = "gpt-4o",

    @SerialName("use_stream_api")
    @TomlComments("Use streaming API (can resolve empty response issues on some providers; default: true)")
    val useStreamApi: Boolean = true,

    @SerialName("token_threshold")
    @TomlComments("Max tokens per translation request")
    val tokenThreshold: Int = TOKEN_COUNT_THRESHOLD,

    @SerialName("literature_style")
    @TomlComments("Custom literature-style prompt for translation")
    @TomlMultiline
    val literatureStyle: String = LLMTranslationPrompts.literatureStyle,

    @TomlComments("Target language (e.g. 简体中文, English, 日本語; default: ${LLMTranslationPrompts.targetLanguage})")
    @SerialName("target_language")
    val targetLanguage: String = LLMTranslationPrompts.targetLanguage,

    @TomlComments("That will be appended to the end of all prompts; it'll DAMAGE AI Translate if FILLED OUT IMPROPERLY")
    @SerialName("extra_prompts")
    val extraPrompts: String? = LLMTranslationPrompts.extraPrompts,

    @TomlComments("Append static check to LLM; it maybe let thinking of LLM longer")
    @SerialName("static_check")
    val staticChecking: Boolean = LLMTranslationPrompts.staticChecking,

    @TomlComments("Temperature for the AI model (0.0-2.0, null = use model default, i.e. 1.0)")
    val temperature: Double? = 1.0,

    @TomlComments("Enable aggressive gradient text handling (default: ${LLMTranslationPrompts.handleGradientAggressively})")
    @SerialName("handle_gradient")
    val handleGradientAggressively: Boolean = LLMTranslationPrompts.handleGradientAggressively,

    @TomlComments("Enable http logging for debug (default: false)")
    @SerialName("http_logging")
    val enableHttpLogging: Boolean = false,

    @TomlComments("Enable LLM thinking output (default: false)")
    @SerialName("thinking_output")
    val enableThinkingOutput: Boolean = false,
) {
    companion object {
        val Default = AIConfig()
    }
}

@Serializable
@SerialName("patch")
data class PatchConfig(
    @TomlComments("Name of the created patch (default follow `Project name`)")
    val name: String? = null,
    @TomlComments("Kind of the created patch; `immediate` will evaluate the replacement groups immediately, `deferred` will evaluate that when apply the patch (default: immediate)")
    val kind: PathKind = Immediate,
) {
    companion object {
        val Default = PatchConfig()
    }
}