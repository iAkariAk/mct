package mct.gui.service.core

import arrow.core.raise.either
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import mct.*
import mct.cext.backfillCext
import mct.cext.extractByCext
import mct.command.extractTextFromCommands
import mct.dp.backfillDatapack
import mct.dp.extractFromDatapack
import mct.gui.service.ExtractRequest
import mct.gui.service.ExtractSummary
import mct.gui.service.PatternSlot
import mct.gui.service.PatternSnapshot
import mct.kit.TranslationMapping
import mct.kit.TranslationPool
import mct.kit.exportIntoPool
import mct.kit.exportRegionSnbt
import mct.model.patch.*
import mct.mtl.MTLX
import mct.mtl.generateMTLXTemplate
import mct.mtl.translateByMTLX
import mct.patch.*
import mct.pointer.DataPointer
import mct.pointer.matches
import mct.region.backfillRegion
import mct.region.extractFromRegion
import mct.serializer.MCTJson
import mct.util.io.readCbor
import mct.util.io.readJson
import mct.util.io.writeCbor
import mct.util.io.writeJson
import okio.Path.Companion.toPath

context(_: EnvHolder)
private inline fun <reified T : Any> writeOutputJson(output: String, data: T, pretty: Boolean) =
    writeAtomically(fs, output.toPath()) { temp ->
        temp.writeJson(data, pretty = pretty)
    }

context(_: EnvHolder)
suspend fun extract(request: ExtractRequest): ExtractSummary {
    val (input, output, mode, patterns) = request
    require(mode != "cext" || patterns[PatternSlot.Cext].path.isNotBlank()) {
        "Cext 提取需要选择 Cext 规则 JSON"
    }
    logger.info { "正在打开: $input" }
    val workspace = either { MCTWorkspace(input.toPath(), env) }.fold({ error(it.message) }, { it })
    val pattern = composePattern(patterns)
    val groups: List<ExtractionGroup> = when (mode) {
        "region" -> workspace.extractFromRegion(pattern)
        "datapack" -> workspace.extractFromDatapack(pattern)
        "cext" -> workspace.extractByCext(pattern)
        else -> error("未知模式: $mode")
    }.toList()
    val total = groups.sumOf { it.extractions.size }
    logger.info { "提取了 ${groups.size} 个分组, 共 $total 条文本" }
    writeOutputJson(output, groups, request.prettyOutput)
    logger.info { "已写入: $output" }
    logger.info { "完成。" }
    return ExtractSummary(groups.size, total, output)
}

context(_: EnvHolder)
suspend fun backfillWorld(input: String, replacementsFile: String, mode: String) {
    logger.info { "正在打开存档: $input" }
    logger.info { "正在加载替换文件: $replacementsFile" }
    val all = MCTJson.decodeFromString<List<ReplacementGroup>>(
        fs.read(replacementsFile.toPath()) { readUtf8() },
    )
    either<MCTError, Unit> {
        val workspace = MCTWorkspace(input.toPath(), env)
        when (mode) {
            "region" -> workspace.backfillRegion(all.filterIsInstance<RegionReplacementGroup>())
            "datapack" -> workspace.backfillDatapack(all.filterIsInstance<DatapackReplacementGroup>())
            "cext" -> workspace.backfillCext(all.filterIsInstance<CextReplacementGroup>())
            else -> error("未知模式 $mode")
        }
    }.fold({ logger.error { it.message } }, { logger.info { "回填完成。" } })
}

context(_: EnvHolder)
suspend fun exportSnbt(input: String, output: String) {
    either<MCTError, Unit> {
        MCTWorkspace(input.toPath(), env).exportRegionSnbt(output.toPath())
    }.fold({ logger.error { it.message } }, { logger.info { "SNBT 导出完成: $output" } })
}

context(_: EnvHolder)
suspend fun createPatch(
    input: String,
    mappingPath: String,
    output: String,
    kind: PathKind,
    format: String,
    validation: Boolean,
    patterns: PatternSnapshot,
    pretty: Boolean,
) {
    either<MCTError, Unit> {
        val workspace = MCTWorkspace(input.toPath(), env)
        val mapping = MCTJson.decodeFromString<TranslationMapping>(
            fs.read(mappingPath.toPath()) { readUtf8() },
        )
        val patch = workspace.createPatch(composePattern(patterns), mapping, kind, validation)
        writeAtomically(fs, output.toPath()) { temp ->
            when (format) {
                "mctp" -> MCTPFile.encodeToFile(temp, patch)
                "cbor" -> temp.writeCbor(patch)
                else -> temp.writeJson(patch, pretty = pretty)
            }
        }
        logger.info { "补丁已写入: $output" }
    }.fold({ logger.error { it.message } }, { })
}

context(_: EnvHolder)
suspend fun applyPatchFile(input: String, patchPath: String, format: String, strategy: PatchValidationFailureStrategy) {
    either<MCTError, Unit> {
        val workspace = MCTWorkspace(input.toPath(), env)
        val patch = when (format) {
            "mctp" -> MCTPFile.decodeFromFile(patchPath.toPath())
            "cbor" -> patchPath.toPath().readCbor<Patch>()
            else -> patchPath.toPath().readJson<Patch>()
        }
        when (val result = workspace.applyPatch(patch, strategy)) {
            is PatchResult.Success -> logger.info { "补丁应用成功。" }
            is PatchResult.ValidationFailure -> logger.error {
                "补丁校验失败，补丁未应用：" + result.errors.joinToString { it.describe() }
            }

            is PatchResult.PreprocessFailure -> logger.error {
                "预处理失败，补丁未应用：" + result.errors.joinToString { "${it.path}: ${it.reason.message}" }
            }
        }
    }.fold({ logger.error { it.message } }, { })
}

private fun builtinPointersFor(kind: String): List<mct.pointer.DataPointerPattern> = when (kind) {
    "mcjson" -> mct.dp.mcjson.BuiltinMCJsonPatterns
    "region" -> mct.nbt.BuiltinNbtPatterns.toList()
    else -> error("未知 kind: $kind")
}

private fun HashValidatingFailure.describe(): String = when (this) {
    is HashValidatingFailure.Missing -> "存档中缺少文件: $key"
    is HashValidatingFailure.Redundant -> "存档中多出文件: $key"
    is HashValidatingFailure.Unmatched -> "文件内容不一致: $key"
}

context(_: EnvHolder)
suspend fun pointerTest(kind: String, patternPath: String?, noBuiltin: Boolean, pointerStr: String): Boolean {
    val extra = readPatternJson<List<mct.pointer.DataPointerPattern>>(env, patternPath.orEmpty()).orEmpty()
    val patterns = if (noBuiltin) extra else builtinPointersFor(kind) + extra
    return runCatching {
        val pointer = MCTJson.decodeFromString<DataPointer>(MCTJson.encodeToString(pointerStr))
        pointer.matches(patterns)
    }.getOrDefault(false)
}

context(_: EnvHolder)
suspend fun flattenPool(input: String, output: String, kind: String, simply: Boolean, pretty: Boolean) {
    val content = fs.read(input.toPath()) { readUtf8() }
    val groups = when (kind) {
        "region" -> MCTJson.decodeFromString<List<RegionExtractionGroup>>(content)
        "datapack" -> MCTJson.decodeFromString<List<DatapackExtractionGroup>>(content)
        "cext" -> MCTJson.decodeFromString<List<CextExtractionGroup>>(content)
        else -> error("未知提取类型: $kind")
    }
    val pool = groups.exportIntoPool(simply)
    writeOutputJson(output, pool, pretty)
    logger.info { "已将 ${groups.size} 个分组导出为 ${pool.size} 条文本: $output" }
}

context(_: EnvHolder)
suspend fun unflattenPool(input: String, mapping: String, output: String, dataVersion: Int?, pretty: Boolean) {
    val groups = MCTJson.decodeFromString<List<ExtractionGroup>>(fs.read(input.toPath()) { readUtf8() })
    val translations = MCTJson.decodeFromString<TranslationMapping>(fs.read(mapping.toPath()) { readUtf8() })
    val replacements = context(VersionHolder.of(dataVersion ?: Int.MAX_VALUE)) {
        groups.replace(translations)
    }
    writeOutputJson(output, replacements, pretty)
    logger.info { "已生成 ${replacements.size} 个替换分组: $output" }
}

context(_: EnvHolder)
suspend fun generateMtlx(input: String, output: String, mappingSource: Boolean) {
    val raw = fs.read(input.toPath()) { readUtf8() }
    val template = if (mappingSource) {
        MCTJson.decodeFromString<TranslationMapping>(raw).generateMTLXTemplate()
    } else {
        MCTJson.decodeFromString<TranslationPool>(raw).generateMTLXTemplate()
    }
    writeAtomically(fs, output.toPath()) { temp -> fs.write(temp) { writeUtf8(template.render()) } }
    logger.info { "已生成 MTLX 模板: $output" }
}

context(_: EnvHolder)
suspend fun translateMtlx(mtlxPath: String, poolPath: String, output: String, pretty: Boolean) {
    val mtlx = MTLX.fromString(fs.read(mtlxPath.toPath()) { readUtf8() })
    val pool = MCTJson.decodeFromString<TranslationPool>(fs.read(poolPath.toPath()) { readUtf8() })
    val mapping = pool.translateByMTLX(mtlx)
    writeOutputJson(output, mapping, pretty)
    logger.info { "MTLX 已匹配 ${mapping.count { it.value != null }}/${pool.size} 条文本: $output" }
}

context(_: EnvHolder)
suspend fun replaceAll(input: String, output: String, replacement: String, dataVersion: Int?, pretty: Boolean) {
    val groups = MCTJson.decodeFromString<List<ExtractionGroup>>(fs.read(input.toPath()) { readUtf8() })
    val replacements = context(VersionHolder.of(dataVersion ?: Int.MAX_VALUE)) {
        groups.replaceSimply { replacement }
    }
    writeOutputJson(output, replacements, pretty)
    logger.info { "已生成 ${replacements.size} 个替换分组: $output" }
}

context(_: EnvHolder)
suspend fun exportSchema(kind: String, output: String, pretty: Boolean) {
    val descriptor = when (kind) {
        "command" -> kotlinx.serialization.builtins.ListSerializer(mct.command.CommandExtractPattern.serializer()).descriptor
        "data_pointer" -> kotlinx.serialization.builtins.ListSerializer(mct.pointer.DataPointerPattern.serializer()).descriptor
        else -> kotlinx.serialization.builtins.ListSerializer(mct.command.CommandRegexPattern.serializer()).descriptor
    }
    val schema = kotlinx.schema.generator.json.serialization.SerializationClassJsonSchemaGenerator(json = MCTJson)
        .generateSchema(descriptor)
    writeOutputJson(output, schema, pretty)
    logger.info { "已导出 $kind JSON Schema: $output" }
}

context(_: EnvHolder)
suspend fun inspectPattern(patterns: PatternSnapshot): String {
    val pattern = composePattern(patterns)
    fun layer(label: String, value: Any?): String = "$label: ${value ?: "不启用过滤（提取全部）"}"
    logger.info { "已汇总生效规则" }
    return listOf(
        layer("Region NBT", pattern.nbt),
        layer("MCJson", pattern.mcjson),
        layer("Command", pattern.command),
        layer("Command Data", pattern.commandData),
        layer("Command Component", pattern.commandComponent),
        layer("Command Regex", pattern.commandRegex),
        layer("Cext", pattern.cext),
    ).joinToString("\n")
}

context(_: EnvHolder)
suspend fun commandTest(input: String, patterns: PatternSnapshot): List<Triple<String, Int, Int>> {
    val text = fs.read(input.toPath()) { readUtf8() }
    val matches = extractTextFromCommands(text, composePattern(patterns))
        .sortedBy { it.indices.first }
        .map { Triple(it.content, it.indices.first, it.indices.last + 1) }
    logger.info { "命令模式测试找到 ${matches.size} 条文本" }
    return matches
}

context(_: EnvHolder)
suspend fun combineLanguages(sourceLanguage: String, targetLanguage: String, output: String, pretty: Boolean) {
    val source = MCTJson.decodeFromString<JsonObject>(fs.read(sourceLanguage.toPath()) { readUtf8() })
    val target = MCTJson.decodeFromString<JsonObject>(fs.read(targetLanguage.toPath()) { readUtf8() })
    val terms = target.mapKeys { [key, _] -> source[key]?.jsonPrimitive?.content ?: key }.let(::JsonObject)
    writeOutputJson(output, terms, pretty)
    logger.info { "已合并 ${terms.size} 条官方语言条目: $output" }
}

context(_: EnvHolder)
suspend fun readBytes(path: String): ByteArray =
    fs.read(path.toPath()) { readByteArray() }

context(_: EnvHolder)
suspend fun writeBytes(path: String, bytes: ByteArray) =
    writeAtomically(fs, path.toPath()) { temp -> fs.write(temp) { write(bytes) } }
