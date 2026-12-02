package mct.gui.util

import mct.gui.platform.appWorkingDirectory
import mct.gui.platform.platformFileSystem
import okio.Path
import okio.Path.Companion.toPath

/** Path helpers over [platformFileSystem]: okio replaces the JVM-only `java.io.File` and asks the same filesystem the CLI later opens, so a path accepted here is the path the run uses. */

/** Whether [path] exists, as a file or a directory. Unreadable parents read as "absent". */
fun pathExists(path: String): Boolean =
    runCatching { platformFileSystem.metadataOrNull(path.toPath()) != null }.getOrDefault(false)

fun isRegularFile(path: String): Boolean =
    runCatching { platformFileSystem.metadataOrNull(path.toPath())?.isRegularFile == true }.getOrDefault(false)

fun isDirectory(path: String): Boolean =
    runCatching { platformFileSystem.metadataOrNull(path.toPath())?.isDirectory == true }.getOrDefault(false)

fun absolutePathOf(path: String): String =
    if (path.toPath().isAbsolute) path else resolveAgainstWorkingDirectory(path)

fun joinPath(base: String, child: String): String = (base.toPath() / child).toString()

fun listJsonFiles(dir: String): List<String> = runCatching {
    platformFileSystem.list(dir.toPath())
        .filter { platformFileSystem.metadataOrNull(it)?.isRegularFile == true && it.name.endsWith(".json") }
        .map { it.toString() }
        .sorted()
}.getOrDefault(emptyList())

fun fileNameOf(path: String): String = runCatching { path.toPath().name }.getOrDefault(path)

fun resolveAgainstWorkingDirectory(path: String): String {
    val resolved = path.toPath()
    return if (resolved.isAbsolute) resolved.toString() else joinPath(appWorkingDirectory, path)
}

/** [path] itself or the nearest existing ancestor, `null` when nothing on the way up exists; tells a vanished project directory from a moved one, which decides whether history keeps it. */
fun existingAncestorOrNull(path: String): String? {
    var current: Path? = path.toPath()
    while (current != null) {
        if (pathExists(current.toString())) return current.toString()
        current = current.parent
    }
    return null
}
