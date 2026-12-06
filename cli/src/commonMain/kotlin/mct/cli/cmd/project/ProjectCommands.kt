package mct.cli.cmd.project

import arrow.core.raise.Raise
import com.aallam.openai.api.logging.LogLevel
import com.github.ajalt.clikt.command.SuspendingCliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.core.terminal
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import com.github.ajalt.clikt.parameters.types.choice
import com.github.ajalt.mordant.rendering.TextAlign
import com.github.ajalt.mordant.rendering.TextColors.*
import com.github.ajalt.mordant.rendering.TextStyles.bold
import com.github.ajalt.mordant.widgets.Panel
import com.github.ajalt.mordant.widgets.Text
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.toList
import mct.MCTError
import mct.MCTWorkspace
import mct.VersionHolder
import mct.cext.backfillCext
import mct.cext.extractByCext
import mct.cli.*
import mct.dp.backfillDatapack
import mct.dp.extractFromDatapack
import mct.extra.ai.AiSign
import mct.extra.ai.ChatCompletionCall
import mct.extra.download.map.MapDownloader
import mct.extra.download.map.MapDownloaderConfigSet
import mct.extra.download.map.create
import mct.extra.translator.ai.TermExtractionPrompts
import mct.extra.translator.ai.TermExtractor
import mct.extra.translator.ai.TermTable
import mct.extra.translator.translate
import mct.kit.TranslationMapping
import mct.kit.TranslationPool
import mct.kit.exportIntoPool
import mct.model.patch.*
import mct.mtl.MTLX
import mct.mtl.translateByMTLX
import mct.patch.*
import mct.region.backfillRegion
import mct.region.extractFromRegion
import mct.util.io.*
import mct.util.unreachable
import okio.FileSystem
import okio.Path
import okio.openZip
import okio.use

private const val PREPROCESSING = "preprocessing.json"
private const val DOWNLOADER = "downloader.json"
private const val SRC_ZIP_CACHE = "src.zip"
private const val SRC_ZIP_TMP = "src.zip.tmp"
private const val SRC_TMP = "src.tmp"
private const val POOL_CACHE = "all_texts.json"
private const val REGION_EXTRACTION_CACHE = "region_extractions.json"
private const val DATAPACK_EXTRACTION_CACHE = "datapack_extractions.json"
private const val CEXT_EXTRACTION_CACHE = "cext_extractions.json"
private const val MISSING = "missing.json"
private const val REGION_REPLACEMENTS = "region_replacements.json"
private const val DATAPACK_REPLACEMENTS = "datapack_replacements.json"
private const val CEXT_REPLACEMENTS = "cext_replacements.json"

class ProjectCommands : SuspendingCliktCommand(name = "project") {
    init {
        subcommands(
            Init(), Update(), Download(), Check(), Preprocessing(), TermExtract(), Translate(), Build(), AssemblePatch()
        )
    }

    override fun help(context: Context) = "Project manager"

    override suspend fun run() = Unit
}

private class Init : BaseCommand(name = "init") {
    val projectName by argument(help = "The name of the project")
    val projectDir by option("--project-dir", "-D").path().default(Path.CURRENT_PATH)
    val mapDir by option("--from", help = "The path to your map").path().required()

    val translationEngine by option("--translation-engine").choice(
        "ai", "mt_tran_server", "google", "ajax_google", "microsoft", "azure", "baidu", "alibaba", "youdao", "deepl"
    ).default("ai")

    context(_: Raise<MCTError>)
    override suspend fun App() {
        if ("/" in projectName || "\\" in projectName) {
            panic("name cannot contain / or \\")
        }
        val projectDir = projectDir / projectName
        fs.createDirectories(projectDir)
        if (!fs.exists(mapDir)) {
            panic("Source directory does not exist: $mapDir")
        }
        if (!fs.exists(mapDir / "level.dat")) {
            panic("Source directory is not a valid Minecraft world (level.dat not found): $mapDir")
        }
        val srcTarget = projectDir / "src"
        if (fs.exists(srcTarget)) {
            fs.deleteRecursively(srcTarget)
        }
        try {
            context(fs) { mapDir.copyToRecursively(srcTarget) }
        } catch (e: Exception) {
            printlnRed("Failed to copy world: ${e.message ?: "unknown error"}")
            panic("Failed to copy world: ${e.message ?: "unknown error"}")
        }
        ProjectConfigDefaults.translateEngine = when (translationEngine) {
            "ai" -> TranslationEngine.AI
            "mt_tran_server" -> TranslationEngine.Api.MTranServer.Default
            "google" -> TranslationEngine.Api.Google.Default
            "ajax_google" -> TranslationEngine.Api.AjaxGoogle.Default
            "microsoft" -> TranslationEngine.Api.Microsoft.Default
            "azure" -> TranslationEngine.Api.Azure.Default
            "baidu" -> TranslationEngine.Api.Baidu.Default
            "alibaba" -> TranslationEngine.Api.Alibaba.Default
            "youdao" -> TranslationEngine.Api.Youdao.Default
            "deepl" -> TranslationEngine.Api.Deepl.Default
            else -> unreachable
        }
        val workspace = MCTWorkspace(srcTarget, env)
        val config = ProjectConfig(
            name = projectName, dataVersion = workspace.dataVersion
        )
        (projectDir / "mct.toml").writeToml(config)
        printlnGreen("Project '$projectName' created at $projectDir")
    }
}

private abstract class ProjectCommand(name: String? = null, help: String? = null) : BaseCommand(name, help),
    VersionHolder {
    val projectDir by option("--project-dir", "-D").path().default(Path.CURRENT_PATH)
    val projectConfig by lazy {
        val toml = projectDir / "mct.toml"
        if (!fs.exists(toml)) {
            panic("Not a project directory (mct.toml not found). Run 'project init' first.")
        }
        toml.readToml<ProjectConfig>()
    }
    val patterns get() = projectConfig.patterns
    val ai by lazy {
        if (projectConfig.ai.token.isBlank() || projectConfig.ai.token == AIConfig.Default.token) {
            panic("AI token not configured. Set [ai.token] in mct.toml")
        }
        projectConfig.ai
    }

    val patch by lazy { projectConfig.patch }
    val preprocessingDir by lazy { projectDir / "preprocessing" }
    val srcDir by lazy { projectDir / "src" }
    val buildDir by lazy { projectDir / "build" }
    val missingFile by lazy { projectDir / MISSING }
    val poolFile by lazy { cache(POOL_CACHE) }
    val preprocessingFile by lazy { cache(PREPROCESSING) }
    val regionExtractionFile by lazy { cache(REGION_EXTRACTION_CACHE) }
    val datapackExtractionFile by lazy { cache(DATAPACK_EXTRACTION_CACHE) }
    val cextExtractionFile by lazy { cache(CEXT_EXTRACTION_CACHE) }
    val srcZipFile by lazy { cache(SRC_ZIP_CACHE) }
    val termsFile by lazy { projectDir / projectConfig.terms }
    val mappingFile by lazy { projectDir / projectConfig.mappings }
    val mtlxFile by lazy { projectConfig.mtlx?.let { projectDir / it } }
    val downloaderConfig by lazy {
        val path = projectDir / DOWNLOADER
        if (!fs.exists(path)) return@lazy null
        path.readJson<MapDownloaderConfigSet>()
    }
    override val dataVersion by lazy { projectConfig.dataVersion }

    context(_: Raise<MCTError>)
    fun workspace(dir: Path = srcDir): MCTWorkspace {
        if (!fs.exists(dir / "level.dat")) {
            panic("Source directory is not a valid Minecraft world: $dir")
        }
        return MCTWorkspace(dir, env, projectConfig.mct)
    }

    fun cache(path: String): Path {
        ensureCache()
        return projectDir / "cache" / path
    }

    fun ensureCache() = fs.createDirectories(projectDir / "cache")

    fun ensureMapProvided() {
        enforce(fs.exists(srcDir)) {
            "The source map doesn't exist. Please provide it in `src/` from ${projectConfig.mapInfo.source}"
        }
    }

    fun ensureExtracted() {
        ensureMapProvided()
        enforce(
            fs.exists(regionExtractionFile) || fs.exists(datapackExtractionFile) || fs.exists(cextExtractionFile) || fs.exists(
                poolFile
            )
        ) {
            "No extractions found in cache. Run `project update` first."
        }
    }

    context(_: Raise<MCTError>)
    suspend fun createCall() = context(env) {
        ChatCompletionCall(
            apiUrl = ai.apiUrl,
            token = ai.token,
            model = ai.model,
            useStreamApi = ai.useStreamApi,
            temperature = ai.temperature,
            logLevel = if (ai.enableHttpLogging) LogLevel.All else LogLevel.None,
        )
    }

    fun registerLLMOutput(): LLMOutput {
        val output = object : LLMOutput {
            override var totalConsumedTokenCount = 0L
            override val thinkings = mutableMapOf<Int, StringBuilder>()
        }
        NotifierHooks.onAiSign {
            when (it) {
                is AiSign.Reasoning if ai.enableThinkingOutput -> {
                    val sb = output.thinkings.getOrPut(it.id) { StringBuilder() }
                    if (it.terminated) {
                        val content = sb.toString()
                        if (content.isNotEmpty()) {
                            terminal.println(
                                Panel(
                                    title = Text(blue("Thinking (${it.id})")),
                                    content = Text(content),
                                    bottomTitle = Text(green("Thinking finished.")),
                                    bottomTitleAlign = TextAlign.RIGHT,
                                )
                            )
                        }
                        output.thinkings.remove(it.id)
                    } else {
                        sb.append(it.reasoningContent)
                    }
                }

                is AiSign.ConsumeToken -> {
                    output.totalConsumedTokenCount += it.count
                }

                else -> Unit
            }
        }
        return output
    }
}

private interface LLMOutput {
    val totalConsumedTokenCount: Long
    val thinkings: Map<Int, StringBuilder>
}


private class Update : ProjectCommand("update", "Update extraction pool") {
    context(_: Raise<MCTError>)
    override suspend fun App() {
        ensureMapProvided()

        val w = workspace()
        val pattern = patterns.evaluate(projectDir)

        val existingMapping = if (fs.exists(mappingFile)) {
            mappingFile.readJson<TranslationMapping>()
        } else {
            emptyMap()
        }

        val pool = coroutineScope {
            val regionJob = async(Dispatchers.IO) {
                val groups = w.extractFromRegion(pattern).toList()
                cache(REGION_EXTRACTION_CACHE).writeJson<List<ExtractionGroup>>(groups, projectConfig.prettyJson)
                printlnGreen("Extracted " + bold("${groups.size}") + " groups from region")
                groups
            }
            val datapackJob = async(Dispatchers.IO) {
                val groups = w.extractFromDatapack(pattern).toList()
                cache(DATAPACK_EXTRACTION_CACHE).writeJson<List<ExtractionGroup>>(groups, projectConfig.prettyJson)
                printlnGreen("Extracted " + bold("${groups.size}") + " groups from datapack")
                groups
            }
            val cextJob = async(Dispatchers.IO) {
                val groups = w.extractByCext(pattern).toList()
                cache(CEXT_EXTRACTION_CACHE).writeJson<List<ExtractionGroup>>(groups, projectConfig.prettyJson)
                printlnGreen("Extracted " + bold("${groups.size}") + " groups by cext")
                groups
            }
            buildList {
                addAll(regionJob.await())
                addAll(datapackJob.await())
                addAll(cextJob.await())
            }.exportIntoPool(simply = false)
        }
        cache(POOL_CACHE).writeJson(pool, projectConfig.prettyJson)
        val missingPool = pool.filter { it !in existingMapping }
        if (missingPool.isNotEmpty()) {
            printlnYellow("Missing " + bold("${missingPool.size}") + " items (${pool.size} total extracted)")
            missingFile.writeJson(missingPool, projectConfig.prettyJson)
        } else {
            printlnGreen("No new items found (${pool.size} total extracted, all mapped)")
        }

        if (!fs.exists(preprocessingDir)) {
            printlnBlue("Preprocessing directory don't exist; skip to generate preprocessing.")
        } else {
            val preprocessing = w.createPreprocessing(preprocessingDir)
            preprocessingFile.writeJson(preprocessing, projectConfig.prettyJson)
        }
    }
}

private class Download : ProjectCommand("download", "Download the map from `source`") {
    context(_: Raise<MCTError>)
    override suspend fun App() {
        val url = enforceNotNull(projectConfig.mapInfo.source) {
            "`source` don't exist!"
        }.let(::Url)
        enforceNot(fs.exists(srcDir)) {
            "Source directory $srcDir already exists; delete it before downloading."
        }
        val configs = downloaderConfig ?: run {
            printlnYellow("File `$DOWNLOADER` don't exist; use default empty config.")
            emptyMap()
        }
        val tmpZip = cache(SRC_ZIP_TMP)
        val tmpSrc = projectDir / SRC_TMP
        fs.delete(tmpZip, mustExist = false)
        fs.deleteRecursively(tmpSrc, mustExist = false)

        try {
            MapDownloader.create(url, configs).use { downloader ->
                enforceNotNull(downloader) {
                    "Unsupported source: $url. Please download it manually."
                }

                logger.info { "Downloading $url" }
                context(logger) {
                    fs.sink(tmpZip).use { sink ->
                        downloader.download(configs, url, sink)
                    }
                }
            }

            fs.delete(srcZipFile, mustExist = false)
            fs.atomicMove(tmpZip, srcZipFile)
            printlnGreen("Downloaded. Save at $srcZipFile.")

            logger.info { "Extracting $srcZipFile" }
            fs.openZip(srcZipFile).use { zfs ->
                val worldDir = locateWorldDir(zfs)
                enforceNotNull(worldDir) {
                    "Cannot locate the world dir from $srcZipFile"
                }

                crossFSCopyRecursively(zfs, worldDir, fs, tmpSrc)
            }
            fs.atomicMove(tmpSrc, srcDir)
        } catch (t: Throwable) {
            val _ = runCatching { fs.delete(tmpZip, mustExist = false) }
            val _ = runCatching { fs.deleteRecursively(tmpSrc, mustExist = false) }
            throw t
        }

        printlnGreen("Done.")

    }

    private fun locateWorldDir(fs: FileSystem, origin: Path = Path.ROOT): Path? {
        val files = fs.list(origin)
        if (files.any { it.name == "level.dat" }) return origin

        return files.asSequence().filter { fs.metadata(it).isDirectory }.firstNotNullOfOrNull { locateWorldDir(fs, it) }
    }
}

private class Check : ProjectCommand("check", "Check and update `missing.json`") {
    context(_: Raise<MCTError>)
    override suspend fun App() {
        ensureExtracted()

        val allTexts = cache(POOL_CACHE).readJson<TranslationPool>()
        val translated = mappingFile.readJson<TranslationMapping>()
        val missings = allTexts.filterNot { it in translated }
        if (missings.isEmpty()) {
            printlnGreen("All texts were translated; no texts miss")
        } else {
            printlnYellow("Missing " + bold("${missings.size}") + " items (${allTexts.size} total extracted)")
        }
        missingFile.writeJson(missings)
    }
}

private class Preprocessing : ProjectCommand("preprocessing", "Generate preprocessing file") {
    context(_: Raise<MCTError>)
    override suspend fun App() {
        ensureMapProvided()

        val w = workspace()
        if (!fs.exists(preprocessingDir)) {
            printlnBlue("Preprocessing directory don't exist; skip to generate preprocessing.")
        } else {
            val preprocessing = w.createPreprocessing(preprocessingDir)
            preprocessingFile.writeJson(preprocessing, projectConfig.prettyJson)
            printlnGreen("Generated preprocessing file at $preprocessingFile")
        }
    }
}

private class TermExtract : ProjectCommand("term", "Extract terms via AI") {
    context(_: Raise<MCTError>)
    override suspend fun App() {
        ensureExtracted()

        if (!fs.exists(missingFile)) {
            panic("No $missingFile can be extracted")
        }
        val missingPool = missingFile.readJson<TranslationPool>()

        val termsFile = projectDir / projectConfig.terms
        val existingTerms = if (fs.exists(termsFile)) {
            termsFile.readJson<TermTable>()
        } else emptyMap()

        terminal.println(cyan("Loaded ${existingTerms.size} existing terms"))

        val extractor = TermExtractor(
            call = createCall(), defaultTerms = existingTerms, prompts = TermExtractionPrompts(
                targetLanguage = ai.targetLanguage,
                literatureStyle = ai.literatureStyle,
                mapInfo = projectConfig.mapInfo,
                extraPrompts = ai.extraPrompts,
            ), tokenThreshold = ai.tokenThreshold, concurrency = projectConfig.translation.concurrency
        )

        val output = registerLLMOutput()

        terminal.println(cyan("Starting extraction using ${bold(ai.model)} model and ${bold(projectConfig.translation.concurrency.toString())} concurrency..."))
        val terms = extractor.extract(missingPool) { salvaged ->
            termsFile.writeJson(existingTerms + salvaged, projectConfig.prettyJson)

            if (salvaged.isNotEmpty()) {
                termsFile.writeJson(salvaged, projectConfig.prettyJson)
            }

            printlnRed(
                "Extraction was cancelled; salvaged ${bold(salvaged.size.toString())} terms to $termsFile."
            )
        }

        printlnGreen("Extracted " + bold("${terms.size - existingTerms.size}") + " new terms")

        if (terms.isNotEmpty()) {
            termsFile.writeJson(terms, projectConfig.prettyJson)
            printlnGreen("${terms.size} terms saved to $termsFile")
        }

        printlnGreen("Extraction completed, consumed " + bold("${output.totalConsumedTokenCount}") + " tokens.")
    }
}


private class Translate : ProjectCommand("translate", "Translate extractions via AI") {
    context(_: Raise<MCTError>)
    override suspend fun App() {
        ensureExtracted()

        val extractionGroups = mutableListOf<ExtractionGroup>()
        if (fs.exists(regionExtractionFile)) {
            extractionGroups += regionExtractionFile.readJson<List<ExtractionGroup>>()
            printlnGreen("Loaded region extractions")
        }
        if (fs.exists(datapackExtractionFile)) {
            extractionGroups += datapackExtractionFile.readJson<List<ExtractionGroup>>()
            printlnGreen("Loaded datapack extractions")
        }
        if (fs.exists(cextExtractionFile)) {
            extractionGroups += cextExtractionFile.readJson<List<ExtractionGroup>>()
            printlnGreen("Loaded cext extractions")
        }

        if (extractionGroups.isEmpty()) {
            panic("All cache files are empty. Run 'project update' first.")
        }

        terminal.println(cyan("Total ${extractionGroups.size} extraction groups loaded"))

        val mappingFile = projectDir / projectConfig.mappings
        val existingMapping = if (fs.exists(mappingFile)) {
            mappingFile.readJson<TranslationMapping>()
        } else {
            emptyMap()
        }
        terminal.println(cyan("Loaded ${existingMapping.size} existing mappings"))

        val existingTerms = if (fs.exists(termsFile)) {
            termsFile.readJson<TermTable>()
        } else emptyMap()
        terminal.println(cyan("Loaded ${existingTerms.size} existing terms"))

        val translation = projectConfig.translation
        val translator = when (val engine = translation.engine) {
            AI -> {
                terminal.println(cyan("Starting translation using ${bold(ai.model)} model and ${bold(translation.concurrency.toString())} concurrency..."))
                TranslationEngine.AI.createTranslator(createCall(), projectConfig, existingTerms)
            }

            is Api -> {
                printlnBlue("Starting translation using $translation for translation")
                engine.createTranslator()
            }
        }

        val output = registerLLMOutput()

        val mapping = translator.translate(
            extractionGroups, existingMapping, translation.concurrentByKind
        ) { terms, salvaged ->
            mappingFile.writeJson(existingMapping + salvaged, projectConfig.prettyJson)
            printlnGreen("Mapping saved to $mappingFile")

            if (translator.terms.isNotEmpty()) {
                termsFile.writeJson(translator.terms, projectConfig.prettyJson)
            }

            printlnRed(
                "Translation was cancelled; salvaged ${bold(terms.size.toString())} terms and ${
                    bold(salvaged.size.toString())
                } translated items."
            )
        }

        translator.close()

        val totalMapping = existingMapping + mapping
        printlnGreen("Translated " + bold("${mapping.size}") + " new items (${totalMapping.size} total)")

        mappingFile.writeJson(totalMapping, projectConfig.prettyJson)
        printlnGreen("Mapping saved to $mappingFile")

        if (translator.terms.isNotEmpty()) {
            termsFile.writeJson(translator.terms, projectConfig.prettyJson)
            printlnGreen("${translator.terms.size} terms saved to $termsFile")
        }

        printlnGreen("Translation completed, consumed " + bold("${output.totalConsumedTokenCount}") + " tokens.")
    }
}


private class Build : ProjectCommand("build", "Build translated world") {
    context(_: Raise<MCTError>)
    override suspend fun App() {
        ensureExtracted()

        val mappingFile = projectDir / projectConfig.mappings
        if (!fs.exists(mappingFile)) {
            panic("No mapping found. Run `project translate` first.")
        }

        val mapping = mappingFile.readJson<MutableMap<String, String?>>()
        terminal.println(
            cyan("Loaded mapping with ") + (cyan + bold)("${mapping.size}") + cyan(
                " entries"
            )
        )

        if (mtlxFile != null) {
            val mtlx = MTLX.fromString(mtlxFile!!.readText())
            printlnGreen("Compile ${bold(mtlx.mtlMappings.size.toString())} mtl items and ${bold(mtlx.rawMappings.size.toString())} raw item.")
            val pool = poolFile.readJson<TranslationPool>()
            val extraMapping = pool.translateByMTLX(mtlx).filterValues { it != null }
            printlnGreen("Reinsert ${extraMapping.size} items by $mtlxFile")
            mapping += extraMapping
        }

        cache("build_mappings.json").writeJson(mapping)

        val regionGroups = if (fs.exists(regionExtractionFile)) {
            regionExtractionFile.readJson<List<ExtractionGroup>>()
        } else emptyList()
        val datapackGroups = if (fs.exists(datapackExtractionFile)) {
            datapackExtractionFile.readJson<List<ExtractionGroup>>()
        } else emptyList()

        val cextGroups = if (fs.exists(cextExtractionFile)) {
            cextExtractionFile.readJson<List<ExtractionGroup>>()
        } else emptyList()

        if (regionGroups.isEmpty() && datapackGroups.isEmpty() && cextGroups.isEmpty()) {
            panic("All cache files are empty. Run 'project update' first.")
        }

        val regionReplacements = if (regionGroups.isNotEmpty()) {
            @Suppress("UNCHECKED_CAST") (regionGroups.replace(mapping) as List<RegionReplacementGroup>).also {
                cache(REGION_REPLACEMENTS).writeJson<List<ReplacementGroup>>(it, projectConfig.prettyJson)
                printlnGreen("Generated " + bold("${it.size}") + " region replacement groups")
            }
        } else emptyList()

        val datapackReplacements = if (datapackGroups.isNotEmpty()) {
            @Suppress("UNCHECKED_CAST") (datapackGroups.replace(mapping) as List<DatapackReplacementGroup>).also {
                cache(DATAPACK_REPLACEMENTS).writeJson<List<ReplacementGroup>>(it, projectConfig.prettyJson)
                printlnGreen("Generated " + bold("${it.size}") + " datapack replacement groups")
            }
        } else emptyList()

        val cextReplacements = if (cextGroups.isNotEmpty()) {
            @Suppress("UNCHECKED_CAST") (cextGroups.replace(mapping) as List<CextReplacementGroup>).also {
                cache(CEXT_REPLACEMENTS).writeJson<List<ReplacementGroup>>(it, projectConfig.prettyJson)
                printlnGreen("Generated " + bold("${it.size}") + " cext replacement groups")
            }
        } else emptyList()

        terminal.println(cyan("Copying world to $buildDir ..."))
        if (fs.exists(buildDir)) {
            fs.deleteRecursively(buildDir)
        }
        try {
            context(fs) { srcDir.copyToRecursively(buildDir) }
        } catch (e: Exception) {
            printlnRed("Failed to copy world: ${e.message ?: "unknown error"}")
            panic("Failed to copy world: ${e.message ?: "unknown error"}")
        }
        printlnGreen("World copied.")

        val buildWorkspace = workspace(buildDir)

        if (!fs.exists(preprocessingFile)) {
            printlnBlue("Preprocessing file don't exist; skip to preprocessing world.")
        } else {
            val preprocessing = preprocessingFile.readJson<PatchPreprocessing>()
            val [ordered, unordered] = buildWorkspace.applyPreprocessing(preprocessing)
            val failures = merge(ordered, unordered).flowOn(Dispatchers.IO).toList()
                .filterIsInstance<PreprocessingOperationResult.Failure>()
            if (failures.isEmpty()) {
                printlnGreen("Preprocessed world.")
            } else {
                failures.forEach { printlnRed("Preprocessing failed for ${it.path}: ${it.reason.message}") }
                panic("Preprocessing failed; aborting build.")
            }
        }

        var hasBackfillErrors = false
        coroutineScope {
            if (regionReplacements.isNotEmpty()) {
                launch(Dispatchers.IO) {
                    try {
                        terminal.println(
                            cyan("Backfilling ") + (cyan + bold)("${regionReplacements.size}") + cyan(
                                " region groups..."
                            )
                        )
                        buildWorkspace.backfillRegion(regionReplacements)
                        printlnGreen("Region backfill complete.")
                    } catch (e: Exception) {
                        if (e is CancellationException) {
                            ensureActive()
                        }
                        printlnRed("Region backfill failed: ${e.stackTraceToString()}")
                        hasBackfillErrors = true
                    }
                }
            }
            if (datapackReplacements.isNotEmpty()) {
                launch(Dispatchers.IO) {
                    try {
                        terminal.println(
                            cyan("Backfilling ") + (cyan + bold)("${datapackReplacements.size}") + cyan(
                                " datapack groups..."
                            )
                        )
                        buildWorkspace.backfillDatapack(datapackReplacements)
                        printlnGreen("Datapack backfill complete.")
                    } catch (e: Exception) {
                        if (e is CancellationException) {
                            ensureActive()
                        }
                        printlnRed("Datapack backfill failed: ${e.stackTraceToString()}")
                        hasBackfillErrors = true
                    }
                }
            }
            if (cextReplacements.isNotEmpty()) {
                launch(Dispatchers.IO) {
                    try {
                        terminal.println(
                            cyan("Backfilling ") + (cyan + bold)("${cextReplacements.size}") + cyan(
                                " cext groups..."
                            )
                        )
                        buildWorkspace.backfillCext(cextReplacements)
                        printlnGreen("Cext backfill complete.")
                    } catch (e: Exception) {
                        if (e is CancellationException) {
                            ensureActive()
                        }
                        printlnRed("Cext backfill failed: ${e.stackTraceToString()}")
                        hasBackfillErrors = true
                    }
                }
            }
        }

        if (hasBackfillErrors) {
            printlnRed("Build completed with errors. Check logs above.")
            throw CliExit(1)
        } else {
            printlnGreen("Build complete. Translated world at " + bold("$buildDir"))
        }
    }
}

private class AssemblePatch : ProjectCommand("patch", "create a patch file") {
    @Suppress("UNCHECKED_CAST") // safe
    context(_: Raise<MCTError>)
    override suspend fun App() {
        ensureExtracted()

        val w = workspace(srcDir)

        val preprocessing = if (!fs.exists(preprocessingFile)) {
            printlnBlue("Preprocessing file don't exist.")
            PatchPreprocessing.None
        } else preprocessingFile.readJson()

        val pattern = patterns.evaluate(projectDir)
        val regionGroups = if (fs.exists(regionExtractionFile)) {
            regionExtractionFile.readJson<List<ExtractionGroup>>() as List<RegionExtractionGroup>
        } else emptyList()
        val datapackGroups = if (fs.exists(datapackExtractionFile)) {
            datapackExtractionFile.readJson<List<ExtractionGroup>>() as List<DatapackExtractionGroup>
        } else emptyList()

        val cextGroups = if (fs.exists(cextExtractionFile)) {
            cextExtractionFile.readJson<List<ExtractionGroup>>() as List<CextExtractionGroup>
        } else emptyList()

        val patchFile = projectDir / ("${patch.name ?: projectConfig.name}.mctp")
        val patch = w.createPatch(pattern, mappingFile.readJson(), patch.kind, preprocessing = preprocessing) {
            Triple(regionGroups.asFlow(), datapackGroups.asFlow(), cextGroups.asFlow())
        }
        MCTPFile.encodeToFile(patchFile, patch)
        printlnGreen("Created patch at $patchFile.")
    }
}