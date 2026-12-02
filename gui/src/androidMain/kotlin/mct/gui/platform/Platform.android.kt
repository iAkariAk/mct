package mct.gui.platform

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.absolutePath
import kotlinx.coroutines.withContext
import mct.gui.components.AppTitleBar
import mct.gui.components.AppTitleBarAccent
import mct.gui.services.apiModule
import okio.Path
import okio.Path.Companion.toPath
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin

/** Application context for `filesDir` and picked-document resolution, which have no `Context` to take it from. */
internal lateinit var appContext: Context
    private set

/** Call from `onCreate` before `setContent`: Koin must exist before the first composition and the app module does not see it. */
fun initAndroidPlatform(context: Context) {
    appContext = context.applicationContext
    if (GlobalContext.getOrNull() == null) {
        startKoin { modules(apiModule) }
    }
}

/** Settings live in the app's private storage; `/` is neither writable nor useful on Android. */
actual val settingsDirectory: Path get() = (appContext.filesDir.absolutePath + "/mct/").toPath()

/** Android's process working directory is `/`, which nothing can write to; relative paths resolve under app storage. */
actual val appWorkingDirectory: String get() = appContext.filesDir.absolutePath

/** Not offered: `WallpaperManager` needs broad storage permissions and some ROMs return a re-compressed image. */
actual val supportsWallpaperTheme: Boolean get() = false

actual fun formatEpochDate(epochMillis: Long): String =
    java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date(epochMillis))

/** No public reveal intent exists; the closest (`content://` via `FileProvider`) opens the file, not its folder. */
actual fun revealInFileExplorer(path: String): Boolean = false

/** `BitmapFactory` reads the header first, so a 4K image is downsampled before its pixels are allocated. */
actual suspend fun decodeImagePixels(path: String, maxSize: Int): ImageSamples? =
    withContext(ioDispatcher) {
        runCatching {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSize) sample *= 2
            val bitmap = android.graphics.BitmapFactory.decodeFile(
                path,
                android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
            ) ?: return@runCatching null

            val scale = minOf(1f, maxSize.toFloat() / maxOf(bitmap.width, bitmap.height))
            val sw = (bitmap.width * scale).toInt().coerceAtLeast(1)
            val sh = (bitmap.height * scale).toInt().coerceAtLeast(1)
            val scaled = android.graphics.Bitmap.createScaledBitmap(bitmap, sw, sh, true)
            try {
                val pixels = IntArray(sw * sh)
                scaled.getPixels(pixels, 0, sw, 0, 0, sw, sh)
                ImageSamples(pixels, sw, sh)
            } finally {
                if (scaled !== bitmap) scaled.recycle()
                bitmap.recycle()
            }
        }.getOrNull()
    }

/** Never reached: [supportsWallpaperTheme] is false, so the settings sheet hides the button. */
actual suspend fun loadWallpaperPixels(maxSize: Int): ImageSamples? = null

actual fun platformPathOf(file: PlatformFile): String = file.uriToRealPath() ?: file.absolutePath()

/** Android top bar: the shared title row plus accent strip; the system owns the window, so there is no drag handle. */
@Composable
fun AndroidTitleBar(
    consoleVisible: Boolean,
    onOpenSettings: () -> Unit,
    onToggleConsole: () -> Unit,
    rainbowAccent: Boolean = false,
    onOpenProjectPage: () -> Unit = {},
    totalTokenConsume: () -> Long = { 0L },
    lastTokenConsume: () -> Int = { 0 },
    modifier: Modifier = Modifier,
) {
    // The background is applied before the inset padding, so it paints behind the status bar.
    Column(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        AppTitleBar(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(start = 16.dp),
            consoleVisible = consoleVisible,
            onOpenSettings = onOpenSettings,
            onToggleConsole = onToggleConsole,
            onOpenProjectPage = onOpenProjectPage,
            totalTokenConsume = totalTokenConsume,
            lastTokenConsume = lastTokenConsume,
        )
        AppTitleBarAccent(rainbowAccent)
    }
}
