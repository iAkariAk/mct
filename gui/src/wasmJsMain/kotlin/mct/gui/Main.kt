@file:OptIn(ExperimentalWasmJsInterop::class)

package mct.gui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.LoadedFont
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeViewport
import kotlinx.coroutines.await
import mct.gui.components.AppTitleBar
import mct.gui.components.AppTitleBarAccent
import mct.gui.model.GuiSettings
import mct.gui.platform.WorkspaceButton
import mct.gui.platform.WorkspaceGate
import web.window.WindowTarget
import web.window._blank
import web.window.window
import kotlin.js.Promise

private external fun fetch(url: String): Promise<FontResponse>
private external interface FontResponse : JsAny {
    fun arrayBuffer(): Promise<JsAny>
}
@JsName("Uint8Array")
private external class FontBytes(buffer: JsAny) : JsAny {
    val length: Int
    fun at(index: Int): Int
}

private fun openProjectPage() {
    window.open("https://github.com/iAkariAk/mct", WindowTarget._blank)
}

suspend fun main() {
    val data = FontBytes(fetch("./LXGWWenKaiMonoLite-Regular.ttf").await().arrayBuffer().await())
    val bytes = ByteArray(data.length) { data.at(it).toByte() }
    val family = FontFamily(LoadedFont("LXGW WenKai Mono Lite", { bytes }, FontWeight.Normal, FontStyle.Normal))
    ComposeViewport {
        val base = Typography()
        val typography = remember(family) {
            Typography(
                headlineLarge = base.headlineLarge.copy(fontFamily = family),
                titleMedium = base.titleMedium.copy(fontFamily = family),
                bodyLarge = base.bodyLarge.copy(fontFamily = family),
                bodySmall = base.bodySmall.copy(fontFamily = family),
                labelLarge = base.labelLarge.copy(fontFamily = family),
            )
        }
        GuiTheme(contentShape = RectangleShape, typography = typography) {
            WorkspaceGate { directory ->
                val vm = remember { AppViewModel() }
                Column(Modifier.fillMaxSize()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface),
                    ) {
                        AppTitleBar(
                            modifier = Modifier.fillMaxWidth().height(56.dp).padding(start = 16.dp),
                            consoleVisible = vm.consoleVisible,
                            onOpenSettings = { vm.settingsVisible = !vm.settingsVisible },
                            onToggleConsole = { vm.consoleVisible = !vm.consoleVisible },
                            onOpenProjectPage = { openProjectPage() },
                            totalTokenConsume = { vm.translation.totalTokenConsume },
                            lastTokenConsume = { vm.translation.lastTokenConsume },
                            windowControls = { WorkspaceButton(directory, !vm.operations.isRunning) },
                        )
                        AppTitleBarAccent(GuiSettings.isRainbowTheme)
                    }
                    Box(Modifier.weight(1f)) {
                        App(vm)
                    }
                }
            }
        }
    }
}
