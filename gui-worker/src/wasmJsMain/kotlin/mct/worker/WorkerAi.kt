package mct.worker

import arrow.core.raise.either
import com.aallam.openai.client.OpenAI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import mct.Env
import mct.EnvHolder
import mct.extra.ai.ChatCompletionCall
import mct.extra.ai.createOpenAIClient
import mct.extra.translator.OnTranslationCancel
import mct.extra.translator.Translator
import mct.extra.translator.ai.*
import mct.extra.translator.api.*
import mct.extra.translator.translate
import mct.gui.service.*
import mct.gui.service.core.writeAtomically
import mct.kit.TranslationMapping
import mct.kit.exportIntoPool
import mct.model.patch.ExtractionGroup
import mct.model.patch.ReplacementGroup
import mct.model.patch.replace
import mct.serializer.MCTJson
import mct.util.io.writeJson
import okio.Path.Companion.toPath

context(_: EnvHolder)
private fun replaced(
    groups: List<ExtractionGroup>,
    mapping: TranslationMapping,
    dataVersion: Int?,
): List<ReplacementGroup> {
    return context(mct.VersionHolder.of(dataVersion ?: Int.MAX_VALUE)) {
        groups.replace(mapping)
    }
}

class WorkerAi(override val env: Env) : EnvHolder {
    private var client: OpenAI? = null
    private var call: ChatCompletionCall? = null

    suspend fun install(settings: AiSettings) {
        if (settings.token.isBlank()) return
        if (client == null) replace(createOpenAIClient(settings.apiUrl, settings.token))
        configure(settings)
    }

    suspend fun configure(settings: AiSettings) {
        val openai = client ?: return
        val created = either {
            ChatCompletionCall(
                client = openai,
                model = settings.model,
                useStreamApi = settings.useStreamApi,
                strict = false,
                temperature = settings.temperature,
            )
        }
        val installed = created.getOrNull()
        if (installed != null) call = installed
        else logger.warning { "切换模型失败: ${created.leftOrNull()?.message}" }
    }

    suspend fun probe(settings: AiSettings): AiProbeResult {
        if (settings.token.isBlank()) return AiProbeResult()
        return withContext(Dispatchers.Default) {
            val probe = createOpenAIClient(settings.apiUrl, settings.token)
            val models = runCatching { probe.models().map { it.id.id }.sorted() }.onFailure {
                if (it is CancellationException) {
                    ensureActive()
                }
            }.getOrDefault(emptyList())
            replace(probe)
            AiProbeResult(models, if (models.isEmpty()) "无法获取模型列表，仍按当前配置连接" else null)
        }
    }

    suspend fun optimize(request: OptimizePromptRequest): String {
        install(request.ai)
        val active = call ?: error("请先在 API 设置中连接")
        return either { active.optimizePrompt(request.prompt) }
            .fold({ e -> error(e.message) }, { it })
    }

    suspend fun translate(request: TranslateRequest) {
        install(request.ai)
        val [groups, existingTerms, caches] = withContext(Dispatchers.Default) {
            val groups = MCTJson.decodeFromString<List<ExtractionGroup>>(
                fs.read(request.input.toPath()) { readUtf8() },
            )
            logger.info { "已加载 ${groups.size} 个提取分组" }

            val terms = request.termPath?.takeIf { fs.exists(it.toPath()) }?.let { path ->
                MCTJson.decodeFromString<TermTable>(fs.read(path.toPath()) { readUtf8() }).also {
                    logger.info { "已加载 ${it.size} 个已有术语" }
                }
            } ?: emptyMap()

            val caches = request.cachesPath?.takeIf { fs.exists(it.toPath()) }?.let { path ->
                MCTJson.decodeFromString<TranslationMapping>(fs.read(path.toPath()) { readUtf8() }).also {
                    logger.info { "已加载 ${it.size} 个已有映射" }
                }
            } ?: emptyMap()

            Triple(groups, terms, caches)
        }

        if (request.output.isBlank() || request.mappingOutput.isBlank() ||
            (request.engine == "ai" && request.termOutput.isBlank())
        ) {
            error("输出路径不能为空（替换文件、映射文件与术语表）")
        }

        val translator = translatorFor(request, existingTerms)
        val onCancel: OnTranslationCancel = { terms, salvaged ->
            val mapping = caches + salvaged
            writeJsonTo(request.mappingOutput, mapping, request.prettyOutput)
            logger.info { "已保存 ${mapping.size} 条部分映射到 ${request.mappingOutput}" }
            if (request.engine == "ai") {
                writeJsonTo(request.termOutput, terms, request.prettyOutput)
                logger.info { "已保存 ${terms.size} 条术语到 ${request.termOutput}" }
            }
        }

        try {
            val mapping = either {
                caches + translator.translate(
                    groups,
                    caches,
                    concurrentByKind = request.api.concurrentByKind,
                    onCancel = onCancel,
                )
            }.fold({ error -> throw IllegalStateException(error.message) }, { it })
            val replacements = replaced(groups, mapping, request.dataVersion)
            writeJsonTo(request.output, replacements, request.prettyOutput)
            writeJsonTo(request.mappingOutput, mapping, request.prettyOutput)
            logger.info { "替换文件已写入: ${request.output}" }
            logger.info { "映射文件已写入: ${request.mappingOutput}" }
            if (request.engine == "ai") {
                writeJsonTo(request.termOutput, translator.terms, request.prettyOutput)
                logger.info { "新发现 ${translator.terms.size - existingTerms.size} 个术语" }
                logger.info { "术语表已写入: ${request.termOutput}" }
            }
            logger.info { "完成。" }
        } catch (e: CancellationException) {
            throw e
        } finally {
            if (request.engine != "ai") runCatching { translator.close() }
        }
    }

    suspend fun extractTerms(request: TermExtractRequest) {
        install(request.ai)
        val groups = withContext(Dispatchers.Default) {
            MCTJson.decodeFromString<List<ExtractionGroup>>(
                fs.read(request.input.toPath()) { readUtf8() },
            ).also { logger.info { "已加载 ${it.size} 个提取分组" } }
        }
        val existingTerms = request.termPath?.takeIf { fs.exists(it.toPath()) }?.let { path ->
            MCTJson.decodeFromString<TermTable>(fs.read(path.toPath()) { readUtf8() }).also {
                logger.info { "已加载 ${it.size} 个已有术语" }
            }
        } ?: emptyMap()

        val active = call ?: error("没有 API 连接，请先在设置中配置")
        val pool = withContext(Dispatchers.Default) { groups.exportIntoPool(simply = false) }
        logger.info { "共 ${pool.size} 个待提取文本" }

        val extractor = TermExtractor(
            call = active,
            tokenThreshold = request.ai.tokenThreshold,
            prompts = TermExtractionPrompts(
                targetLanguage = request.targetLanguage,
                literatureStyle = request.literatureStyle,
                mapInfo = request.mapInfo,
                extraPrompts = request.extraPrompts,
            ),
            concurrency = request.ai.concurrency,
            defaultTerms = existingTerms,
        )

        val terms = either {
            extractor.extract(pool) { partial ->
                writeJsonTo(request.output, partial, request.ai.prettyOutput)
                logger.info { "提取被取消，已保存 ${partial.size} 条术语: ${request.output}" }
            }
        }
        terms.fold(
            { error -> error("提取失败: ${error.message}") },
            { result ->
                writeJsonTo(request.output, result, request.ai.prettyOutput)
                logger.info { "提取了 ${result.size} 条术语（新增 ${result.size - existingTerms.size}）" }
                logger.info { "术语表已写入: ${request.output}" }
                logger.info { "完成。" }
            },
        )
    }

    fun close() {
        val _ = runCatching { client?.close() }
        client = null
        call = null
    }

    private fun replace(created: OpenAI) {
        val previous = client
        client = created
        call = null
        if (previous !== created) {
            val _ = runCatching { previous?.close() }
        }
    }

    private fun translatorFor(request: TranslateRequest, terms: TermTable): Translator =
        when (request.engine) {
            "api" -> {
                val kind = request.api.kind
                val maxRetry = request.api.maxRetry.toIntOrNull()?.coerceAtLeast(1) ?: Translator.MAX_RETRY_COUNT
                val source = request.api.sourceLanguage.ifBlank { null }
                val url = request.api.url.ifBlank { defaultApiUrl(kind).orEmpty() }.trimEnd('/')
                val target = request.api.targetLanguage
                val api = when (kind) {
                    "mtran_server" -> MTranServerTranslation(
                        apiUrl = url,
                        token = request.api.token.ifBlank { null },
                        maxRetry = maxRetry,
                        sourceLanguage = source,
                        targetLanguage = target,
                    )

                    "google" -> GoogleTranslation(
                        apiKey = request.api.token,
                        apiUrl = url,
                        maxRetry = maxRetry,
                        sourceLanguage = source,
                        targetLanguage = target,
                    )

                    "ajax_google" -> AjaxGoogleTranslation(
                        apiUrl = url,
                        maxRetry = maxRetry,
                        sourceLanguage = source,
                        targetLanguage = target,
                    )

                    "microsoft" -> MicrosoftTranslation(
                        maxRetry = maxRetry,
                        sourceLanguage = source,
                        targetLanguage = target,
                    )

                    "azure" -> AzureTranslation(
                        subscriptionKey = request.api.token,
                        region = request.api.region.ifBlank { null },
                        apiUrl = url,
                        maxRetry = maxRetry,
                        sourceLanguage = source,
                        targetLanguage = target,
                    )

                    "deepl" -> DeeplTranslation(
                        authKey = request.api.token,
                        maxRetry = maxRetry,
                        sourceLanguage = source,
                        targetLanguage = target,
                    )

                    "youdao" -> YoudaoTranslation(
                        appId = request.api.appId,
                        appKey = request.api.token,
                        apiUrl = url,
                        maxRetry = maxRetry,
                        sourceLanguage = source,
                        targetLanguage = target,
                    )

                    "baidu" -> BaiduTranslation(
                        appId = request.api.appId,
                        appKey = request.api.token,
                        apiUrl = url,
                        maxRetry = maxRetry,
                        sourceLanguage = source,
                        targetLanguage = target,
                    )

                    "alibaba" -> AlibabaTranslation(
                        accessKeyId = request.api.appId,
                        accessKeySecret = request.api.token,
                        maxRetry = maxRetry,
                        sourceLanguage = source,
                        targetLanguage = target,
                    )

                    else -> error("未知 API 类型: $kind")
                }
                ApiTranslator(api, env)
            }

            else -> {
                val active = call ?: error("没有 API 连接，请先在设置中配置")
                LLMTranslator(
                    call = active,
                    defaultTerms = terms,
                    customizedPrompts = LLMTranslationPrompts(
                        literatureStyle = request.literatureStyle,
                        targetLanguage = request.targetLanguage,
                        handleGradientAggressively = request.handleGradientAggressively,
                        mapInfo = request.mapInfo,
                        extraPrompts = request.extraPrompts,
                        staticChecking = request.staticChecking,
                    ),
                    tokenThreshold = request.ai.tokenThreshold,
                    concurrency = request.ai.concurrency,
                )
            }
        }

    private inline fun <reified T : Any> writeJsonTo(path: String, data: T, pretty: Boolean) {
        writeAtomically(fs, path.toPath()) { temp -> temp.writeJson(data, pretty = pretty) }
    }
}

private fun defaultApiUrl(kind: String): String? = when (kind) {
    "mtran_server" -> "http://127.0.0.1:8989"
    "google" -> "https://translate-pa.googleapis.com"
    "ajax_google" -> "https://translate.googleapis.com"
    "azure" -> "https://api.cognitive.microsofttranslator.com"
    "youdao" -> "https://openapi.youdao.com/v2/api"
    "baidu" -> "https://fanyi-api.baidu.com/api/trans/vip/translate"
    else -> null
}

