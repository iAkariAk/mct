package mct.gui.services

import kotlinx.coroutines.withContext
import mct.Env
import mct.extra.ai.translator.TermTable
import mct.gui.model.ProjectTextEntry
import mct.gui.platform.ioDispatcher
import mct.gui.util.isRegularFile
import mct.gui.util.joinPath
import mct.gui.util.resolveAgainstWorkingDirectory
import mct.gui.util.writeAtomically
import mct.kit.TranslationMapping
import mct.serializer.MCTJson
import mct.serializer.PrettyJson
import okio.Path.Companion.toPath

/** Identifies a project root; the CLI (`ProjectCommands`) requires it in the project dir. */
const val PROJECT_FILE = "mct.toml"

/** Unmapped texts, written by `mct project update` (`ProjectCommands.MISSING`). */
const val PROJECT_MISSING_FILE = "missing.json"

// Rejecting `.`/`..` and separators keeps the CLI from resolving the project directory outside the working directory.
fun projectNameError(name: String): String? {
    val trimmed = name.trim()
    return when {
        trimmed.isEmpty() -> "请输入项目名称"
        trimmed == "." || trimmed == ".." -> "项目名称不能是 . 或 .."
        trimmed.any { it == '/' || it == '\\' } -> "项目名称不能包含路径分隔符"
        trimmed.endsWith(":") -> "项目名称不能以冒号结尾"
        // The name is positional, so a leading dash makes Clikt read it as options and fail the whole run.
        trimmed.startsWith("-") -> "项目名称不能以 - 开头"
        trimmed != name -> "项目名称首尾不能有空白字符"
        else -> null
    }
}

// Accepts the parent directory or the root itself (the one holding [PROJECT_FILE]).
fun requireProjectRoot(projectDirectory: String): String {
    require(projectDirectory.isNotBlank()) { "请选择项目目录" }
    val root = resolveAgainstWorkingDirectory(projectDirectory)
    require(isRegularFile(joinPath(root, PROJECT_FILE))) { "未找到 $PROJECT_FILE: $root" }
    return root
}

/** Resolve a path stored in `mct.toml`: relative paths hang off the project root, like the CLI. */
fun resolveProjectPath(projectDirectory: String, path: String): String =
    if (path.toPath().isAbsolute) path else joinPath(projectDirectory, path)

context(env: Env)
suspend fun readProjectMappings(projectDirectory: String, mappingsPath: String): List<ProjectTextEntry> =
    withContext(ioDispatcher) {
        val path = resolveProjectPath(projectDirectory, mappingsPath)
        if (!isRegularFile(path)) return@withContext emptyList()
        val mapping = MCTJson.decodeFromString<TranslationMapping>(env.fs.read(path.toPath()) { readUtf8() })
        env.logger.info { "已加载 ${mapping.size} 条映射: $path" }
        mapping.entries.map { ProjectTextEntry(it.key, it.value) }
    }

context(env: Env)
suspend fun readProjectMissing(projectDirectory: String): List<ProjectTextEntry> =
    withContext(ioDispatcher) {
        val path = joinPath(requireProjectRoot(projectDirectory), PROJECT_MISSING_FILE)
        if (!isRegularFile(path)) return@withContext emptyList()
        // Decoded as a `Set` (the CLI's pool) so a hand-edited file with repeated texts yields no duplicate list keys.
        val pool = MCTJson.decodeFromString<Set<String>>(env.fs.read(path.toPath()) { readUtf8() })
        env.logger.info { "已加载 ${pool.size} 条未映射文本: $path" }
        pool.map { ProjectTextEntry(it, null) }
    }

context(env: Env)
suspend fun readProjectTerms(projectDirectory: String, termsPath: String): List<ProjectTextEntry> =
    withContext(ioDispatcher) {
        val path = resolveProjectPath(projectDirectory, termsPath)
        if (!isRegularFile(path)) return@withContext emptyList()
        val terms = MCTJson.decodeFromString<TermTable>(env.fs.read(path.toPath()) { readUtf8() })
        env.logger.info { "已加载 ${terms.size} 条术语: $path" }
        terms.entries.map { ProjectTextEntry(it.key, it.value) }
    }

// The CLI's own shape and pretty-printing (`pretty_json`), so output matches what `mct project translate` writes.
context(env: Env)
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

context(env: Env)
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

context(env: Env)
private fun writeProjectJson(projectDirectory: String, path: String, text: String) {
    writeAtomically(env.fs, resolveProjectPath(projectDirectory, path).toPath()) { temp ->
        env.fs.write(temp) { writeUtf8(text) }
    }
}
