@file:OptIn(ExperimentalWasmJsInterop::class)

package mct.gui.service.web

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import mct.cli.cmd.project.ProjectConfig
import mct.gui.service.*
import mct.map.MapFile

class WebGuiBackend(
    private val record: (String, List<DirectoryEntry>) -> Unit,
    private val onEvent: (BackendEvent) -> Unit,
) : GuiBackend<MapFile> {
    private suspend inline operator fun <reified I, reified O> RpcInvocation<I, O>.invoke(input: I): O =
        WorkerClient.call(this, input, onEvent)

    override suspend fun extract(request: ExtractRequest): ExtractSummary =
        RpcInvocations.extract(request)

    override suspend fun backfill(request: BackfillRequest) =
        RpcInvocations.backfill(request)

    override suspend fun createPatch(request: PatchCreateRequest) =
        RpcInvocations.createPatch(request)

    override suspend fun applyPatch(request: PatchApplyRequest) =
        RpcInvocations.applyPatch(request)

    override suspend fun translate(request: TranslateRequest) =
        RpcInvocations.translate(request)

    override suspend fun extractTerms(request: TermExtractRequest) =
        RpcInvocations.extractTerms(request)

    override suspend fun cancelActive() = WorkerClient.cancel()

    override suspend fun probeAi(settings: AiSettings): AiProbeResult =
        RpcInvocations.probeAi(settings)

    override suspend fun configureAi(settings: AiSettings) =
        RpcInvocations.configureAi(settings)

    override suspend fun optimizePrompt(request: OptimizePromptRequest): String =
        RpcInvocations.optimizePrompt(request)

    override suspend fun closeAi() =
        RpcInvocations.closeAi(Unit)

    override suspend fun convert(request: ConvertRequest) =
        RpcInvocations.convert(request)

    override suspend fun exportSnbt(request: ExportSnbtRequest) =
        RpcInvocations.exportSnbt(request)

    override suspend fun pointerTest(request: PointerTestRequest): Boolean =
        RpcInvocations.pointerTest(request)

    override suspend fun flattenPool(request: FlattenPoolRequest) =
        RpcInvocations.flattenPool(request)

    override suspend fun unflattenPool(request: UnflattenPoolRequest) =
        RpcInvocations.unflattenPool(request)

    override suspend fun generateMtlx(request: GenerateMtlxRequest) =
        RpcInvocations.generateMtlx(request)

    override suspend fun translateMtlx(request: TranslateMtlxRequest) =
        RpcInvocations.translateMtlx(request)

    override suspend fun replaceAll(request: ReplaceAllRequest) =
        RpcInvocations.replaceAll(request)

    override suspend fun exportSchema(request: ExportSchemaRequest) =
        RpcInvocations.exportSchema(request)

    override suspend fun testCommandPatterns(request: CommandTestRequest): String =
        RpcInvocations.testCommandPatterns(request)

    override suspend fun inspectPattern(request: PatternInspectRequest): List<PatternNode> =
        RpcInvocations.inspectPattern(request)

    override suspend fun downloadOfficialLanguages(request: OfficialLangRequest) =
        RpcInvocations.downloadOfficialLanguages(request)

    override suspend fun combineOfficialLanguages(request: CombineLangRequest) =
        RpcInvocations.combineOfficialLanguages(request)

    override suspend fun loadMap(path: String): MapFile =
        RpcInvocations.loadMap(path)

    override suspend fun saveMap(path: String, mapFile: MapFile) =
        RpcInvocations.saveMap(SaveMapRequest(path, mapFile))

    override suspend fun writeMapImage(path: String, bytes: ByteArray) =
        RpcInvocations.writeMapImage(WriteImageRequest(path, bytes))

    override suspend fun readBytes(path: String): ByteArray =
        RpcInvocations.readBytes(path)

    override suspend fun initProject(request: ProjectInitRequest): String =
        RpcInvocations.initProject(request)

    override suspend fun runProjectAction(request: ProjectActionRequest) =
        RpcInvocations.runProjectAction(request)

    override suspend fun readProjectConfig(directory: String): ProjectConfig {
        val config = RpcInvocations.readProjectConfig(directory).withLiteralCredentials()
        for (child in listOf("src", "cache")) {
            val path = directory.trimEnd('/') + "/" + child
            runCatching { record(path, browseDirectory(path)) }.onFailure {
                if (it is CancellationException) {
                    currentCoroutineContext().ensureActive()
                }
            }.onFailure { record(path, emptyList()) }
        }
        return config
    }

    override suspend fun writeProjectConfig(request: ProjectConfigWriteRequest) =
        RpcInvocations.writeProjectConfig(request)

    override suspend fun readProjectMappings(request: ProjectTextRequest): List<TextEntry> =
        RpcInvocations.readProjectMappings(request)

    override suspend fun readProjectTerms(request: ProjectTextRequest): List<TextEntry> =
        RpcInvocations.readProjectTerms(request)

    override suspend fun readProjectMissing(directory: String): List<TextEntry> =
        RpcInvocations.readProjectMissing(directory)

    override suspend fun writeProjectMappings(request: ProjectWriteRequest) =
        RpcInvocations.writeProjectMappings(request)

    override suspend fun writeProjectTerms(request: ProjectWriteRequest) =
        RpcInvocations.writeProjectTerms(request)

    override fun close() {
        WorkerClient.cancel()
    }
}

