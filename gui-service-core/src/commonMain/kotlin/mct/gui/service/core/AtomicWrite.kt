package mct.gui.service.core

import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import kotlin.uuid.Uuid

fun writeAtomically(fs: FileSystem, target: Path, write: (Path) -> Unit) {
    val parent = target.parent ?: ".".toPath()
    fs.createDirectories(parent)
    val temp = parent / "${target.name}.${Uuid.random()}.tmp"
    try {
        write(temp)
        fs.atomicMove(temp, target)
    } catch (failure: Throwable) {
        try {
            fs.delete(temp)
        } catch (cleanup: Throwable) {
            failure.addSuppressed(cleanup)
        }
        throw failure
    }
}
