package mct.worker

import arrow.core.raise.either
import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.utils.io.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withContext
import kotlinx.io.okio.asKotlinxIoRawSink
import mct.Env
import mct.EnvHolder
import mct.MCTPattern
import mct.MCTWorkspace
import mct.cext.backfillCext
import mct.cext.extractByCext
import mct.cli.cmd.project.PatternsConfig
import mct.cli.cmd.project.ProjectConfig
import mct.cli.cmd.project.TranslationConfig
import mct.command.CommandExtractPattern
import mct.command.CommandRegexPattern
import mct.dp.backfillDatapack
import mct.dp.compile
import mct.dp.compileWith
import mct.dp.extractFromDatapack
import mct.dp.mcjson.BuiltinMCJsonPatterns
import mct.extra.download.map.MapDownloader
import mct.extra.download.map.MapDownloaderConfigSet
import mct.extra.download.map.create
import mct.gui.service.AiSettings
import mct.gui.service.ApiTranslateSettings
import mct.gui.service.TextEntry
import mct.gui.service.TranslateRequest
import mct.gui.service.core.readProjectConfigFile
import mct.gui.service.core.writeAtomically
import mct.gui.service.core.writeProjectConfigFile
import mct.kit.TranslationMapping
import mct.kit.TranslationPool
import mct.kit.exportIntoPool
import mct.model.patch.*
import mct.patch.*
import mct.region.backfillRegion
import mct.region.extractFromRegion
import mct.serializer.MCTJson
import mct.serializer.PrettyJson
import mct.util.io.copyToRecursively
import mct.util.io.readZip
import mct.util.io.source
import okio.Path
import okio.Path.Companion.toPath
import okio.use
import kotlin.uuid.Uuid
import mct.cli.cmd.project.TranslationEngine as ProjectTranslationEngineConfig

private const val MISSING_FILE = "missing.json"
private const val POOL_FILE = "all_texts.json"
private const val PREPROCESSING_FILE = "preprocessing.json"
private const val COMBINED_GROUPS = "all_extractions.json"

class WorkerProject(override val env: Env) : EnvHolder {
    private fun root(directory: String): Path = ("/".toPath() / directory.toPath()).normalized()

    suspend fun init(directory: String, name: String, source: String, engine: String): String {
        val projectName = name.trim()
        require(projectName.isNotEmpty() && '/' !in projectName && '\\' !in projectName) { "项目名称不能为空或包含斜杠" }
        require(source.isNotBlank()) { "请选择源存档目录" }
        val working = root(directory)
        require(fs.metadataOrNull(working)?.isDirectory == true) { "项目工作目录不存在: $working" }
        val projectRoot = (working / projectName).normalized()
        require(projectRoot.parent == working) { "项目名称解析后不在工作目录内: $projectRoot" }

        val sourceRoot = root(source)
        check(fs.exists(sourceRoot / "level.dat")) { "源存档不是有效的 Minecraft 世界（缺少 level.dat）：$sourceRoot" }

        val selectedEngine = when (engine) {
            "ai" -> ProjectTranslationEngineConfig.AI
            "api", "mt_tran_server", "mtran_server" -> ProjectTranslationEngineConfig.Api.MTranServer.Default
            "google" -> ProjectTranslationEngineConfig.Api.Google.Default
            "ajax_google" -> ProjectTranslationEngineConfig.Api.AjaxGoogle.Default
            "microsoft" -> ProjectTranslationEngineConfig.Api.Microsoft.Default
            "azure" -> ProjectTranslationEngineConfig.Api.Azure.Default
            "baidu" -> ProjectTranslationEngineConfig.Api.Baidu.Default
            "alibaba" -> ProjectTranslationEngineConfig.Api.Alibaba.Default
            "youdao" -> ProjectTranslationEngineConfig.Api.Youdao.Default
            "deepl" -> ProjectTranslationEngineConfig.Api.Deepl.Default
            else -> error("未知翻译引擎: $engine")
        }

        require(!fs.exists(projectRoot)) { "项目目录已存在，请更换名称或导入已有项目：$projectRoot" }
        val dataVersion = either { MCTWorkspace(sourceRoot, env) }
            .fold({ error -> error(error.message) }, { it.dataVersion })
        val srcTarget = projectRoot / "src"
        fs.createDirectory(projectRoot, mustCreate = true)
        fs.createDirectory(srcTarget)
        withContext(Dispatchers.Default) {
            copyWorld(sourceRoot, srcTarget, skip = projectRoot)
        }
        val config = ProjectConfig(
            name = projectName,
            dataVersion = dataVersion,
            translation = TranslationConfig(engine = selectedEngine),
        )
        writeProjectConfigFile(env, projectRoot, config)
        logger.info { "项目已创建: $projectRoot" }
        return projectRoot.toString()
    }

    suspend fun runAction(ai: WorkerAi, directory: String, action: String) {
        val root = root(directory)
        val config = readProjectConfigFile(env, root)
        when (action) {
            "update" -> update(root, config)
            "check" -> check(root, config)
            "preprocessing" -> preprocessing(root, config)
            "term" -> extractTerms(ai, root, config)
            "translate" -> translate(ai, root, config)
            "build" -> build(root, config)
            "patch" -> assemblePatch(root, config)
            "download" -> downloadWorld(root, config.mapInfo.source)
            else -> error("未知项目操作: $action")
        }
    }

    private suspend fun downloadWorld(root: Path, source: String?) {
        val src = root / "src"
        require(!source.isNullOrBlank()) { "请填写地图来源" }
        check(!fs.exists(src)) { "项目已包含 src/，请先备份并移除该目录" }
        val url = Url(source)
        require(url.protocol.name in setOf("http", "https"))
        val settings = root / "downloader.json"
        val configs: MapDownloaderConfigSet = if (fs.exists(settings)) readJson(settings) else emptyMap()
        val archive = cache(root, "src.zip")
        fs.createDirectories(checkNotNull(archive.parent))
        val temp = cache(root, "download-${Uuid.random()}")
        fs.createDirectory(temp, mustCreate = true)
        try {
            val zip = temp / "download.zip"
            val downloader = either { MapDownloader.create(url, configs) }.fold({ error(it.message) }, { it })
            fs.sink(zip, mustCreate = true).use { sink ->
                if (downloader == null) {
                    HttpClient().use { client ->
                        client.prepareGet(url).execute { response ->
                            check(response.status.isSuccess()) { "HTTP ${response.status}" }
                            response.bodyAsChannel().readTo(sink.asKotlinxIoRawSink())
                        }
                    }
                } else downloader.use {
                    either { it.download(configs, url, sink) }
                        .fold({ error(it.message) }, {})
                }
            }
            val extracted = temp / "world"
            fs.createDirectory(extracted)
            fs.readZip(zip) { input ->
                val stream = input.source()
                while (true) {
                    val item = input.nextEntry ?: break
                    val name = item.name.replace('\\', '/')
                    val relative = name.toPath()
                    require(!relative.isAbsolute && ".." !in relative.segments && ':' !in name) { "ZIP 路径越界" }
                    val file = extracted / relative
                    if (name.endsWith('/')) fs.createDirectories(file)
                    else {
                        fs.createDirectories(checkNotNull(file.parent))
                        fs.write(file, mustCreate = true) { writeAll(stream) }
                    }
                }
            }
            val level = fs.listRecursively(extracted).filter {
                it.name == "level.dat" && fs.metadata(it).isRegularFile
            }.minByOrNull { it.segments.size } ?: error("压缩包中没有 level.dat")
            fs.atomicMove(zip, archive)
            fs.createDirectory(src, mustCreate = true)
            try {
                copyWorld(checkNotNull(level.parent), src, skip = null)
            } catch (e: Throwable) {
                fs.deleteRecursively(src)
                throw e
            }
            logger.info { "地图已保存到 $src" }
        } finally {
            fs.deleteRecursively(temp)
        }
    }

    fun readMappings(directory: String, path: String?): List<TextEntry> {
        val file = resolve(root(directory), path) ?: return emptyList()
        if (!fs.exists(file)) return emptyList()
        val mapping = MCTJson.decodeFromString<TranslationMapping>(fs.read(file) { readUtf8() })
        logger.info { "已加载 ${mapping.size} 条映射: $file" }
        return mapping.map { TextEntry(it.key, it.value) }
    }

    fun readTerms(directory: String, path: String?): List<TextEntry> {
        val file = resolve(root(directory), path) ?: return emptyList()
        if (!fs.exists(file)) return emptyList()
        val terms = MCTJson.decodeFromString<Map<String, String>>(fs.read(file) { readUtf8() })
        logger.info { "已加载 ${terms.size} 条术语: $file" }
        return terms.map { TextEntry(it.key, it.value) }
    }

    fun readMissing(directory: String): List<TextEntry> {
        val file = root(directory) / MISSING_FILE
        if (!fs.exists(file)) return emptyList()
        val pool = MCTJson.decodeFromString<TranslationPool>(fs.read(file) { readUtf8() })
        logger.info { "已加载 ${pool.size} 条未映射文本: $file" }
        return pool.map { TextEntry(it, null) }
    }

    fun writeMappings(directory: String, path: String, entries: List<TextEntry>, pretty: Boolean) {
        if (path.isBlank()) error("映射路径为空")
        val mapping = LinkedHashMap<String, String?>(entries.size).apply {
            entries.forEach { put(it.source, it.target) }
        }
        writeJson(root(directory) / path, mapping, pretty)
    }

    fun writeTerms(directory: String, path: String, entries: List<TextEntry>, pretty: Boolean) {
        if (path.isBlank()) error("术语路径为空")
        val terms = LinkedHashMap<String, String>(entries.size).apply {
            entries.forEach { entry -> entry.target?.let { put(entry.source, it) } }
        }
        writeJson(root(directory) / path, terms, pretty)
    }

    private suspend fun update(root: Path, config: ProjectConfig) {
        val workspace = workspace(root, config)
        val pattern = evaluatePatterns(root, config.patterns)
        val mappingFile = root / config.mappings
        val existing = if (fs.exists(mappingFile)) {
            MCTJson.decodeFromString<TranslationMapping>(fs.read(mappingFile) { readUtf8() })
        } else emptyMap()

        logger.info { "正在更新提取池..." }
        val region = withContext(Dispatchers.Default) { workspace.extractFromRegion(pattern).toList() }
        writeJson<List<ExtractionGroup>>(cache(root, "region_extractions.json"), region, config.prettyJson)
        val datapack =
            withContext(Dispatchers.Default) { workspace.extractFromDatapack(pattern).toList() }
        writeJson<List<ExtractionGroup>>(cache(root, "datapack_extractions.json"), datapack, config.prettyJson)
        val cext = withContext(Dispatchers.Default) { workspace.extractByCext(pattern).toList() }
        writeJson<List<ExtractionGroup>>(cache(root, "cext_extractions.json"), cext, config.prettyJson)

        val pool = (region + datapack + cext).exportIntoPool(simply = false)
        writeJson(cache(root, POOL_FILE), pool, config.prettyJson)
        val missing = pool.filter { it !in existing }
        writeJson(root / MISSING_FILE, missing, config.prettyJson)
        logger.info { "共 ${pool.size} 条文本，缺少 ${missing.size} 条译文" }
        preprocessing(root, config)
    }

    private fun check(root: Path, config: ProjectConfig) {
        val pool = readJson<TranslationPool>(cache(root, POOL_FILE))
        val mapping = if (fs.exists(root / config.mappings)) {
            readJson<TranslationMapping>(root / config.mappings)
        } else emptyMap()
        val missing = pool.filterNot { it in mapping }
        writeJson(root / MISSING_FILE, missing, config.prettyJson)
        logger.info { "缺少 ${missing.size} 条译文（共 ${pool.size} 条）" }
    }

    private suspend fun preprocessing(root: Path, config: ProjectConfig) {
        val dir = root / "preprocessing"
        if (!fs.exists(dir)) {
            logger.info { "preprocessing 目录不存在，跳过" }
            return
        }
        val workspace = workspace(root, config)
        val result = either { workspace.createPreprocessing(dir) }
            .fold({ error -> error(error.message) }, { it })
        writeJson(cache(root, PREPROCESSING_FILE), result, config.prettyJson)
        logger.info { "已生成预处理文件" }
    }

    private suspend fun extractTerms(ai: WorkerAi, root: Path, config: ProjectConfig) {
        val missing = root / MISSING_FILE
        check(fs.exists(missing)) { "没有 missing.json 可提取；请先运行 update" }
        val pool = readJson<TranslationPool>(missing)
        val termsFile = root / config.terms
        val existing = if (fs.exists(termsFile)) readJson<Map<String, String>>(termsFile) else emptyMap()
        val call = either {
            mct.extra.ai.ChatCompletionCall(
                apiUrl = config.ai.apiUrl.ifBlank { null },
                token = config.ai.token,
                model = config.ai.model,
                useStreamApi = config.ai.useStreamApi,
                temperature = config.ai.temperature,
            )
        }.fold({ error -> error("AI 连接失败: ${error.message}") }, { it })
        val extractor = mct.extra.translator.ai.TermExtractor(
            call = call,
            tokenThreshold = config.ai.tokenThreshold,
            prompts = mct.extra.translator.ai.TermExtractionPrompts(
                targetLanguage = config.ai.targetLanguage,
                literatureStyle = config.ai.literatureStyle,
                mapInfo = mct.extra.translator.ai.MapInfo(
                    name = config.mapInfo.name,
                    source = config.mapInfo.source,
                    version = config.mapInfo.version,
                    minecraftVersion = config.mapInfo.minecraftVersion,
                    description = config.mapInfo.description,
                    authors = config.mapInfo.authors,
                ),
                extraPrompts = config.ai.extraPrompts,
            ),
            concurrency = config.translation.concurrency,
            defaultTerms = existing,
        )
        val terms = either {
            extractor.extract(pool) { salvaged ->
                writeJson(termsFile, existing + salvaged, config.prettyJson)
                logger.warning { "提取已取消，已保存 ${salvaged.size} 条术语" }
            }
        }.fold({ error -> error("术语提取失败: ${error.message}") }, { it })
        writeJson(termsFile, terms, config.prettyJson)
        runCatching { call.close() }
        logger.info { "提取了 ${terms.size - existing.size} 条新术语，共 ${terms.size} 条" }
    }

    private suspend fun translate(ai: WorkerAi, root: Path, config: ProjectConfig) {
        val groups = mutableListOf<ExtractionGroup>()
        for (name in listOf("region_extractions.json", "datapack_extractions.json", "cext_extractions.json")) {
            val file = cache(root, name)
            if (fs.exists(file)) groups += readJson<List<ExtractionGroup>>(file)
        }
        check(groups.isNotEmpty()) { "缓存为空，请先运行 update" }
        val combined = cache(root, COMBINED_GROUPS)
        writeJson(combined, groups, config.prettyJson)

        val request = TranslateRequest(
            input = combined.toString(),
            output = cache(root, "replacements.json").toString(),
            mappingOutput = (root / config.mappings).toString(),
            termOutput = (root / config.terms).toString(),
            termPath = (root / config.terms).takeIf { fs.exists(it) }?.toString(),
            cachesPath = (root / config.mappings).takeIf { fs.exists(it) }?.toString(),
            literatureStyle = config.ai.literatureStyle,
            targetLanguage = config.ai.targetLanguage,
            handleGradientAggressively = config.ai.handleGradientAggressively,
            mapInfo = config.mapInfo,
            extraPrompts = config.ai.extraPrompts,
            staticChecking = config.ai.staticChecking,
            dataVersion = config.dataVersion,
            engine = if (config.translation.engine == ProjectTranslationEngineConfig.AI) "ai" else "api",
            api = apiSettings(config.translation.engine),
            ai = aiSettings(config),
            prettyOutput = config.prettyJson,
        )
        ai.translate(request)
        logger.info { "项目翻译完成" }
    }

    private suspend fun build(root: Path, config: ProjectConfig) {
        val mappingFile = root / config.mappings
        check(fs.exists(mappingFile)) { "没有映射文件，请先运行 translate" }
        val mapping = readJson<TranslationMapping>(mappingFile)
        val region = readGroups(root, "region_extractions.json")
        val datapack = readGroups(root, "datapack_extractions.json")
        val cext = readGroups(root, "cext_extractions.json")

        val srcDir = root / "src"
        val buildDir = root / "build"
        logger.info { "复制世界到 $buildDir ..." }
        if (fs.exists(buildDir)) fs.deleteRecursively(buildDir)
        srcDir.copyToRecursively(buildDir)

        val buildWorkspace = workspace(root, config, buildDir)
        val preprocessingFile = cache(root, PREPROCESSING_FILE)
        if (fs.exists(preprocessingFile)) {
            val preprocessing = readJson<PatchPreprocessing>(preprocessingFile)
            val (ordered, unordered) = buildWorkspace.applyPreprocessing(preprocessing)
            val failures = merge(ordered, unordered).toList().filterIsInstance<PreprocessingOperationResult.Failure>()
            check(failures.isEmpty()) { "预处理失败: ${failures.first().path}" }
        }

        val version = mct.VersionHolder.of(config.dataVersion ?: Int.MAX_VALUE)
        val regionReplacements = context(version) {
            region.replace(mapping) as List<RegionReplacementGroup>
        }
        val datapackReplacements = context(version) {
            datapack.replace(mapping) as List<DatapackReplacementGroup>
        }
        val cextReplacements = context(version) {
            cext.replace(mapping) as List<CextReplacementGroup>
        }
        either { buildWorkspace.backfillRegion(regionReplacements) }
            .fold({ error -> error("Region 回填失败: ${error.message}") }, { })
        try {
            buildWorkspace.backfillDatapack(datapackReplacements)
        } catch (e: Exception) {
            error("Datapack 回填失败: ${e.message}")
        }
        try {
            buildWorkspace.backfillCext(cextReplacements)
        } catch (e: Exception) {
            error("Cext 回填失败: ${e.message}")
        }
        logger.info { "构建完成: $buildDir" }
    }

    private suspend fun assemblePatch(root: Path, config: ProjectConfig) {
        val workspace = workspace(root, config)
        val preprocessingFile = cache(root, PREPROCESSING_FILE)
        val preprocessing = if (fs.exists(preprocessingFile)) {
            readJson<PatchPreprocessing>(preprocessingFile)
        } else PatchPreprocessing.None
        val pattern = evaluatePatterns(root, config.patterns)
        val region = readGroups(root, "region_extractions.json")
        val datapack = readGroups(root, "datapack_extractions.json")
        val cext = readGroups(root, "cext_extractions.json")
        val mapping = readJson<TranslationMapping>(root / config.mappings)
        val name = config.patch.name ?: config.name
        val patch = workspace.createPatch(pattern, mapping, config.patch.kind, preprocessing = preprocessing) {
            Triple(
                region.map { it as RegionExtractionGroup }.asFlow(),
                datapack.map { it as DatapackExtractionGroup }.asFlow(),
                cext.map { it as CextExtractionGroup }.asFlow(),
            )
        }
        val file = root / "$name.mctp"
        MCTPFile.encodeToFile(file, patch)
        logger.info { "已生成补丁: $file" }
    }

    private fun workspace(root: Path, config: ProjectConfig, dir: Path = root / "src"): MCTWorkspace {
        check(fs.exists(dir / "level.dat")) { "源世界无效（缺少 level.dat）：$dir" }
        return either { MCTWorkspace(dir, env, config.mct) }
            .fold({ error -> error(error.message) }, { it })
    }

    private fun aiSettings(config: ProjectConfig) = AiSettings(
        apiUrl = config.ai.apiUrl.ifBlank { null },
        token = config.ai.token,
        model = config.ai.model,
        useStreamApi = config.ai.useStreamApi,
        temperature = config.ai.temperature,
        tokenThreshold = config.ai.tokenThreshold,
        concurrency = config.translation.concurrency,
        prettyOutput = config.prettyJson,
    )

    private fun apiSettings(engine: ProjectTranslationEngineConfig): ApiTranslateSettings {
        if (engine !is ProjectTranslationEngineConfig.Api) return ApiTranslateSettings()
        val config = engine.config
        return when (engine) {
            is ProjectTranslationEngineConfig.Api.MTranServer -> ApiTranslateSettings(
                kind = "mtran_server",
                url = engine.apiUrl,
                token = engine.token.orEmpty(),
                sourceLanguage = config.source.orEmpty(),
                targetLanguage = config.target,
                maxRetry = config.maxRetry.toString(),
                concurrency = config.concurrencyOr(engine),
                concurrentByKind = false,
            )

            is ProjectTranslationEngineConfig.Api.Google -> ApiTranslateSettings(
                kind = "google",
                url = engine.apiUrl,
                token = engine.apiKey.orEmpty(),
                sourceLanguage = config.source.orEmpty(),
                targetLanguage = config.target,
                maxRetry = config.maxRetry.toString(),
            )

            is ProjectTranslationEngineConfig.Api.AjaxGoogle -> ApiTranslateSettings(
                kind = "ajax_google",
                url = engine.apiUrl,
                sourceLanguage = config.source.orEmpty(),
                targetLanguage = config.target,
                maxRetry = config.maxRetry.toString(),
            )

            is ProjectTranslationEngineConfig.Api.Microsoft -> ApiTranslateSettings(
                kind = "microsoft",
                sourceLanguage = config.source.orEmpty(),
                targetLanguage = config.target,
                maxRetry = config.maxRetry.toString(),
            )

            is ProjectTranslationEngineConfig.Api.Azure -> ApiTranslateSettings(
                kind = "azure",
                url = engine.apiUrl,
                token = engine.subscriptionKey,
                region = engine.region.orEmpty(),
                sourceLanguage = config.source.orEmpty(),
                targetLanguage = config.target,
                maxRetry = config.maxRetry.toString(),
            )

            is ProjectTranslationEngineConfig.Api.Deepl -> ApiTranslateSettings(
                kind = "deepl",
                token = engine.authKey,
                sourceLanguage = config.source.orEmpty(),
                targetLanguage = config.target,
                maxRetry = config.maxRetry.toString(),
            )

            is ProjectTranslationEngineConfig.Api.Youdao -> ApiTranslateSettings(
                kind = "youdao",
                url = engine.apiUrl,
                token = engine.appKey,
                appId = engine.appId,
                sourceLanguage = config.source.orEmpty(),
                targetLanguage = config.target,
                maxRetry = config.maxRetry.toString(),
            )

            is ProjectTranslationEngineConfig.Api.Baidu -> ApiTranslateSettings(
                kind = "baidu",
                url = engine.apiUrl,
                token = engine.appKey,
                appId = engine.appId,
                sourceLanguage = config.source.orEmpty(),
                targetLanguage = config.target,
                maxRetry = config.maxRetry.toString(),
            )

            is ProjectTranslationEngineConfig.Api.Alibaba -> ApiTranslateSettings(
                kind = "alibaba",
                token = engine.accessKeySecret,
                appId = engine.accessKeyId,
                sourceLanguage = config.source.orEmpty(),
                targetLanguage = config.target,
                maxRetry = config.maxRetry.toString(),
            )
        }
    }

    private fun evaluatePatterns(root: Path, patterns: PatternsConfig): MCTPattern {
        inline fun <reified T> read(file: String, label: String): T {
            val path = root / file
            check(fs.exists(path)) { "$label 文件不存在: $path" }
            return MCTJson.decodeFromString(fs.read(path) { readUtf8() })
        }

        val nbt = patterns.nbt.patterns.flatMap { read<List<mct.pointer.DataPointerPattern>>(it, "Region") }
            .let { if (patterns.nbt.hasBuiltin) mct.nbt.BuiltinNbtPatterns + it else it }
        val mcjson = patterns.mcjson.patterns.flatMap { read<List<mct.pointer.DataPointerPattern>>(it, "MCJson") }
            .let { if (patterns.mcjson.hasBuiltin) BuiltinMCJsonPatterns + it else it }
        val command = patterns.command.patterns.flatMap { read<List<CommandExtractPattern>>(it, "Command") }
            .let { if (patterns.command.hasBuiltin) it.compileWith(mct.command.BuiltinCommandPatterns) else it.compile() }
        val commandData =
            patterns.commandData.patterns.flatMap { read<List<mct.pointer.DataPointerPattern>>(it, "Command Data") }
                .let { if (patterns.commandData.hasBuiltin) mct.command.BuiltinCommandDataPatterns + it else it }
        val commandComponent = patterns.commandComponent.patterns.flatMap {
            read<List<mct.command.ComponentPattern>>(
                it,
                "Command Component"
            )
        }
            .let { if (patterns.commandComponent.hasBuiltin) mct.command.BuiltinMinecraftComponentPatterns + it else it }
        val commandRegex = patterns.commandRegex.flatMap { read<List<CommandRegexPattern>>(it, "Command Regex") }
        val cext = patterns.cext.map { read<mct.cext.CextPattern>(it, "Cext") }.let {
            mct.cext.CextPattern(optIn = it.flatMap { p -> p.optIn }, customs = it.flatMap { p -> p.customs })
        }
        return MCTPattern(nbt, mcjson, command, commandData, commandComponent, commandRegex, cext)
    }

    private fun cache(root: Path, name: String): Path = root / "cache" / name

    private inline fun <reified T> readJson(path: Path): T =
        MCTJson.decodeFromString(fs.read(path) { readUtf8() })

    private fun readGroups(root: Path, name: String): List<ExtractionGroup> =
        if (fs.exists(cache(root, name))) readJson<List<ExtractionGroup>>(cache(root, name)) else emptyList()

    private inline fun <reified T> writeJson(path: Path, value: T, pretty: Boolean) {
        val text = if (pretty) PrettyJson.encodeToString(value) else MCTJson.encodeToString(value)
        writeAtomically(fs, path) { temp -> fs.write(temp) { writeUtf8(text) } }
    }

    private fun resolve(root: Path, path: String?): Path? = path?.takeIf { it.isNotBlank() }?.let { root / it }

    private suspend fun copyWorld(source: Path, target: Path, skip: Path?) {
        suspend fun walk(dir: Path) {
            for (child in fs.list(dir)) {
                if (skip != null && (child == skip || child.toString()
                        .startsWith(skip.toString().trimEnd('/') + "/"))
                ) continue
                val meta = fs.metadata(child)
                val destination = target / child.relativeTo(source)
                if (meta.isDirectory) {
                    fs.createDirectories(destination)
                    walk(child)
                } else {
                    fs.createDirectories(destination.parent!!)
                    fs.copy(child, destination)
                }
            }
        }
        walk(source)
    }
}

private fun ProjectTranslationEngineConfig.Api.ApiConfig.concurrencyOr(engine: ProjectTranslationEngineConfig.Api.MTranServer): Int =
    engine.concurrency
