package mct.gui.platform

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable

/** Bottom inset only: the activity is edge to edge, and the top bar applies the status-bar inset itself. */
@Composable
actual fun shellBottomInsetPadding(): PaddingValues = WindowInsets.navigationBars.asPaddingValues()
