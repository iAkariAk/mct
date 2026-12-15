package mct.gui.services

import arrow.core.raise.either
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import mct.*
import mct.cli.NotifierHooks
import mct.cli.cmd.project.ProjectConfig
import mct.extra.ai.AiSign
import mct.extra.ai.ChatCompletionCall
import mct.extra.ai.createOpenAIClient
import mct.extra.download.downloadOfficialLang
import mct.extra.translator.ai.TranslateSign
import mct.extra.translator.ai.optimizePrompt
import mct.gui.model.*
import mct.gui.platform.ioDispatcher
import mct.gui.platform.platformFileSystem
import mct.gui.service.*
import mct.gui.service.core.*
import mct.map.MapFile
import okio.Path.Companion.toPath
import mct.gui.service.core.extract as extractWorld

/** In-process backend: the same calls the desktop/Android GUI always made, now behind [GuiBackend]. */
class DirectGuiBackend(
    private val onEvent: (BackendEvent) -> Unit,
) : GuiBackend, EnvHolder {
    private val clientManager = ClientManager()

    private fun onTranslation(sign: TranslateSign) {
        if (sign is TranslateSign.Progress) onEvent(BackendEvent.Progress(sign.progress))
    }

    private fun onAi(sign: AiSign) {
        when (sign) {
            is AiSign.ConsumeToken -> onEvent(BackendEvent.Tokens(sign.count))
            is AiSign.Reasoning -> onEvent(BackendEvent.Reasoning(sign.reasoningContent, sign.id, sign.terminated))
        }
    }

    override val env = Env(
        fs = platformFileSystem,
        logger = GuiLogger { entry ->
            onEvent(BackendEvent.Log(entry.level?.ordinal ?: -1, entry.message))
        },
        notifier = Notifier {
            on<TranslateSign> { onTranslation(it) }
            on<AiSign> { onAi(it) }
        },
    )

    init {
        NotifierHooks.onTranslateSign { onTranslation(it) }
        NotifierHooks.onAiSign { onAi(it) }
    }

    private suspend fun <T> io(block: suspend () -> T): T = withContext(ioDispatcher) { block() }

    override suspend fun extract(request: ExtractRequest): ExtractSummary =
        io { extractWorld(request) }

    override suspend fun backfill(request: BackfillRequest) {
        val (input, replacements, mode) = request
        runBackfill(env, input, replacements, mode)
    }

    override suspend fun createPatch(request: PatchCreateRequest) {
        createPatchFile(
            input = request.input,
            mappingPath = request.mapping,
            output = request.output,
            kind = PatchKind.entries.first { it.value.name == request.kind },
            format = patchFormatOf(request.format),
            validation = request.validation,
            patterns = request.patterns.toPatternState(),
        )
    }

    override suspend fun applyPatch(request: PatchApplyRequest) {
        applyPatchFile(
            input = request.input,
            patchPath = request.patch,
            format = patchFormatOf(request.format),
            strategy = PatchStrategy.entries.first { it.name == request.strategy },
        )
    }

    override suspend fun translate(request: TranslateRequest) {
        installAi(request.ai)
        val result = either {
            runTranslation(
                clientManager = clientManager,
                input = request.input,
                output = request.output,
                mappingOutput = request.mappingOutput,
                termOutput = request.termOutput,
                termPath = request.termPath,
                cachesPath = request.cachesPath,
                literatureStyle = request.literatureStyle,
                targetLanguage = request.targetLanguage,
                handleGradientAggressively = request.handleGradientAggressively,
                mapInfo = request.mapInfo,
                extraPrompts = request.extraPrompts,
                staticChecking = request.staticChecking,
                dataVersion = request.dataVersion,
                engine = TranslationEngine.valueOf(request.engine.replaceFirstChar(Char::uppercase)),
                api = request.api.toState(),
                concurrency = request.api.concurrency,
            )
        }
        result.fold({ error -> throw IllegalStateException(error.message) }, { })
    }

    override suspend fun extractTerms(request: TermExtractRequest) {
        installAi(request.ai)
        runTermExtraction(
            clientManager = clientManager,
            input = request.input,
            output = request.output,
            termPath = request.termPath,
            targetLanguage = request.targetLanguage,
            literatureStyle = request.literatureStyle,
            mapInfo = request.mapInfo,
            extraPrompts = request.extraPrompts,
        )
    }

    override suspend fun cancelActive() = Unit

    override suspend fun probeAi(settings: AiSettings): AiProbeResult {
        if (settings.token.isBlank()) return AiProbeResult()
        val client = withContext(ioDispatcher) {
            createOpenAIClient(settings.apiUrl, settings.token)
        }
        val models = withContext(ioDispatcher) {
            runCatching { client.listModels() }.onFailure {
                if (it is CancellationException) {
                    ensureActive()
                }
            }.getOrDefault(emptyList())
        }
        synchronizedInstall(client)
        return AiProbeResult(models, if (models.isEmpty()) "无法获取模型列表，仍按当前配置连接" else null)
    }

    override suspend fun configureAi(settings: AiSettings) {
        if (settings.token.isBlank()) return
        val existing = clientManager.openAIClient ?: return
        val call = either {
            ChatCompletionCall(
                client = existing,
                model = settings.model,
                useStreamApi = settings.useStreamApi,
                strict = false,
                temperature = settings.temperature,
            )
        }
        call.onLeft { logger.log(LoggerLevel.Warning, "切换模型失败: ${it.message}") }
        call.getOrNull()?.let { clientManager.chatCompletionCall = it }
    }

    override suspend fun optimizePrompt(request: OptimizePromptRequest): String {
        installAi(request.ai)
        val call = clientManager.chatCompletionCall ?: error("请先在 API 设置中连接")
        return either { call.optimizePrompt(request.prompt) }
            .fold({ e -> error(e.message) }, { it })
    }

    override suspend fun closeAi() {
        withContext(NonCancellable) {
            val _ = runCatching { clientManager.openAIClient?.close() }
            clientManager.openAIClient = null
            clientManager.chatCompletionCall = null
        }
    }

    override suspend fun convert(request: ConvertRequest) = convertFormats(request)

    override suspend fun exportSnbt(request: ExportSnbtRequest) {
        runExportSnbt(request.input, request.output)
    }

    override suspend fun pointerTest(request: PointerTestRequest): Boolean =
        runPointerTest(request.kind, request.patternPath, request.noBuiltin, request.pointer)

    override suspend fun flattenPool(request: FlattenPoolRequest) = io {
        flattenPool(request.input, request.output, request.kind, request.simply, GuiSettings.prettyOutput)
    }

    override suspend fun unflattenPool(request: UnflattenPoolRequest) = io {
        unflattenPool(request.input, request.mapping, request.output, request.dataVersion, GuiSettings.prettyOutput)
    }

    override suspend fun generateMtlx(request: GenerateMtlxRequest) = io {
        generateMtlx(request.pool, request.output, MtlxSource.valueOf(request.source) == MtlxSource.Mapping)
    }

    override suspend fun translateMtlx(request: TranslateMtlxRequest) = io {
        translateMtlx(request.mtlx, request.pool, request.output, GuiSettings.prettyOutput)
    }

    override suspend fun replaceAll(request: ReplaceAllRequest) = io {
        replaceAll(request.input, request.output, request.replacement, request.dataVersion, GuiSettings.prettyOutput)
    }

    override suspend fun exportSchema(request: ExportSchemaRequest) = io {
        exportSchema(request.kind, request.output, GuiSettings.prettyOutput)
    }

    override suspend fun testCommandPatterns(request: CommandTestRequest) = io {
        commandTest(request.input, request.patterns)
            .joinToString("\n") { [text, start, end] -> "[$start, $end) $text" }
            .ifBlank { "未匹配到可提取文本。" }
    }

    override suspend fun inspectPattern(request: PatternInspectRequest) = io {
        inspectPattern(request.patterns)
    }

    override suspend fun downloadOfficialLanguages(request: OfficialLangRequest) = io {
        require(request.concurrency in 1..64) { "下载并发数应在 1 到 64 之间" }
        either {
            downloadOfficialLang(request.version, request.output.toPath(), request.concurrency)
        }.fold({ error(it.message) }, {})
    }

    override suspend fun combineOfficialLanguages(request: CombineLangRequest) = io {
        combineLanguages(request.source, request.target, request.output, GuiSettings.prettyOutput)
    }

    override suspend fun loadMap(path: String): MapFile = readMapFile(path)

    override suspend fun saveMap(path: String, mapFile: MapFile) {
        writeMapFile(path, mapFile)
    }

    override suspend fun writeMapImage(path: String, bytes: ByteArray) {
        writeMapImageFile(path, bytes)
    }

    override suspend fun readBytes(path: String): ByteArray = io { mct.gui.service.core.readBytes(path) }

    override suspend fun initProject(request: ProjectInitRequest): String = initialiseProject(
        request.directory,
        request.name,
        request.source,
        ProjectTranslationEngine.entries.first { it.key == request.engine },
    )

    override suspend fun runProjectAction(request: ProjectActionRequest) {
        val action = ProjectAction.entries.firstOrNull { it.name.lowercase() == request.action }
            ?: error("未知项目操作: ${request.action}")
        val root = requireProjectRoot(request.directory)
        runCliCommand(listOf("project", action.name.lowercase(), "--project-dir", root))
    }

    override suspend fun readProjectConfig(directory: String): ProjectConfig =
        io { readProjectConfigFile(env, requireProjectRoot(directory).toPath()) }

    override suspend fun writeProjectConfig(request: ProjectConfigWriteRequest) {
        io {
            writeProjectConfigFile(env, requireProjectRoot(request.directory).toPath(), request.config)
        }
    }

    override suspend fun readProjectMappings(request: ProjectTextRequest): List<TextEntry> =
        readProjectMappings(request.directory, request.path).map { TextEntry(it.source, it.target) }

    override suspend fun readProjectTerms(request: ProjectTextRequest): List<TextEntry> =
        readProjectTerms(request.directory, request.path).map { TextEntry(it.source, it.target) }

    override suspend fun readProjectMissing(directory: String): List<TextEntry> =
        readProjectMissingFile(directory).map { TextEntry(it.source, it.target) }

    override suspend fun writeProjectMappings(request: ProjectWriteRequest) {
        writeProjectMappings(
            request.directory,
            request.path,
            request.entries.map { ProjectTextEntry(it.source, it.target) },
            request.pretty,
        )
    }

    override suspend fun writeProjectTerms(request: ProjectWriteRequest) {
        writeProjectTerms(
            request.directory,
            request.path,
            request.entries.map { ProjectTextEntry(it.source, it.target) },
            request.pretty,
        )
    }

    override fun close() {
        val _ = runCatching { clientManager.openAIClient?.close() }
    }

    private suspend fun installAi(settings: AiSettings) {
        if (settings.token.isBlank()) return
        val current = clientManager.openAIClient
        if (current == null) {
            val client = withContext(ioDispatcher) {
                createOpenAIClient(settings.apiUrl, settings.token)
            }
            synchronizedInstall(client)
        }
        configureAi(settings)
    }

    private fun synchronizedInstall(client: com.aallam.openai.client.OpenAI) {
        val previous = clientManager.openAIClient
        clientManager.openAIClient = client
        clientManager.chatCompletionCall = null
        if (previous !== client) {
            val _ = runCatching { previous?.close() }
        }
    }
}

private fun patchFormatOf(value: String): PatchFormat =
    PatchFormat.entries.first { it.name.lowercase() == value }

private fun PatternSnapshot.toPatternState(): MCTPatternState =
    MCTPatternState(
        entries.entries.associate { [slot, entry] ->
            MCTPatternSlot.valueOf(slot.name) to
                    MCTPatternEntry(entry.path, entry.useBuiltin, entry.filtering)
        },
    )

private fun ApiTranslateSettings.toState() = ApiTranslateState(
    kind = TranslationApiKind.entries.first { it.key == kind },
    url = url,
    token = token,
    appId = appId,
    region = region,
    sourceLanguage = sourceLanguage,
    targetLanguage = targetLanguage,
    maxRetry = maxRetry,
)

