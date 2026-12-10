package mct.gui.services

import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import mct.Env
import mct.cli.cmd.project.MCTToml
import mct.cli.cmd.project.ProjectConfig
import mct.gui.model.ProjectTranslationEngine
import mct.gui.platform.ioDispatcher
import mct.gui.util.*
import okio.Path.Companion.toPath

// [projectDirectory] is the CLI working directory, in which the CLI creates `[projectDirectory]/[name]`; returns that root.
context(env: Env)
suspend fun initialiseProject(
    projectDirectory: String,
    name: String,
    source: String,
    engine: ProjectTranslationEngine,
): String {
    require(projectDirectory.isNotBlank()) { "请选择 CLI 工作目录" }
    val nameError = projectNameError(name)
    require(nameError == null) { nameError.orEmpty() }
    require(source.isNotBlank()) { "请选择源存档目录" }

    val workingDirectory = absolutePathOf(projectDirectory).toPath().normalized()
    require(isDirectory(workingDirectory.toString())) { "CLI 工作目录不存在: $workingDirectory" }

    val projectName = name.trim()
    val projectRoot = (workingDirectory / projectName).normalized()
    require(projectRoot.parent == workingDirectory) {
        "项目名称解析后不在工作目录内: $projectRoot"
    }

    // The CLI creates `projectRoot/src` before walking the source tree; a source containing it makes the copy recurse into itself.
    val sourceRoot = absolutePathOf(source).toPath().normalized()
    val sourcePrefix = "$sourceRoot${okio.Path.DIRECTORY_SEPARATOR}"
    val projectPrefix = "$projectRoot${okio.Path.DIRECTORY_SEPARATOR}"
    require(!"$projectRoot${okio.Path.DIRECTORY_SEPARATOR}src".startsWith(sourcePrefix)) {
        "源存档不能是项目目录或其上级目录（会产生自我拷贝）"
    }
    require(!sourceRoot.toString().startsWith(projectPrefix)) {
        "源存档不能位于项目目录内"
    }

    runCliCommand(
        listOf(
            "project", "init", projectName,
            // `project init` takes `--project-dir` as the directory it creates `[name]` under, so pass the working directory, not the derived root.
            "--project-dir", workingDirectory.toString(),
            "--from", sourceRoot.toString(),
            "--translation-engine", engine.key,
        ),
    )

    require(isRegularFile(joinPath(projectRoot.toString(), PROJECT_FILE))) {
        "CLI 未创建 $PROJECT_FILE，请检查上方输出"
    }
    return projectRoot.toString()
}

context(env: Env)
suspend fun downloadProject(projectDirectory: String) =
    runProjectCommand(projectDirectory, "download")

context(env: Env)
suspend fun updateProject(projectDirectory: String) =
    runProjectCommand(projectDirectory, "update")

context(env: Env)
suspend fun checkProject(projectDirectory: String) =
    runProjectCommand(projectDirectory, "check")

context(env: Env)
suspend fun preprocessProject(projectDirectory: String) =
    runProjectCommand(projectDirectory, "preprocessing")

context(env: Env)
suspend fun extractProjectTerms(projectDirectory: String) =
    runProjectCommand(projectDirectory, "term")

context(env: Env)
suspend fun translateProject(projectDirectory: String) =
    runProjectCommand(projectDirectory, "translate")

context(env: Env)
suspend fun buildProject(projectDirectory: String) =
    runProjectCommand(projectDirectory, "build")

context(env: Env)
suspend fun assembleProjectPatch(projectDirectory: String) =
    runProjectCommand(projectDirectory, "patch")

context(env: Env)
private suspend fun runProjectCommand(projectDirectory: String, command: String) {
    val root = requireProjectRoot(projectDirectory)
    runCliCommand(listOf("project", command, "--project-dir", root))
}

// In-process `mct` run; an expect because the implementation swaps `System.out` to capture output on both JVM targets.
context(env: Env)
internal expect suspend fun runCliCommand(arguments: List<String>)

// Read via the CLI's own [MCTToml], so the GUI accepts exactly the files the CLI does.
context(env: Env)
suspend fun readProjectConfig(projectDirectory: String): ProjectConfig = withContext(ioDispatcher) {
    val path = joinPath(requireProjectRoot(projectDirectory), PROJECT_FILE)
    env.logger.info { "读取项目配置: $path" }
    val text = env.fs.read(path.toPath()) { readUtf8() }
    val config = MCTToml.decodeFromString<ProjectConfig>(text)
    // `EnvvarString` already expanded `@NAME`; rereading as plain strings keeps the reference so a save cannot leak the secret into `mct.toml`.
    val raw = runCatching { MCTToml.decodeFromString<RawAiConfig>(text).ai }.getOrNull()
        ?: return@withContext config
    config.copy(
        ai = config.ai.copy(
            envApiUrl = lazyOf(raw.apiUrl ?: config.ai.apiUrl),
            envToken = lazyOf(raw.token ?: config.ai.token),
            envModel = lazyOf(raw.model ?: config.ai.model),
        ),
    )
}

/** `[ai]` credentials exactly as written, `@NAME` references included. */
@Serializable
private data class RawAiConfig(val ai: RawAiSection = RawAiSection())

@Serializable
private data class RawAiSection(
    @SerialName("api_url") val apiUrl: String? = null,
    val token: String? = null,
    val model: String? = null,
)

// ktoml's encoder emits one surplus newline for `@TomlMultiline` `ai.literature_style`; dropping it keeps repeated saves idempotent.
// The text is decoded once before writing because ktoml does not escape every backslash, and a value its own reader rejects would break the CLI.
context(env: Env)
suspend fun writeProjectConfig(projectDirectory: String, config: ProjectConfig) = withContext(ioDispatcher) {
    val path = joinPath(requireProjectRoot(projectDirectory), PROJECT_FILE)
    val encoded = config.copy(
        ai = config.ai.copy(literatureStyle = config.ai.literatureStyle.removeSuffix("\n")),
    )
    val text = MCTToml.encodeToString(encoded)
    runCatching { MCTToml.decodeFromString<ProjectConfig>(text) }.onFailure { cause ->
        throw IllegalArgumentException(
            "$PROJECT_FILE 的取值无法被 CLI 读回（${cause.message}），已取消保存；" +
                    "请检查是否含有反斜杠转义序列（如 \\u、\\U）",
            cause,
        )
    }
    writeAtomically(env.fs, path.toPath()) { temp ->
        env.fs.write(temp) { writeUtf8(text) }
    }
    env.logger.info { "已写入项目配置: $path" }
}
