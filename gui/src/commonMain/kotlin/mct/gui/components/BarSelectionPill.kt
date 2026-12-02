package mct.gui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.material3.ShortNavigationBarItemDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val PillInset = 6.dp

internal val BarItemWidth: Dp = 84.dp

/** One surface sliding between destinations; geometry is painted in the row's draw pass, where scroll offset is known. */
internal class BarPill(
    private val itemWidthPx: Float,
    private val insetPx: Float,
) {
    private val index = Animatable(0f)

    /** Snapshot state, like [color]: a recorded draw must invalidate when this changes. */
    private var visible by mutableStateOf(false)
    private var color: Color by mutableStateOf(Color.Unspecified)

    /** Set from the composition side; a draw pass cannot resolve a `@Composable` colour token. */
    fun updateColor(value: Color) {
        if (color != value) color = value
    }

    suspend fun animateTo(selectedIndex: Int?) {
        if (selectedIndex == null) {
            visible = false
            return
        }
        val target = selectedIndex.toFloat()
        if (!visible) {
            // First placement: appear under the selection rather than sliding in from the row's start.
            index.snapTo(target)
            visible = true
            return
        }
        visible = true
        if (index.value != target) {
            index.animateTo(
                targetValue = target,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        }
    }

    /** No scroll offset is applied: this runs inside the scrolling node, so subtracting it too would move the pill twice. */
    fun drawPill(scope: DrawScope, size: Size): Unit = with(scope) {
        if (!visible) return
        val pillWidth = itemWidthPx - insetPx * 2
        val pillHeight = size.height - insetPx * 2
        if (pillWidth <= 0f || pillHeight <= 0f) return
        val radius = pillHeight / 2
        drawRoundRect(
            color = color,
            topLeft = Offset(index.value * itemWidthPx + insetPx, insetPx),
            size = Size(pillWidth, pillHeight),
            cornerRadius = CornerRadius(radius, radius),
        )
    }
}

/** Keyed on resolved metrics rather than [LocalDensity]: a density change alters both pixel values, so rebuild on either. */
@Composable
internal fun rememberBarPill(selectedIndex: Int?): BarPill {
    val density = LocalDensity.current
    val itemWidthPx = with(density) { BarItemWidth.toPx() }
    val insetPx = with(density) { PillInset.toPx() }
    val pill = remember(itemWidthPx, insetPx) {
        BarPill(itemWidthPx = itemWidthPx, insetPx = insetPx)
    }
    // Read here because the holder cannot call a composable from its draw pass.
    pill.updateColor(ShortNavigationBarItemDefaults.colors().selectedIndicatorColor)
    LaunchedEffect(selectedIndex) { pill.animateTo(selectedIndex) }
    return pill
}
