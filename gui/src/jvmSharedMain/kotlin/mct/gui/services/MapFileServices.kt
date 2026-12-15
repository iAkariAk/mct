package mct.gui.services

import kotlinx.coroutines.withContext
import mct.EnvHolder
import mct.fs
import mct.gui.platform.ioDispatcher
import mct.gui.service.core.writeAtomically
import mct.map.MapFile
import okio.Path.Companion.toPath

// `mct kit map` on the CLI's own model: [MapFile] and `mct.map` decode, quantize and encode.
context(_: EnvHolder)
suspend fun readMapFile(path: String): MapFile = withContext(ioDispatcher) {
    MapFile.decodeFromFile(path.toPath())
}

/** World data the user can lose, so it goes through the same temp-then-move as every replaced file. */
context(_: EnvHolder)
suspend fun writeMapFile(path: String, mapFile: MapFile) = withContext(ioDispatcher) {
    writeAtomically(fs, path.toPath()) { temp ->
        mapFile.encodeToFile(temp)
    }
}

context(_: EnvHolder)
suspend fun writeMapImageFile(path: String, bytes: ByteArray) = withContext(ioDispatcher) {
    writeAtomically(fs, path.toPath()) { temp ->
        fs.write(temp) { write(bytes) }
    }
}
