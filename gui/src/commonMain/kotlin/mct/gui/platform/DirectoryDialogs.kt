package mct.gui.platform

import androidx.compose.runtime.Composable

class PathPickerLauncher internal constructor(private val launchPicker: () -> Unit) {
    fun launch() = launchPicker()
}

@Composable
expect fun rememberDirectoryPathPicker(onPath: (String) -> Unit): PathPickerLauncher
