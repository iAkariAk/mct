package mct.gui.platform

import androidx.compose.runtime.*

@Composable
actual fun rememberOpenPathPicker(filter: OpenFilter, onPath: (String) -> Unit): PathPickerLauncher =
    rememberBrowserPicker(PickMode.Open, filter, onPath = onPath)

@Composable
actual fun rememberOutputPathPicker(name: String, onPath: (String) -> Unit): PathPickerLauncher =
    rememberBrowserPicker(PickMode.Save, initial = name, onPath = onPath)

@Composable
actual fun rememberSavePathLauncher(onPath: (String) -> Unit): SavePathLauncher {
    var initial by remember { mutableStateOf("output.json") }
    var suffix by remember { mutableStateOf("json") }
    val picker = rememberBrowserPicker(PickMode.Save, initial = initial, extension = suffix, onPath = onPath)
    return remember(picker) {
        SavePathLauncher { name, extension ->
            suffix = extension
            initial = name.ifBlank { "output" } + if (extension.isEmpty()) "" else ".$extension"
            picker.launch()
        }
    }
}
