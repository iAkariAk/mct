package mct.gui.services

import mct.gui.util.isRegularFile
import mct.gui.util.joinPath
import mct.gui.util.resolveAgainstWorkingDirectory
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

