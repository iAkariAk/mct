package mct.gui.services

import mct.EnvHolder
import mct.gui.model.ProjectTranslationEngine
import mct.gui.util.absolutePathOf
import mct.gui.util.isDirectory
import mct.gui.util.isRegularFile
import mct.gui.util.joinPath
import okio.Path.Companion.toPath

// [projectDirectory] is the CLI working directory, in which the CLI creates `[projectDirectory]/[name]`; returns that root.
context(_: EnvHolder)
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
