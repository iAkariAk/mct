package mct.gui.platform

import kotlinx.coroutines.CoroutineDispatcher
import mct.gui.service.BackendEvent
import mct.gui.services.GuiBackend
import okio.FileSystem
import okio.Path

/** Web keeps a metadata view here. Use checkPathExists for live path checks. */
expect val platformFileSystem: FileSystem

/** commonMain's `Dispatchers` has no `IO`, so background file/network work goes through this seam. */
expect val ioDispatcher: CoroutineDispatcher

/** Directory holding `api-settings.json` and `theme-settings.json`. */
expect val settingsDirectory: Path

/** Base for relative paths: desktop uses the process working directory, Android the app's private files directory (its `/` is neither writable nor meaningful to the user). */
expect val appWorkingDirectory: String

/** Whether "从壁纸获取" can be offered; Android's wallpaper API is not reliably readable. */
expect val supportsWallpaperTheme: Boolean

expect fun revealInFileExplorer(path: String): Boolean

class ImageSamples(val pixels: IntArray, val width: Int, val height: Int)

expect suspend fun decodeImagePixels(path: String, maxSize: Int): ImageSamples?

expect suspend fun loadWallpaperPixels(maxSize: Int): ImageSamples?

/** In-process on desktop/Android, a Worker proxy on Web. */
expect fun createGuiBackend(onEvent: (BackendEvent) -> Unit): GuiBackend

expect suspend fun checkPathExists(path: String): Boolean
