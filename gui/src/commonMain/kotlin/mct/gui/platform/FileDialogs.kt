package mct.gui.platform

import androidx.compose.runtime.Composable

class SavePathLauncher internal constructor(private val launchPicker: (suggestedName: String, defaultExtension: String) -> Unit) {
    fun launch(suggestedName: String = "", defaultExtension: String = "json") = launchPicker(suggestedName, defaultExtension)
}

@Composable
expect fun rememberSavePathLauncher(onPath: (String) -> Unit): SavePathLauncher

enum class OpenFilter(val extensions: List<String>) {
    AnyFile(emptyList()), Json(listOf("json")), Dat(listOf("dat")),
    Image(listOf("png", "jpg", "jpeg", "webp", "bmp", "gif"))
}

@Composable
expect fun rememberOpenPathPicker(filter: OpenFilter = OpenFilter.AnyFile, onPath: (String) -> Unit): PathPickerLauncher

@Composable
expect fun rememberOutputPathPicker(name: String, onPath: (String) -> Unit): PathPickerLauncher
