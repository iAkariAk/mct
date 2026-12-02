package mct.gui.platform

import io.github.vinceglb.filekit.PlatformFile
import io.ktor.client.*
import kotlinx.coroutines.CoroutineDispatcher
import okio.FileSystem
import okio.Path

/** Host file system, okio's `SYSTEM` on both platforms, so every path the GUI handles is one the CLI can open too. */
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

expect fun formatEpochDate(epochMillis: Long): String

class ImageSamples(val pixels: IntArray, val width: Int, val height: Int)

expect suspend fun decodeImagePixels(path: String, maxSize: Int): ImageSamples?

expect suspend fun loadWallpaperPixels(maxSize: Int): ImageSamples?

/** HTTP client for the language-file download; retry and timeout policy live in the implementation. */
expect fun createDownloadClient(): HttpClient

expect fun copyZipEntry(zipPath: Path, entryName: String, target: Path)

/** Real file-system path of a picked file: Android returns `content://…` URIs services would treat as literal paths, so its implementation maps them back to `/storage/…`. */
expect fun platformPathOf(file: PlatformFile): String
