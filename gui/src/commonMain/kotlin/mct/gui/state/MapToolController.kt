package mct.gui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import mct.Env
import mct.LoggerLevel
import mct.gui.model.MapImageFormat
import mct.gui.model.MapToolStatus
import mct.gui.platform.ioDispatcher
import mct.gui.services.*
import mct.map.MapFile
import okio.Path.Companion.toPath

/** Holds the decoded map (the preview shows its quantized `MapColors`); actions report through [status] because the page's scroll hides snackbars. */
class MapToolController(
    private val env: Env,
    private val operations: OperationRunner,
) {
    var mapFile by mutableStateOf<MapFile?>(null)
        private set

    /** Overwrite targets this path, not the path field, which may point elsewhere while the preview still shows this map. */
    var loadedPath by mutableStateOf<String?>(null)
        private set

    var status by mutableStateOf<MapToolStatus?>(null)
        private set

    fun load(path: String) = action {
        val decoded = context(env) { readMapFile(path) }
        mapFile = decoded
        loadedPath = path
        env.logger.info { "已加载地图文件: $path" }
        MapToolStatus("已加载地图文件: $path")
    }

    fun saveImage(output: String, format: MapImageFormat) = action {
        val bytes = encodeMapImage(mapBitmap(requireMap()), format)
        context(env) { writeMapImage(output, bytes) }
        env.logger.info { "已导出地图图像（${format.label}）: $output" }
        MapToolStatus("已导出地图图像（${format.label}）: $output")
    }

    /** The CLI's `map edit`: quantizes the image into the held map, replacing it so the preview shows the result. */
    fun overwriteImage(imagePath: String) = action {
        val map = requireMap()
        val path = loadedPath ?: error("请先加载地图文件")
        // Decode off the UI thread: `mapColors` checks size only after decoding, so a huge pick would freeze the window.
        val updated = withContext(ioDispatcher) {
            val bytes = env.fs.read(imagePath.toPath()) { readByteArray() }
            map.copy(data = map.data.copy(colors = mapColors(decodeMapImage(bytes))))
        }
        context(env) { writeMapFile(path, updated) }
        mapFile = updated
        env.logger.info { "已复写地图图像: $imagePath -> $path" }
        MapToolStatus("已复写地图图像: $path")
    }

    /** Failure is reported in-page (a snackbar would hide behind the page's scroll) and logged. */
    private fun action(block: suspend () -> MapToolStatus) = operations.launch {
        try {
            status = block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            env.logger.log(LoggerLevel.Error, e.stackTraceToString())
            status = MapToolStatus(e.message ?: "地图操作失败", error = true)
        }
    }

    private fun requireMap(): MapFile = mapFile ?: error("请先加载地图文件")
}
