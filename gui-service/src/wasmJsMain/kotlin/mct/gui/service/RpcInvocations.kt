@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package mct.gui.service

import kotlinx.serialization.BinaryFormat
import kotlinx.serialization.Serializable
import kotlinx.serialization.cbor.Cbor
import mct.cli.cmd.project.ProjectConfig
import mct.map.MapFile

val RpcCbor: BinaryFormat = Cbor {
    ignoreUnknownKeys = true
    encodeDefaults = true
    alwaysUseByteString = true
}

@Serializable
data class DirectoryEntry(val name: String, val isDirectory: Boolean)

class RpcInvocation<I, O>(val name: String)

object RpcInvocations {
    const val VERSION = 2

    val readProjectConfig = RpcInvocation<String, ProjectConfig>("project.config.read")
    val exists = RpcInvocation<String, Boolean>("fs.exists")
    val browse = RpcInvocation<String, List<DirectoryEntry>>("fs.browse")
    val extract = RpcInvocation<ExtractRequest, ExtractSummary>("extract")
    val backfill = RpcInvocation<BackfillRequest, Unit>("backfill")
    val createPatch = RpcInvocation<PatchCreateRequest, Unit>("patch.create")
    val applyPatch = RpcInvocation<PatchApplyRequest, Unit>("patch.apply")
    val translate = RpcInvocation<TranslateRequest, Unit>("translate")
    val extractTerms = RpcInvocation<TermExtractRequest, Unit>("terms")
    val probeAi = RpcInvocation<AiSettings, AiProbeResult>("ai.probe")
    val configureAi = RpcInvocation<AiSettings, Unit>("ai.configure")
    val optimizePrompt = RpcInvocation<OptimizePromptRequest, String>("ai.optimize")
    val closeAi = RpcInvocation<Unit, Unit>("ai.close")
    val convert = RpcInvocation<ConvertRequest, Unit>("toolbox.convert")
    val exportSnbt = RpcInvocation<ExportSnbtRequest, Unit>("toolbox.exportSnbt")
    val pointerTest = RpcInvocation<PointerTestRequest, Boolean>("toolbox.pointer")
    val flattenPool = RpcInvocation<FlattenPoolRequest, Unit>("toolbox.flatten")
    val unflattenPool = RpcInvocation<UnflattenPoolRequest, Unit>("toolbox.unflatten")
    val generateMtlx = RpcInvocation<GenerateMtlxRequest, Unit>("toolbox.mtlx.generate")
    val translateMtlx = RpcInvocation<TranslateMtlxRequest, Unit>("toolbox.mtlx.translate")
    val replaceAll = RpcInvocation<ReplaceAllRequest, Unit>("toolbox.replace")
    val exportSchema = RpcInvocation<ExportSchemaRequest, Unit>("toolbox.schema")
    val testCommandPatterns = RpcInvocation<CommandTestRequest, String>("toolbox.command")
    val inspectPattern = RpcInvocation<PatternInspectRequest, List<PatternNode>>("toolbox.inspect")
    val downloadOfficialLanguages = RpcInvocation<OfficialLangRequest, Unit>("toolbox.lang.download")
    val combineOfficialLanguages = RpcInvocation<CombineLangRequest, Unit>("toolbox.lang.combine")
    val loadMap = RpcInvocation<String, MapFile>("map.load")
    val saveMap = RpcInvocation<SaveMapRequest<MapFile>, Unit>("map.save")
    val writeMapImage = RpcInvocation<WriteImageRequest, Unit>("map.image")
    val readBytes = RpcInvocation<String, ByteArray>("fs.read")
    val initProject = RpcInvocation<ProjectInitRequest, String>("project.init")
    val runProjectAction = RpcInvocation<ProjectActionRequest, Unit>("project.action")
    val writeProjectConfig = RpcInvocation<ProjectConfigWriteRequest, Unit>("project.config.write")
    val readProjectMappings = RpcInvocation<ProjectTextRequest, List<TextEntry>>("project.mappings")
    val readProjectTerms = RpcInvocation<ProjectTextRequest, List<TextEntry>>("project.terms")
    val readProjectMissing = RpcInvocation<String, List<TextEntry>>("project.missing")
    val writeProjectMappings = RpcInvocation<ProjectWriteRequest, Unit>("project.mappings.write")
    val writeProjectTerms = RpcInvocation<ProjectWriteRequest, Unit>("project.terms.write")
}
