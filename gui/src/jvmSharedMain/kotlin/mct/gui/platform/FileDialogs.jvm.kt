package mct.gui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.dialogs.compose.rememberFileSaverLauncher

@Composable
actual fun rememberSavePathLauncher(onPath: (String) -> Unit): SavePathLauncher {
    val current = rememberUpdatedState(onPath)
    val saver = rememberFileSaverLauncher(FileKitDialogSettings.createDefault()) { file: PlatformFile? ->
        file?.let { current.value(platformPathOf(it)) }
    }
    return remember(saver) {
        SavePathLauncher { name, extension -> saver.launch(suggestedName = name, defaultExtension = extension) }
    }
}

@Composable
actual fun rememberOpenPathPicker(filter: OpenFilter, onPath: (String) -> Unit): PathPickerLauncher {
    val current = rememberUpdatedState(onPath)
    val type = when (filter) {
        OpenFilter.AnyFile -> FileKitType.File()
        OpenFilter.Image -> FileKitType.Image
        else -> FileKitType.File(filter.extensions)
    }
    val picker = rememberFilePickerLauncher(type = type) { file: PlatformFile? ->
        file?.let { current.value(platformPathOf(it)) }
    }
    return remember(picker) { PathPickerLauncher { picker.launch() } }
}

@Composable
actual fun rememberOutputPathPicker(name: String, onPath: (String) -> Unit) =
    rememberDirectoryPathPicker { onPath(mct.gui.util.joinPath(it, name)) }

expect fun platformPathOf(file: PlatformFile): String

actual suspend fun checkPathExists(path: String): Boolean = mct.gui.util.pathExists(path)
