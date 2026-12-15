package mct.gui.service

import mct.cli.cmd.project.ProjectConfig

/**
 * Everything the shared UI can ask a backend to do. Desktop/Android bind the in-process implementation;
 * the Web target binds a proxy that forwards to the Worker. The UI never sees Env, workers or RPC.
 */
interface GuiBackend<T> {
    // Extraction pipeline
    suspend fun extract(request: ExtractRequest): ExtractSummary
    suspend fun backfill(request: BackfillRequest)
    suspend fun createPatch(request: PatchCreateRequest)
    suspend fun applyPatch(request: PatchApplyRequest)
    suspend fun translate(request: TranslateRequest)
    suspend fun extractTerms(request: TermExtractRequest)
    suspend fun cancelActive()

    // AI client
    suspend fun probeAi(settings: AiSettings): AiProbeResult
    suspend fun configureAi(settings: AiSettings)
    suspend fun optimizePrompt(request: OptimizePromptRequest): String
    suspend fun closeAi()

    // Toolbox
    suspend fun convert(request: ConvertRequest)
    suspend fun exportSnbt(request: ExportSnbtRequest)
    suspend fun pointerTest(request: PointerTestRequest): Boolean
    suspend fun flattenPool(request: FlattenPoolRequest)
    suspend fun unflattenPool(request: UnflattenPoolRequest)
    suspend fun generateMtlx(request: GenerateMtlxRequest)
    suspend fun translateMtlx(request: TranslateMtlxRequest)
    suspend fun replaceAll(request: ReplaceAllRequest)
    suspend fun exportSchema(request: ExportSchemaRequest)
    suspend fun testCommandPatterns(request: CommandTestRequest): String
    suspend fun inspectPattern(request: PatternInspectRequest): List<PatternNode>
    suspend fun downloadOfficialLanguages(request: OfficialLangRequest)
    suspend fun combineOfficialLanguages(request: CombineLangRequest)

    // Maps
    suspend fun loadMap(path: String): T
    suspend fun saveMap(path: String, mapFile: T)
    suspend fun writeMapImage(path: String, bytes: ByteArray) = writeBytes(path, bytes)

    suspend fun writeBytes(path: String, bytes: ByteArray)
    suspend fun readBytes(path: String): ByteArray

    // Projects
    suspend fun initProject(request: ProjectInitRequest): String
    suspend fun runProjectAction(request: ProjectActionRequest)
    suspend fun readProjectConfig(directory: String): ProjectConfig
    suspend fun writeProjectConfig(request: ProjectConfigWriteRequest)
    suspend fun readProjectMappings(request: ProjectTextRequest): List<TextEntry>
    suspend fun readProjectTerms(request: ProjectTextRequest): List<TextEntry>
    suspend fun readProjectMissing(directory: String): List<TextEntry>
    suspend fun writeProjectMappings(request: ProjectWriteRequest)
    suspend fun writeProjectTerms(request: ProjectWriteRequest)

    fun close()
}
