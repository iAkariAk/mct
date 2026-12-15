package mct.gui.services

import arrow.core.raise.either
import kotlinx.coroutines.withContext
import mct.*
import mct.gui.model.*
import mct.gui.platform.ioDispatcher
import mct.gui.service.core.writeAtomically
import mct.kit.TranslationMapping
import mct.model.patch.Patch
import mct.patch.*
import mct.serializer.MCTJson
import mct.util.io.readCbor
import mct.util.io.readJson
import mct.util.io.writeCbor
import mct.util.io.writeJson
import okio.Path.Companion.toPath

// Immediate kind resolves every replacement group now; deferred kind stores the rules and mapping in the patch and replays them on apply.
context(_: EnvHolder)
suspend fun createPatchFile(
    input: String,
    mappingPath: String,
    output: String,
    kind: PatchKind,
    format: PatchFormat,
    validation: Boolean,
    patterns: MCTPatternState,
) = withContext(ioDispatcher) {
    logger.info { "正在打开存档: $input" }
    either<MCTError, Unit> {
        val workspace = MCTWorkspace(input.toPath(), env)
        val mapping = fs.read(mappingPath.toPath()) { readUtf8() }
            .let { MCTJson.decodeFromString<TranslationMapping>(it) }
        logger.info { "已加载 ${mapping.size} 条映射: $mappingPath" }

        logger.info { "正在创建补丁（${kind.label} / ${format.label}）..." }
        val patch = workspace.createPatch(composePattern(patterns), mapping, kind.value, validation)

        // Written beside the target and moved onto it: a serialization failure (an unregistered pattern, say) or full disk must not replace the previous patch.
        writeAtomically(fs, output.toPath()) { temp ->
            when (format) {
                PatchFormat.Mctp -> MCTPFile.encodeToFile(temp, patch)
                PatchFormat.Json -> temp.writeJson(patch, pretty = GuiSettings.prettyOutput)
                PatchFormat.Cbor -> temp.writeCbor(patch)
            }
        }
        logger.info { "补丁已写入: $output" }
        logger.info { "补丁创建完成。" }
    }.onLeft { logger.error { it.message } }
}

context(_: EnvHolder)
suspend fun applyPatchFile(
    input: String,
    patchPath: String,
    format: PatchFormat,
    strategy: PatchStrategy,
) = withContext(ioDispatcher) {
    logger.info { "正在打开存档: $input" }
    either {
        val workspace = MCTWorkspace(input.toPath(), env)
        val patch = when (format) {
            PatchFormat.Mctp -> MCTPFile.decodeFromFile(patchPath.toPath())
            PatchFormat.Json -> patchPath.toPath().readJson<Patch>()
            PatchFormat.Cbor -> patchPath.toPath().readCbor<Patch>()
        }
        logger.info { "正在应用补丁: $patchPath（${strategy.label}）" }

        when (val result = workspace.applyPatch(patch, strategy.value)) {
            is PatchResult.Success -> {
                if (result.warnings.isEmpty()) {
                    logger.info { "补丁应用成功。" }
                } else {
                    logger.warning { "补丁已应用，但有以下 ${result.warnings.size} 处与创建补丁时不一致：" }
                    result.warnings.forEach { logger.warning { it.describe() } }
                }
            }

            is PatchResult.ValidationFailure -> {
                logger.error { "补丁校验失败，共 ${result.errors.size} 处与创建补丁时不一致，补丁未应用：" }
                result.errors.forEach { logger.error { it.describe() } }
            }

            is PatchResult.PreprocessFailure -> {
                logger.error { "预处理失败，共 ${result.errors.size} 条原因，补丁未应用：" }
                result.errors.forEach { logger.error { "${it.path}: ${it.reason.message}" } }
            }
        }
    }.onLeft { logger.error { it.message } }
}

private fun HashValidatingFailure.describe(): String = when (this) {
    is HashValidatingFailure.Missing -> "存档中缺少文件: $key"
    is HashValidatingFailure.Redundant -> "存档中多出文件: $key"
    is HashValidatingFailure.Unmatched -> "文件内容不一致: $key，期望 $expected，实际 $actual"
}
