package mct.gui.util

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import com.kmpalette.palette.graphics.Palette
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import mct.gui.model.GuiSettings
import mct.gui.platform.ImageSamples
import mct.gui.platform.decodeImagePixels
import mct.gui.platform.ioDispatcher
import mct.gui.platform.loadWallpaperPixels
import mct.gui.services.ThemeSettings
import mct.gui.services.themeSetting

object ThemeState {
    var colorScheme: ColorScheme? by mutableStateOf(null)

    /** Latest system light/dark state, so runtime picks build a scheme matching it. */
    var isDark by mutableStateOf(true)
        private set

    private fun applyArgb(argb: Int, isDark: Boolean) {
        colorScheme = dynamicColorScheme(
            seedColor = Color(argb),
            isDark = isDark,
            style = PaletteStyle.Vibrant,
        )
    }

    fun applySeedArgb(argb: Int) {
        GuiSettings.seedColorArgb = argb
        GuiSettings.isDynamicThemeEnabled = true
        applyArgb(argb, isDark)
    }

    fun restoreFromSettings(isDark: Boolean) {
        this.isDark = isDark
        val argb = GuiSettings.seedColorArgb
        if (argb != 0) applyArgb(argb, isDark)
    }

    fun reset() {
        GuiSettings.seedColorArgb = 0
        GuiSettings.isDynamicThemeEnabled = false
        colorScheme = null
    }
}

/** 128×128 is plenty for KMPalette to find vibrant/muted swatches. */
private const val SAMPLE_SIZE = 128

/** Loading/extraction lifecycle for the settings sheet; the seed colour lives in [ThemeState], and decoding is a platform seam (Skia vs `BitmapFactory`) yielding the same swatch input. */
class ImageThemeState {
    var isProcessing by mutableStateOf(false)
    var errorMessage by mutableStateOf<String?>(null)

    suspend fun loadFromPath(path: String) =
        load(failure = "无法从图片中提取主题色") { decodeImagePixels(path, SAMPLE_SIZE) }

    /** Desktop-only in practice: [mct.gui.platform.supportsWallpaperTheme] hides the button elsewhere. */
    suspend fun loadFromWallpaper() =
        load(failure = "无法读取壁纸") { loadWallpaperPixels(SAMPLE_SIZE) }

    private suspend inline fun load(failure: String, decode: () -> ImageSamples?) {
        isProcessing = true
        errorMessage = null
        try {
            val samples = decode()
            val rgb = samples?.let {
                val palette = Palette.from(it.pixels, it.width, it.height)
                    .maximumColorCount(16)
                    .generate()
                palette.vibrantSwatch?.rgb
                    ?: palette.mutedSwatch?.rgb
                    ?: palette.dominantSwatch?.rgb
                    ?: palette.darkVibrantSwatch?.rgb
                    ?: palette.lightMutedSwatch?.rgb
            }
            if (rgb != null) {
                ThemeState.applySeedArgb(rgb)
                persistTheme()
            } else {
                errorMessage = failure
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorMessage = "处理失败: ${e.message}"
        } finally {
            isProcessing = false
        }
    }

    suspend fun reset() {
        isProcessing = false
        errorMessage = null
        ThemeState.reset()
        persistTheme()
    }

    /** Write right away: picking a colour is deliberate and should not wait for the auto-save debounce. */
    private suspend fun persistTheme() = withContext(ioDispatcher) {
        themeSetting.save(
            ThemeSettings(
                seedColorArgb = GuiSettings.seedColorArgb,
                isDynamicThemeEnabled = GuiSettings.isDynamicThemeEnabled,
                isRainbowTheme = GuiSettings.isRainbowTheme,
            )
        )
    }
}

@Composable
fun rememberImageThemeState(): ImageThemeState = remember { ImageThemeState() }
