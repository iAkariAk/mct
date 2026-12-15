package mct.util.io

import mct.FSHolder
import mct.fs
import okio.*
import okio.Path.Companion.DIRECTORY_SEPARATOR
import okio.Path.Companion.toPath

internal const val BUFFER_SIZE = 0x20000 // 128KiB

@Suppress("ObjectPropertyName")
private val _ROOT = "/".toPath()

@Suppress("ObjectPropertyName")
private val _CURRENT_PATH = ".".toPath()

@Suppress("UnusedReceiverParameter")
companion val Path.ROOT: Path get() = _ROOT

@Suppress("UnusedReceiverParameter")
companion val Path.CURRENT_PATH: Path get() = _CURRENT_PATH


fun List<String>.toPath(): Path = joinToString(DIRECTORY_SEPARATOR).toPath()

fun Path.unixString() = segments.joinToString("/")
fun Path.appendAfterName(suffix: String): Path = (segments.subList(0, segments.size - 1) + (filename + suffix)).toPath()

// aka. nameWithoutExtension
val Path.filename get() = segments.lastOrNull()
val Path.stem get() = name.substringBeforeLast(".")
val Path.extension get() = name.substringAfterLast(".")
fun Path.startsWith(prefix: String) = name.endsWith(prefix)
fun Path.endsWith(suffix: String) = name.endsWith(suffix)

fun Path.relativeToIfRelative(parent: Path): Path = when {
    isAbsolute || parent.isRelative -> this
    else -> relativeTo(parent)
}

inline fun Path.readText(fs: FileSystem) = fs.read(this, BufferedSource::readUtf8)
inline fun Path.readBytes(fs: FileSystem) = fs.read(this, BufferedSource::readByteArray)

context(fs: FileSystem)
inline fun Path.readText() = readText(fs)

inline fun Path.writeText(content: String, fs: FileSystem) = fs.write(this) {
    writeUtf8(content)
}

inline fun Path.writeBytes(bytes: ByteArray, fs: FileSystem) = fs.write(this) {
    write(bytes)
}

context(fs: FileSystem)
inline fun Path.writeText(content: String) = writeText(content, fs)

context(fs: FileSystem)
inline fun Path.writeBytes(bytes: ByteArray) = writeBytes(bytes, fs)

context(_: FSHolder)
fun Path.copyToRecursively(target: Path) {
    if (fs.metadata(this).isDirectory) {
        fs.createDirectories(target)
        fs.list(this).forEach { entry ->
            entry.copyToRecursively(target / entry.name)
        }
    } else {
        fs.copy(this, target)
    }
}

fun crossFSCopyRecursively(
    sourceFS: FileSystem,
    source: Path,
    targetFS: FileSystem,
    target: Path
) {
    if (sourceFS.metadata(source).isDirectory) {
        targetFS.createDirectories(target)
        sourceFS.list(source).forEach { entry ->
            crossFSCopyRecursively(sourceFS, entry, targetFS, target / entry.name)
        }
    } else {
        sourceFS.source(source).buffer().use { source ->
            targetFS.sink(target).use(source::readAll)
        }
    }
}
