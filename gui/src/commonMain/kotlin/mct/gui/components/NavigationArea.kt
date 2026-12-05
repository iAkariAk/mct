package mct.gui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldLayout
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldState
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import mct.gui.model.Tab

private val EdgeFadeWidth = 28.dp

private val BarShape = RoundedCornerShape(24.dp)

private val BarMargin = 12.dp

/** Zero, not the library's system-bar default: the bar already floats [BarMargin] clear of the edge, so inset padding would detach its items. */
private val NoBarInsets = WindowInsets(0, 0, 0, 0)

private fun navItemIcon(tab: Tab): ImageVector = when (tab) {
    Tab.Extract -> Icons.Outlined.Search
    Tab.Translate -> Icons.Outlined.Translate
    Tab.TermExtract -> Icons.Outlined.Bookmark
    Tab.Backfill -> Icons.Outlined.Restore
    Tab.Patch -> Icons.Outlined.Difference
    Tab.Project -> Icons.Outlined.Workspaces
    Tab.Toolbox -> Icons.Outlined.Handyman
}

/** The library's rail, but a custom bottom bar: seven destinations exceed the five-bar cap, so it scrolls, centres the selection, and floats as a rounded surface. */
@Composable
internal fun NavigationArea(
    suiteType: NavigationSuiteType,
    tabs: List<Tab>,
    selectedTab: Tab,
    onTabSelected: (Tab) -> Unit,
    state: NavigationSuiteScaffoldState,
    barAlpha: Float,
    content: @Composable () -> Unit,
) {
    val isBar = suiteType == NavigationSuiteType.ShortNavigationBarCompact ||
            suiteType == NavigationSuiteType.ShortNavigationBarMedium

    NavigationSuiteScaffoldLayout(
        navigationSuiteType = suiteType,
        state = state,
        navigationSuite = {
            if (isBar) {
                ScaffoldingNavigationBar(
                    tabs = tabs,
                    selectedTab = selectedTab,
                    onTabSelected = onTabSelected,
                    iconPosition = if (suiteType == NavigationSuiteType.ShortNavigationBarMedium) {
                        NavigationItemIconPosition.Start
                    } else {
                        NavigationItemIconPosition.Top
                    },
                    modifier = Modifier.fillMaxWidth().padding(BarMargin).clip(BarShape),
                )
            } else {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.alpha(barAlpha),
                ) {
                    tabs.forEach { tab ->
                        NavigationRailItem(
                            selected = tab == selectedTab,
                            onClick = { if (tab != selectedTab) onTabSelected(tab) },
                            icon = { Icon(navItemIcon(tab), contentDescription = null) },
                            label = {
                                Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            colors = NavigationRailItemDefaults.colors(
                                indicatorColor = Color.Transparent,
                            ),
                        )
                    }
                }
            }
        },
        content = content,
    )
}

/** The scroll row lives inside the bar: scrolling the bar itself passes `Constraints.Infinity` to its equal-weight measure and throws; one shared pill surface springs between destinations and spans the label. */
@Composable
private fun ScaffoldingNavigationBar(
    tabs: List<Tab>,
    selectedTab: Tab,
    onTabSelected: (Tab) -> Unit,
    iconPosition: NavigationItemIconPosition,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val selectedIndex = tabs.indexOf(selectedTab).takeIf { it >= 0 }
    val containerColor = MaterialTheme.colorScheme.surface

    // Selecting from elsewhere must bring the destination on screen; centre it so the neighbours stay visible and the scroll is discoverable.
    LaunchedEffect(selectedTab, tabs) {
        if (selectedIndex == null) return@LaunchedEffect
        val viewport = scrollState.viewportSize
        if (viewport <= 0) return@LaunchedEffect
        val itemPx = with(density) { BarItemWidth.roundToPx() }
        val maxScroll = (tabs.size * itemPx - viewport).coerceAtLeast(0)
        val target = (selectedIndex * itemPx - (viewport - itemPx) / 2).coerceIn(0, maxScroll)
        scrollState.animateScrollTo(target)
    }

    // A fade is only honest where the row actually continues.
    val moreToStart by remember(scrollState) { derivedStateOf { scrollState.value > 0 } }
    val moreToEnd by remember(scrollState) {
        derivedStateOf { scrollState.value < scrollState.maxValue }
    }

    // The pill is animated on the composition side (an `Animatable` cannot live in a draw lambda).
    val pill = rememberBarPill(selectedIndex)

    // Centred while every destination fits; pinned to the start once they scroll.
    val rowAlignment = if (scrollState.maxValue > 0) Alignment.CenterStart else Alignment.Center

    // Built once per width/colour: a `Brush.horizontalGradient` allocates a colour array and shader, and the width must come from the density (a size listener would feed back into its own modifier).
    val fadeWidthPx = with(density) { EdgeFadeWidth.toPx() }
    val fade = remember(fadeWidthPx, containerColor) { FadeEdge(fadeWidthPx, containerColor) }

    Surface(modifier = modifier, color = containerColor) {
        Box(Modifier.fillMaxWidth(), contentAlignment = rowAlignment) {
            Row(
                modifier = Modifier
                    .horizontalScroll(scrollState)
                    // Painted in the row's draw pass so the pill and fades sit behind icons and labels, and the pill follows the row's measured height.
                    .drawWithContent {
                        pill.drawPill(this, size = size)
                        drawContent()
                        if (moreToStart) fade.drawEdge(this, size.height, fromLeft = true)
                        if (moreToEnd) fade.drawEdge(this, size.height, fromLeft = false)
                    }
                    .defaultMinSize(minHeight = BarHeight),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { tab ->
                    ShortNavigationBarItem(
                        selected = tab == selectedTab,
                        onClick = { if (tab != selectedTab) onTabSelected(tab) },
                        icon = { Icon(navItemIcon(tab), contentDescription = null) },
                        label = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        // Suppresses the library's icon-sized pill so it does not draw over ours.
                        colors = ShortNavigationBarItemDefaults.colors(
                            selectedIndicatorColor = Color.Transparent,
                        ),
                        iconPosition = iconPosition,
                        modifier = Modifier.width(BarItemWidth),
                    )
                }
            }
        }
    }
}

/** Edge gradients; each brush is built once per width/colour because its colour arrays and shaders would otherwise be reallocated every frame. */
private class FadeEdge(width: Float, color: Color) {
    private val opaque = color
    private val clear = color.copy(alpha = 0f)
    private val widthPx = width

    private val startBrush: Brush? = if (width <= 0f) null else Brush.horizontalGradient(
        colors = listOf(opaque, clear),
        startX = 0f,
        endX = width,
    )
    private val endBrush: Brush? = if (width <= 0f) null else Brush.horizontalGradient(
        colors = listOf(clear, opaque),
        startX = 0f,
        endX = width,
    )

    fun drawEdge(scope: DrawScope, height: Float, fromLeft: Boolean): Unit = with(scope) {
        val brush = (if (fromLeft) startBrush else endBrush) ?: return@with
        if (widthPx <= 0f || height <= 0f) return@with
        val left = if (fromLeft) 0f else size.width - widthPx
        drawRect(brush = brush, topLeft = Offset(left, 0f), size = Size(widthPx, height))
    }
}

private val BarHeight: Dp = 64.dp
