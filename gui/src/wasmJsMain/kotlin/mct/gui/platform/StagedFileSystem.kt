package mct.gui.platform

import mct.gui.service.DirectoryEntry
import okio.*
import okio.Path.Companion.toPath

internal class StagedFileSystem(
    listings: Map<String, List<DirectoryEntry>>,
): FileSystem() {
    private val roots = mutableMapOf<Path, FileMetadata>()
    private val children = mutableMapOf<Path, MutableSet<Path>>()

    init {
        directory("/".toPath())
        for ((name, entries) in listings) {
            val parent = name.toPath()
            directory(parent)
            for ((child, kind) in entries) {
                val path = parent / child
                if (kind) directory(path) else {
                    roots[path] = FileMetadata(isRegularFile = true)
                    children.getValue(parent).add(path)
                }
            }
        }
    }

    private fun directory(path: Path) {
        if (path in roots) return
        roots[path] = FileMetadata(isDirectory = true)
        children[path] = mutableSetOf()
        path.parent?.let {
            directory(it)
            children.getOrPut(it) { mutableSetOf() } += path
        }
    }

    override fun metadataOrNull(path: Path): FileMetadata? = roots[path]

    override fun list(dir: Path): List<Path> = children[dir]?.toList() ?: throw IOException("Not a directory: $dir")

    override fun listOrNull(dir: Path): List<Path>? = children[dir]?.toList()

    override fun source(file: Path): Source = throw IOException("Browser UI cannot read staged files: $file")

    override fun sink(file: Path, mustCreate: Boolean): Sink = throw IOException("Browser UI cannot write staged files: $file")

    override fun appendingSink(file: Path, mustExist: Boolean): Sink = throw IOException("Browser UI cannot write staged files: $file")

    override fun createDirectory(dir: Path, mustCreate: Boolean): Unit = throw IOException("Read-only metadata view")

    override fun atomicMove(source: Path, target: Path) = throw IOException("Read-only staged view")

    override fun delete(path: Path, mustExist: Boolean) = throw IOException("Read-only staged view")

    override fun canonicalize(path: Path): Path = path

    override fun openReadOnly(file: Path): FileHandle = throw IOException("Browser UI cannot read staged files: $file")

    override fun openReadWrite(file: Path, mustCreate: Boolean, mustExist: Boolean): FileHandle =
        throw IOException("Read-only staged view")

    override fun createSymlink(source: Path, target: Path) = throw IOException("Read-only staged view")
}
