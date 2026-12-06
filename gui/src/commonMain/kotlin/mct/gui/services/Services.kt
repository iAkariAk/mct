package mct.gui.services

import arrow.core.raise.Raise
import arrow.core.raise.either
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import mct.*
import mct.cext.backfillCext
import mct.cext.extractByCext
import mct.dp.backfillDatapack
import mct.dp.extractFromDatapack
import mct.extra.ai.ChatCompletionCallError
import mct.extra.ai.TOKEN_COUNT_THRESHOLD
import mct.extra.translator.OnTranslationCancel
import mct.extra.translator.TranslationError
import mct.extra.translator.Translator
import mct.extra.translator.ai.*
import mct.extra.translator.api.*
import mct.extra.translator.translate
import mct.gui.model.*
import mct.gui.platform.ioDispatcher
import mct.gui.util.setting
import mct.gui.util.writeAtomically
import mct.kit.TranslationMapping
import mct.kit.exportIntoPool
import mct.kit.exportRegionSnbt
import mct.model.patch.*
import mct.pointer.DataPointer
import mct.pointer.DataPointerPattern
import mct.pointer.matches
import mct.region.backfillRegion
import mct.region.extractFromRegion
import mct.serializer.MCTJson
import mct.util.io.writeJson
import okio.Path.Companion.toPath


@Serializable
data class ApiSettings(
    val apiUrl: String = "",
    val model: String = "gpt-4o",
    val apiToken: String = "",
    val useStreamApi: Boolean = false,
    val tokenThreshold: Int = TOKEN_COUNT_THRESHOLD,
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

context(env: Env)
suspend fun runExtraction(
    input: String,
    output: String,
    mode: String,
    patterns: MCTPatternState,
) {
    withContext(ioDispatcher) {
        env.logger.info { "正在打开: $input" }
        val inputPath = input.toPath()

        if (mode == "cext" && patterns[MCTPatternSlot.Cext].path.isBlank()) {
            env.logger.error { "Cext 提取需要选择 Cext 规则 JSON" }
            return@withContext
        }

        @Suppress("UNCHECKED_CAST")
        val result = either {
            val workspace = MCTWorkspace(inputPath, env)
            val pattern = composePattern(patterns)
            when (mode) {
                "region" -> workspace.extractFromRegion(pattern).toList() as List<ExtractionGroup>
                "datapack" -> workspace.extractFromDatapack(pattern).toList() as List<ExtractionGroup>
                "cext" -> workspace.extractByCext(pattern).toList() as List<ExtractionGroup>
                else -> error("未知模式: $mode")
            }
        }

        result.fold(
            ifLeft = { env.logger.error { it.message } },
            ifRight = { groups ->
                val total = groups.sumOf { it.extractions.size }
                env.logger.info { "提取了 ${groups.size} 个分组, 共 $total 条文本" }
                writeOutputJson(output, groups)
                env.logger.info { "已写入: $output" }
                env.logger.info { "完成。" }
            }
        )
    }
}

// [dataVersion] is the source world's `DataVersion`: quoting a literal is version-sensitive, and `null` (unknown) is reported when quoting is needed.
context(env: Env, _: Raise<TranslationError>)
suspend fun runTranslation(
    clientManager: ClientManager,
    input: String,
    cachesPath: String?,
    output: String,
    mappingOutput: String,
    termOutput: String,
    termPath: String?,
    literatureStyle: String = LLMTranslationPrompts.literatureStyle,
    targetLanguage: String = LLMTranslationPrompts.targetLanguage,
    handleGradientAggressively: Boolean = LLMTranslationPrompts.handleGradientAggressively,
    mapInfo: MapInfo = LLMTranslationPrompts.mapInfo,
    extraPrompts: String? = LLMTranslationPrompts.extraPrompts,
    staticChecking: Boolean = LLMTranslationPrompts.staticChecking,
    dataVersion: Int? = null,
    concurrency: Int = GuiSettings.concurrency,
    onFailure: ((ChatCompletionCallError) -> Unit)? = null,
    onCancel: OnTranslationCancel = { _, _ -> },
    engine: TranslationEngine = TranslationEngine.Ai,
    api: ApiTranslateState = ApiTranslateState(),
) {
    env.logger.info { "正在加载提取结果: $input" }

    if (output.isBlank() || mappingOutput.isBlank() || (engine == TranslationEngine.Ai && termOutput.isBlank())) {
        env.logger.error { "输出路径不能为空（替换文件、映射文件与术语表）" }
        return
    }

    val [extractionGroups, existingTerms, caches] = withContext(ioDispatcher) {
        val json = env.fs.read(input.toPath()) { readUtf8() }
        val groups = MCTJson.decodeFromString<List<ExtractionGroup>>(json)
        env.logger.info { "已加载 ${groups.size} 个提取分组" }

        val terms: TermTable = if (termPath != null && env.fs.exists(termPath.toPath())) {
            val termJson = env.fs.read(termPath.toPath()) { readUtf8() }
            MCTJson.decodeFromString<TermTable>(termJson).also {
                env.logger.info { "已加载 ${it.size} 个已有术语" }
            }
        } else emptyMap()

        val caches = if (cachesPath != null && env.fs.exists(cachesPath.toPath())) {
            val cacheJson = env.fs.read(cachesPath.toPath()) { readUtf8() }
            MCTJson.decodeFromString<TranslationMapping>(cacheJson).also {
                env.logger.info { "已加载 ${it.size} 个已有术语" }
            }
        } else emptyMap()

        Triple(groups, terms, caches)
    }

    when (engine) {
        TranslationEngine.Ai -> Unit
        TranslationEngine.Api -> if (
            api.targetLanguage.isBlank() ||
            (api.kind.requiresUrl && api.url.isBlank()) ||
            (api.kind.requiresToken && api.token.isBlank()) ||
            (api.kind.requiresAppId && api.appId.isBlank())
        ) {
            env.logger.error { "API 翻译缺少必要配置" }
            return
        }
    }

    env.logger.info { "使用「${engine.label}」开始翻译" }

    val translator: Translator = when (engine) {
        TranslationEngine.Ai -> {
            val call = clientManager.chatCompletionCall
            if (call == null) {
                onFailure?.invoke(ChatCompletionCallError.UnvalidatedApi("没有 API 连接，请先在设置中配置"))
                return
            }
            LLMTranslator(
                call = call,
                defaultTerms = existingTerms,
                customizedPrompts = LLMTranslationPrompts(
                    literatureStyle = literatureStyle,
                    targetLanguage = targetLanguage,
                    handleGradientAggressively = handleGradientAggressively,
                    mapInfo = mapInfo,
                    extraPrompts = extraPrompts,
                    staticChecking = staticChecking,
                ),
                tokenThreshold = GuiSettings.tokenThreshold,
                concurrency = concurrency,
            )
        }

        TranslationEngine.Api -> {
            val maxRetry = api.maxRetry.toIntOrNull()?.coerceAtLeast(1) ?: Translator.MAX_RETRY_COUNT
            val source = api.sourceLanguage.ifBlank { null }
            val url = api.url.ifBlank { api.kind.defaultUrl.orEmpty() }.trimEnd('/')
            val apiTranslator = when (api.kind) {
                TranslationApiKind.MTranServer -> MTranServerTranslation(
                    apiUrl = url,
                    token = api.token.ifBlank { null },
                    maxRetry = maxRetry,
                    sourceLanguage = source,
                    targetLanguage = api.targetLanguage,
                )

                TranslationApiKind.Google -> GoogleTranslation(
                    apiKey = api.token,
                    apiUrl = url,
                    maxRetry = maxRetry,
                    sourceLanguage = source,
                    targetLanguage = api.targetLanguage,
                )

                TranslationApiKind.AjaxGoogle -> AjaxGoogleTranslation(
                    apiUrl = url,
                    maxRetry = maxRetry,
                    sourceLanguage = source,
                    targetLanguage = api.targetLanguage,
                )

                TranslationApiKind.Microsoft -> MicrosoftTranslation(
                    maxRetry = maxRetry,
                    sourceLanguage = source,
                    targetLanguage = api.targetLanguage,
                )

                TranslationApiKind.Azure -> AzureTranslation(
                    subscriptionKey = api.token,
                    region = api.region.ifBlank { null },
                    apiUrl = url,
                    maxRetry = maxRetry,
                    sourceLanguage = source,
                    targetLanguage = api.targetLanguage,
                )

                TranslationApiKind.DeepL -> DeeplTranslation(
                    authKey = api.token,
                    maxRetry = maxRetry,
                    sourceLanguage = source,
                    targetLanguage = api.targetLanguage,
                )

                TranslationApiKind.Youdao -> YoudaoTranslation(
                    appId = api.appId,
                    appKey = api.token,
                    apiUrl = url,
                    maxRetry = maxRetry,
                    sourceLanguage = source,
                    targetLanguage = api.targetLanguage,
                )

                TranslationApiKind.Baidu -> BaiduTranslation(
                    appId = api.appId,
                    appKey = api.token,
                    apiUrl = url,
                    maxRetry = maxRetry,
                    sourceLanguage = source,
                    targetLanguage = api.targetLanguage,
                )

                TranslationApiKind.Alibaba -> AlibabaTranslation(
                    accessKeyId = api.appId,
                    accessKeySecret = api.token,
                    maxRetry = maxRetry,
                    sourceLanguage = source,
                    targetLanguage = api.targetLanguage,
                )
            }
            ApiTranslator(apiTranslator, env)
        }
    }

    val wrappedOnCancel: OnTranslationCancel = { terms, salvaged ->
        val written = runCatching {
            val salvaged = caches + salvaged
            writeOutputJson(mappingOutput, salvaged)
            env.logger.info { "已保存 ${salvaged.size} 条部分映射到 $mappingOutput" }
            if (engine == TranslationEngine.Ai) {
                writeOutputJson(termOutput, terms)
                env.logger.info { "已保存 ${terms.size} 条术语到 $termOutput" }
            }
        }
        // The only artifact of a cancelled run: a failed write must be reported, not hidden behind the caller's "saved" claim.
        written.onFailure { error ->
            env.logger.error { "取消时写入部分结果失败: ${error.message}" }
        }
        if (written.isSuccess) onCancel(terms, salvaged)
    }

    withContext(ioDispatcher) {
        try {
            val mapping = caches + translator.translate(
                extractionGroups,
                caches,
                concurrentByKind = GuiSettings.concurrentByKind,
                onCancel = wrappedOnCancel
            )
            val replacements = context(dataVersion?.let { VersionHolder.of(it) } ?: VersionHolder.None) {
                extractionGroups.replace(mapping)
            }

            writeOutputJson(output, replacements)
            writeOutputJson(mappingOutput, mapping)

            env.logger.info { "替换文件已写入: $output" }
            env.logger.info { "映射文件已写入: $mappingOutput" }
            if (engine == TranslationEngine.Ai) {
                writeOutputJson(termOutput, translator.terms)
                env.logger.info { "新发现 ${translator.terms.size - existingTerms.size} 个术语" }
                env.logger.info { "术语表已写入: $termOutput" }
            }
            env.logger.info { "完成。" }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            env.logger.error { "翻译未完成，输出写入失败: ${e.message}" }
            env.logger.error { e.stackTraceToString() }
        } finally {
            // The AI engine's client is owned by the client manager and reused by later runs; only self-contained translators may close theirs.
            if (engine != TranslationEngine.Ai) {
                val _ = runCatching { translator.close() }
            }
        }
    }
}

// Written atomically (see [writeAtomically]): a failure — no space, dropped network drive, serialization error — leaves the previous, often paid-to-produce output untouched.
context(env: Env)
private inline fun <reified T : Any> writeOutputJson(path: String, data: T) {
    writeAtomically(env.fs, path.toPath()) { temp ->
        temp.writeJson(data, pretty = GuiSettings.prettyOutput)
    }
}

suspend fun runBackfill(
    env: Env,
    input: String,
    replacementsFile: String,
    mode: String,
) {
    withContext(ioDispatcher) {
        env.logger.info { "正在打开存档: $input" }
        env.logger.info { "正在加载替换文件: $replacementsFile" }

        val json = env.fs.read(replacementsFile.toPath()) { readUtf8() }
        val all = MCTJson.decodeFromString<List<ReplacementGroup>>(json)
        env.logger.info { "已加载 ${all.size} 个替换分组" }

        val inputPath = input.toPath()

        val openResult = either {
            MCTWorkspace(inputPath, env)
        }

        openResult.fold(
            ifLeft = { env.logger.error { it.message } },
            ifRight = { workspace ->
                when (mode) {
                    "region" -> {
                        val groups = all.filterIsInstance<RegionReplacementGroup>()
                        if (groups.isEmpty()) {
                            reportNothingToBackfill(env, "Region", all.size)
                            return@fold
                        }
                        env.logger.info { "正在回填 ${groups.size} 个 Region 替换分组..." }
                        val result = either<MCTError, Unit> {
                            workspace.backfillRegion(groups)
                        }
                        result.fold(
                            ifLeft = { env.logger.error { it.message } },
                            ifRight = { env.logger.info { "Region 回填完成。" } }
                        )
                    }

                    "datapack" -> {
                        val groups = all.filterIsInstance<DatapackReplacementGroup>()
                        if (groups.isEmpty()) {
                            reportNothingToBackfill(env, "Datapack", all.size)
                            return@fold
                        }
                        env.logger.info { "正在回填 ${groups.size} 个 Datapack 替换分组..." }
                        try {
                            workspace.backfillDatapack(groups)
                            env.logger.info { "Datapack 回填完成。" }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            env.logger.error { e.message ?: "未知错误" }
                        }
                    }

                    "cext" -> {
                        val groups = all.filterIsInstance<CextReplacementGroup>()
                        if (groups.isEmpty()) {
                            reportNothingToBackfill(env, "Cext", all.size)
                            return@fold
                        }
                        env.logger.info { "正在回填 ${groups.size} 个 Cext 替换分组..." }
                        try {
                            workspace.backfillCext(groups)
                            env.logger.info { "Cext 回填完成。" }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            env.logger.error { e.message ?: "未知错误" }
                        }
                    }

                    else -> env.logger.error { "未知模式 $mode" }
                }
            }
        )
    }
}

// The replacements file is a polymorphic list tied to the extract mode: a mismatched backfill mode applies zero groups yet still reports completion.
private fun reportNothingToBackfill(env: Env, mode: String, total: Int) {
    if (total == 0) {
        env.logger.error { "替换文件里没有任何替换分组，请先创建替换文件" }
    } else {
        env.logger.error {
            "替换文件里没有 $mode 分组（共 $total 个分组，属于其它模式）；" +
                    "请把回填模式改成与提取时一致的模式"
        }
    }
}

context(env: Env)
suspend fun runTermExtraction(
    clientManager: ClientManager,
    input: String,
    output: String,
    termPath: String?,
    targetLanguage: String = LLMTranslationPrompts.targetLanguage,
    literatureStyle: String = LLMTranslationPrompts.literatureStyle,
    mapInfo: MapInfo = LLMTranslationPrompts.mapInfo,
    extraPrompts: String? = LLMTranslationPrompts.extraPrompts,
    onFailure: (String) -> Unit = {},
    onCancel: OnTermExtractCancel = {},
) {
    env.logger.info { "正在加载提取结果: $input" }

    val [extractionGroups, existingTerms] = withContext(ioDispatcher) {
        val json = env.fs.read(input.toPath()) { readUtf8() }
        val groups = MCTJson.decodeFromString<List<ExtractionGroup>>(json)
        env.logger.info { "已加载 ${groups.size} 个提取分组" }

        val terms: TermTable = if (termPath != null && env.fs.exists(termPath.toPath())) {
            val termJson = env.fs.read(termPath.toPath()) { readUtf8() }
            MCTJson.decodeFromString<TermTable>(termJson).also {
                env.logger.info { "已加载 ${it.size} 个已有术语" }
            }
        } else emptyMap()

        groups to terms
    }

    val call = clientManager.chatCompletionCall
    if (call == null) {
        // Same contract as `runTranslation`: surface a sentence the panel can show, not just a console line the operator may miss.
        env.logger.error { "没有 API 连接，请先在设置中配置" }
        onFailure("没有 API 连接，请先在 AI 翻译页配置 API 地址与密钥")
        return
    }

    val textPool = withContext(Dispatchers.Default) {
        extractionGroups.exportIntoPool(simply = false)
    }
    env.logger.info { "共 ${textPool.size} 个待提取文本" }

    val extractor = TermExtractor(
        call = call,
        tokenThreshold = GuiSettings.tokenThreshold,
        prompts = TermExtractionPrompts(
            targetLanguage = targetLanguage,
            literatureStyle = literatureStyle,
            mapInfo = mapInfo,
            extraPrompts = extraPrompts,
        ),
        concurrency = GuiSettings.concurrency,
        defaultTerms = existingTerms,
    )

    withContext(ioDispatcher) {
        try {
            val result = either {
                extractor.extract(textPool) { partialTerms ->
                    // Report only what was actually written; claiming success over a failed write sends the user away believing terms they do not have on disk.
                    runCatching { writeOutputJson(output, partialTerms) }.fold(
                        onSuccess = {
                            env.logger.info { "提取被取消，已保存 ${partialTerms.size} 条术语: $output" }
                        },
                        onFailure = { e ->
                            env.logger.error { "提取被取消，但写入部分术语失败: ${e.message}" }
                        },
                    )
                    onCancel(partialTerms)
                }
            }

            result.fold(
                ifLeft = { error -> env.logger.error { "提取失败: ${error.message}" } },
                ifRight = { terms ->
                    val newTerms = terms.size - existingTerms.size
                    writeOutputJson(output, terms)
                    env.logger.info { "提取了 ${terms.size} 条术语（新增 $newTerms）" }
                    env.logger.info { "术语表已写入: $output" }
                    env.logger.info { "完成。" }
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            env.logger.error { e.stackTraceToString() }
        }
    }
}

context(env: Env)
suspend fun runPointerTest(
    kind: String,
    patternPath: String?,
    noBuiltin: Boolean,
    pointerStr: String,
): Boolean = withContext(ioDispatcher) {
    // Same merge as `composePattern`: builtins first, then the custom file, unless builtins are off.
    val extra = readPatternJson<List<DataPointerPattern>>(env, patternPath.orEmpty()).orEmpty()
    val patterns = if (noBuiltin) extra else builtinPointers(kind) + extra

    val result = decodePointerSafely(pointerStr, patterns)
    env.logger.info { "Pointer 测试: $pointerStr → $result (kind=$kind, patterns=${patterns.size})" }
    result
}

private fun decodePointerSafely(pointerStr: String, patterns: List<DataPointerPattern>): Boolean = try {
    val pointer = MCTJson.decodeFromString<DataPointer>(MCTJson.encodeToString(pointerStr))
    pointer.matches(patterns)
} catch (_: Exception) {
    false
}

context(env: Env)
suspend fun runExportSnbt(
    input: String,
    output: String,
) {
    withContext(ioDispatcher) {
        env.logger.info { "正在打开存档: $input" }
        val inputPath = input.toPath()
        val outputPath = output.toPath()

        either {
            MCTWorkspace(inputPath, env)
        }.fold(
            ifLeft = { env.logger.error { it.message } },
            ifRight = { workspace ->
                env.logger.info { "正在导出 SNBT 到: $output" }
                workspace.exportRegionSnbt(outputPath)
                env.logger.info { "SNBT 导出完成。" }
            }
        )
    }
}
