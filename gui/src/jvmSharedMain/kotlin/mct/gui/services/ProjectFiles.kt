package mct.gui.services

import kotlinx.coroutines.withContext
import mct.EnvHolder
import mct.extra.translator.ai.TermTable
import mct.fs
import mct.gui.model.ProjectTextEntry
import mct.gui.platform.ioDispatcher
import mct.gui.service.core.writeAtomically
import mct.gui.util.isRegularFile
import mct.gui.util.joinPath
import mct.kit.TranslationMapping
import mct.logger
import mct.serializer.MCTJson
import mct.serializer.PrettyJson
import okio.Path.Companion.toPath

context(_: EnvHolder)
suspend fun readProjectMappings(projectDirectory: String, mappingsPath: String): List<ProjectTextEntry> =
    withContext(ioDispatcher) {
        val path = resolveProjectPath(projectDirectory, mappingsPath)
        if (!isRegularFile(path)) return@withContext emptyList()
        val mapping = MCTJson.decodeFromString<TranslationMapping>(fs.read(path.toPath()) { readUtf8() })
        logger.info { "已加载 ${mapping.size} 条映射: $path" }
        mapping.entries.map { ProjectTextEntry(it.key, it.value) }
    }

context(_: EnvHolder)
suspend fun readProjectMissingFile(projectDirectory: String): List<ProjectTextEntry> =
    withContext(ioDispatcher) {
        val path = joinPath(requireProjectRoot(projectDirectory), PROJECT_MISSING_FILE)
        if (!isRegularFile(path)) return@withContext emptyList()
        // Decoded as a `Set` (the CLI's pool) so a hand-edited file with repeated texts yields no duplicate list keys.
        val pool = MCTJson.decodeFromString<Set<String>>(fs.read(path.toPath()) { readUtf8() })
        logger.info { "已加载 ${pool.size} 条未映射文本: $path" }
        pool.map { ProjectTextEntry(it, null) }
    }

context(_: EnvHolder)
suspend fun readProjectTerms(projectDirectory: String, termsPath: String): List<ProjectTextEntry> =
    withContext(ioDispatcher) {
        val path = resolveProjectPath(projectDirectory, termsPath)
        if (!isRegularFile(path)) return@withContext emptyList()
        val terms = MCTJson.decodeFromString<TermTable>(fs.read(path.toPath()) { readUtf8() })
        logger.info { "已加载 ${terms.size} 条术语: $path" }
        terms.entries.map { ProjectTextEntry(it.key, it.value) }
    }

// The CLI's own shape and pretty-printing (`pretty_json`), so output matches what `mct project translate` writes.
context(_: EnvHolder)
suspend fun writeProjectMappings(
    projectDirectory: String,
    mappingsPath: String,
    entries: List<ProjectTextEntry>,
    pretty: Boolean,
) = withContext(ioDispatcher) {
    val mapping: TranslationMapping = LinkedHashMap<String, String?>(entries.size).apply {
        entries.forEach { entry -> put(entry.source, entry.target) }
    }
    writeProjectJson(projectDirectory, mappingsPath, encodeTable(mapping, pretty))
}

context(_: EnvHolder)
suspend fun writeProjectTerms(
    projectDirectory: String,
    termsPath: String,
    entries: List<ProjectTextEntry>,
    pretty: Boolean,
) = withContext(ioDispatcher) {
    val terms: TermTable = LinkedHashMap<String, String>(entries.size).apply {
        entries.forEach { entry -> entry.target?.let { target -> put(entry.source, target) } }
    }
    writeProjectJson(projectDirectory, termsPath, encodeTable(terms, pretty))
}

private inline fun <reified T> encodeTable(value: T, pretty: Boolean): String =
    if (pretty) PrettyJson.encodeToString(value) else MCTJson.encodeToString(value)

context(_: EnvHolder)
private fun writeProjectJson(projectDirectory: String, path: String, text: String) {
    writeAtomically(fs, resolveProjectPath(projectDirectory, path).toPath()) { temp ->
        fs.write(temp) { writeUtf8(text) }
    }
}
