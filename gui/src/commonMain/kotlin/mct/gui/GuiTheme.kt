package mct.gui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import mct.gui.model.GuiSettings
import mct.gui.util.ThemeState

/** Persisted dynamic scheme when enabled, else plain light/dark, clipped into [contentShape]; desktop passes a square shape while maximized so the radius does not carve transparent notches. */
@Composable
fun GuiTheme(
    contentShape: Shape = MaterialTheme.shapes.medium,
    typography: Typography = Typography(),
    content: @Composable () -> Unit,
) {
    val isDark = isSystemInDarkTheme()

    LaunchedEffect(isDark, GuiSettings.seedColorArgb) {
        ThemeState.restoreFromSettings(isDark)
    }

    val dynamicScheme = if (GuiSettings.isDynamicThemeEnabled) ThemeState.colorScheme else null
    val colorScheme = dynamicScheme ?: if (isDark) darkColorScheme() else lightColorScheme()

    MaterialTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        typography = typography,
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().clip(contentShape),
            color = MaterialTheme.colorScheme.background
        ) { content() }
    }
}
