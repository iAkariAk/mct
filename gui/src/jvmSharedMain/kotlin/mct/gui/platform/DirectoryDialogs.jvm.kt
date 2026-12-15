package mct.gui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.compose.rememberDirectoryPickerLauncher

@Composable
actual fun rememberDirectoryPathPicker(onPath: (String) -> Unit): PathPickerLauncher {
    val current = rememberUpdatedState(onPath)
    val picker = rememberDirectoryPickerLauncher { file: PlatformFile? ->
        file?.let { current.value(platformPathOf(it)) }
    }
    return remember(picker) { PathPickerLauncher { picker.launch() } }
}
