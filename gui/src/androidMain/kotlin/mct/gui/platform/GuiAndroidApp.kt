package mct.gui.platform

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalUriHandler
import mct.gui.App
import mct.gui.AppViewModel
import mct.gui.GuiTheme
import mct.gui.model.GuiSettings
import mct.gui.services.ClientManager
import org.koin.compose.koinInject

/** Lives in the GUI module so the app module needs neither the Compose compiler nor a composable of its own. */
@Composable
fun GuiAndroidApp(modifier: Modifier = Modifier) {
    val clientManager = koinInject<ClientManager>()
    val vm = remember { AppViewModel(clientManager) }
    val project = vm.project

    // Inside the project its NavDisplay handles back; outside, back closes it or the activity leaves with it open.
    BackHandler(enabled = project.opened != null) { project.close() }

    val uriHandler = LocalUriHandler.current
    // Square: the window is the whole screen, so a corner radius would leave the system-bar area unpainted.
    GuiTheme(RectangleShape) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(modifier.fillMaxSize()) {
                AndroidTitleBar(
                    consoleVisible = vm.consoleVisible,
                    onOpenSettings = { vm.settingsVisible = !vm.settingsVisible },
                    onToggleConsole = { vm.consoleVisible = !vm.consoleVisible },
                    rainbowAccent = GuiSettings.isRainbowTheme,
                    onOpenProjectPage = { uriHandler.openUri("https://github.com/iAkariAk/mct") },
                    totalTokenConsume = { vm.translation.totalTokenConsume },
                    lastTokenConsume = { vm.translation.lastTokenConsume },
                )
                Box(Modifier.weight(1f).padding(shellBottomInsetPadding())) {
                    App(vm)
                }
            }
        }
    }
}
