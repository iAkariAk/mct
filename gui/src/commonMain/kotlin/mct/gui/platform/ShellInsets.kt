package mct.gui.platform

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable

/** Padding the shell leaves at the bottom for platform chrome: zero on desktop; Android is edge to edge, and the floating navigation area needs the gesture-bar inset reserved inside the layout. */
@Composable
expect fun shellBottomInsetPadding(): PaddingValues
