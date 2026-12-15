@file:OptIn(ExperimentalWasmJsInterop::class)

package mct.gui.platform

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import mct.gui.service.BackendEvent
import mct.gui.service.DirectoryEntry
import mct.gui.service.web.WebGuiBackend
import mct.gui.service.web.browserPathExists
import mct.gui.services.GuiBackend
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath

internal object WasmFiles {
    private val listings = mutableMapOf<String, List<DirectoryEntry>>()
    var fs: FileSystem = StagedFileSystem(listings)
        private set

    fun record(path: String, rows: List<DirectoryEntry>) {
        listings[path] = rows
        fs = StagedFileSystem(listings)
    }
}

actual val platformFileSystem: FileSystem get() = WasmFiles.fs

actual val ioDispatcher: CoroutineDispatcher get() = Dispatchers.Default

actual val settingsDirectory: Path get() = "/.mct".toPath()

actual val appWorkingDirectory: String get() = "/"

actual val supportsWallpaperTheme: Boolean get() = false

actual fun revealInFileExplorer(path: String): Boolean = false

actual suspend fun decodeImagePixels(path: String, maxSize: Int): ImageSamples? = null

actual suspend fun loadWallpaperPixels(maxSize: Int): ImageSamples? = null

actual fun createGuiBackend(onEvent: (BackendEvent) -> Unit): GuiBackend = WebGuiBackend(WasmFiles::record, onEvent)

actual suspend fun checkPathExists(path: String): Boolean =
    browserPathExists(path)
