package mct.gui.components

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState

/** Desktop window chrome: the shared title row in a draggable area plus window controls, which stay in `desktopMain`. */
@Composable
fun FrameWindowScope.WindowTitleBar(
    windowState: WindowState,
    onCloseRequest: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onToggleConsole: () -> Unit = {},
    consoleVisible: Boolean = false,
    rainbowAccent: Boolean = false,
    onOpenProjectPage: () -> Unit = {},
    totalTokenConsume: () -> Long = { 0L },
    lastTokenConsume: () -> Int = { 0 },
) {
    val isMax = windowState.placement == WindowPlacement.Maximized
    val motionScheme = MaterialTheme.motionScheme
    // `applyNativeWindowFrame` restores the frame styles on Windows so the platform animates this switch; elsewhere it is instant.
    val toggleMax = {
        windowState.placement = if (isMax) WindowPlacement.Floating else WindowPlacement.Maximized
    }

    Column(Modifier.fillMaxWidth()) {
        WindowDraggableArea(Modifier.fillMaxWidth()) {
            AppTitleBar(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp)
                    .padding(start = 12.dp),
                consoleVisible = consoleVisible,
                onOpenSettings = onOpenSettings,
                onToggleConsole = onToggleConsole,
                onOpenProjectPage = onOpenProjectPage,
                totalTokenConsume = totalTokenConsume,
                lastTokenConsume = lastTokenConsume,
            ) {
                WinCtlBtn(onClick = { windowState.isMinimized = true }) {
                    Box(Modifier.size(14.dp, 2.dp).background(Color.White, RectangleShape))
                }
                WinCtlBtn(onClick = { toggleMax() }) {
                    AnimatedContent(
                        targetState = isMax,
                        transitionSpec = {
                            val enter = fadeIn(animationSpec = motionScheme.fastEffectsSpec()) +
                                    scaleIn(animationSpec = motionScheme.fastSpatialSpec(), initialScale = 0.85f)
                            val exit = fadeOut(animationSpec = motionScheme.fastEffectsSpec()) +
                                    scaleOut(animationSpec = motionScheme.fastSpatialSpec(), targetScale = 0.85f)
                            enter togetherWith exit
                        },
                        label = "max-btn"
                    ) { maxd ->
                        if (maxd)
                            Box(
                                Modifier.size(12.dp).border(2.dp, Color.White, RectangleShape).padding(2.dp)
                                    .then(Modifier.fillMaxSize()).background(Color.White, RectangleShape)
                            )
                        else
                            Box(Modifier.size(12.dp).border(2.dp, Color.White, RectangleShape))
                    }
                }
                WinCtlBtn(onClick = onCloseRequest, isClose = true) {
                    Icon(Icons.Outlined.Close, contentDescription = "关闭", modifier = Modifier.size(16.dp))
                }
            }
        }
        // Gate the ambient animation on visibility, or it keeps a 60fps transition alive while minimized.
        AppTitleBarAccent(rainbowAccent && !windowState.isMinimized)
    }
}
