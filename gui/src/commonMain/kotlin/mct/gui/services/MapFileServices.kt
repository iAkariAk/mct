package mct.gui.services

import io.github.yuroyami.kiteimage.KiteBitmap
import io.github.yuroyami.kiteimage.KiteImage
import kotlinx.coroutines.withContext
import mct.Env
import mct.gui.model.MapImageFormat
import mct.gui.platform.ioDispatcher
import mct.gui.util.writeAtomically
import mct.map.MapColors
import mct.map.MapFile
import okio.Path.Companion.toPath

// `mct kit map` on the CLI's own model: [MapFile] and `mct.map` decode, quantize and encode; KiteImage only renders previews.
context(env: Env)
suspend fun readMapFile(path: String): MapFile = withContext(ioDispatcher) {
    context(env) { MapFile.decodeFromFile(path.toPath()) }
}

/** World data the user can lose, so it goes through the same temp-then-move as every replaced file. */
context(env: Env)
suspend fun writeMapFile(path: String, mapFile: MapFile) = withContext(ioDispatcher) {
    writeAtomically(env.fs, path.toPath()) { temp ->
        context(env) { mapFile.encodeToFile(temp) }
    }
}

context(env: Env)
suspend fun writeMapImage(path: String, bytes: ByteArray) = withContext(ioDispatcher) {
    writeAtomically(env.fs, path.toPath()) { temp ->
        env.fs.write(temp) { write(bytes) }
    }
}

// Built from the map's stored colors, never an imported file, so the quantization an edit goes through is visible in the preview.
fun mapBitmap(mapFile: MapFile): KiteBitmap = KiteBitmap(
    MapFile.MAP_SIZE,
    MapFile.MAP_SIZE,
    mapFile.data.colors.toRGBArray(0xFF.toByte()),
)

// Matches the CLI's `map edit`: quantizes to Minecraft's 61 base colors × 4 shades and rejects any size other than the 128×128 canvas.
fun mapColors(bitmap: KiteBitmap): MapColors {
    require(bitmap.width == MapFile.MAP_SIZE && bitmap.height == MapFile.MAP_SIZE) {
        "图片尺寸必须是 ${MapFile.MAP_SIZE}×${MapFile.MAP_SIZE}，当前为 ${bitmap.width}×${bitmap.height}"
    }
    return MapColors.fromRGBArray(bitmap.argb)
}

/** The same codecs `mct kit map view` uses. */
fun encodeMapImage(bitmap: KiteBitmap, format: MapImageFormat): ByteArray = when (format) {
    MapImageFormat.Png -> KiteImage.encodePng(bitmap)
    MapImageFormat.Bmp -> KiteImage.encodeBmp(bitmap)
    MapImageFormat.Jpeg -> KiteImage.encodeJpeg(bitmap)
    MapImageFormat.Gif -> KiteImage.encodeGif(bitmap)
}

// EXIF orientation applied so a rotated photo is not placed sideways; any KiteImage-readable format is accepted, as in `mct kit map edit`.
fun decodeMapImage(bytes: ByteArray): KiteBitmap = KiteImage.decode(bytes, applyOrientation = true)

fun mapSummary(mapFile: MapFile): String = buildString {
    append("DataVersion ${mapFile.dataVersion}")
    append(" · 缩放 ${mapFile.data.scale}")
    append(" · ${mapFile.data.dimension}")
    append(" · 中心 (${mapFile.data.xCenter}, ${mapFile.data.zCenter})")
    append(if (mapFile.data.locked) " · 已锁定" else " · 未锁定")
    if (mapFile.data.banners.isNotEmpty()) append(" · 旗帜 ${mapFile.data.banners.size}")
    if (mapFile.data.frames.isNotEmpty()) append(" · 展示框 ${mapFile.data.frames.size}")
}
