package mct.gui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldValue
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.adaptive.navigationsuite.rememberNavigationSuiteScaffoldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import mct.gui.model.Tab

private val CompactHeight = 480.dp

private val RailWidth = 600.dp

private val MinPageHeight = 200.dp

private val MinConsoleHeight = 96.dp

private val SuiteBarHeight = 80.dp

/** Height first because a rail needs height a short window lacks; width then picks compact (icon over label), medium (icon beside), or the rail. */
internal fun navigationSuiteTypeFor(width: Dp, height: Dp): NavigationSuiteType = when {
    height < CompactHeight -> NavigationSuiteType.ShortNavigationBarMedium
    width < RailWidth -> NavigationSuiteType.ShortNavigationBarCompact
    else -> NavigationSuiteType.NavigationRail
}

/** A short bar on phone-shaped windows, the library's rail on desktop; seven destinations exceed the spec's five-bar cap, so the bar scrolls. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppShell(
    selectedTab: Tab,
    onTabSelected: (Tab) -> Unit,
    consoleVisible: Boolean,
    tabs: List<Tab> = Tab.entries,
    consolePanel: @Composable (Modifier) -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    val scaffoldState = rememberNavigationSuiteScaffoldState()
    val motionScheme = MaterialTheme.motionScheme

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val suiteType = navigationSuiteTypeFor(maxWidth, maxHeight)
        val isBar = suiteType == NavigationSuiteType.ShortNavigationBarCompact ||
                suiteType == NavigationSuiteType.ShortNavigationBarMedium

        val barHeight = if (isBar) SuiteBarHeight else 0.dp
        val paneSpace = (maxHeight - barHeight).coerceAtLeast(0.dp)
        val showConsole = consoleVisible && paneSpace >= MinPageHeight + MinConsoleHeight

        // Reuse the scaffold's own visibility driver: it already slides the bar out for `Hidden` (console taking the whole height), so alpha and slide stay in step.
        val barAlpha by animateFloatAsState(
            targetValue = if (scaffoldState.targetValue == NavigationSuiteScaffoldValue.Hidden) 0f else 1f,
            animationSpec = motionScheme.defaultEffectsSpec(),
            label = "bar-fade",
        )

        NavigationArea(
            suiteType = suiteType,
            tabs = tabs,
            selectedTab = selectedTab,
            onTabSelected = onTabSelected,
            state = scaffoldState,
            barAlpha = barAlpha,
        ) {
            if (showConsole) {
                DraggableSplitPane(
                    modifier = Modifier.fillMaxSize(),
                    initialRatio = 0.68f,
                    minTopHeight = MinPageHeight,
                    minBottomHeight = MinConsoleHeight,
                    top = { content(Modifier.fillMaxSize()) },
                    bottom = { consolePanel(Modifier.fillMaxSize()) },
                )
            } else {
                content(Modifier.fillMaxSize())
            }
        }
    }
}
