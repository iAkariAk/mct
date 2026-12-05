package mct.gui.window

import androidx.compose.ui.awt.ComposeWindow
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.lang.foreign.MemorySegment
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.invoke.MethodHandles

private const val WM_DESTROY = 0x0002
private const val WM_NCCALCSIZE = 0x0083

/** `NCCALCSIZE_PARAMS`: three `RECT`s then a `WINDOWPOS` pointer; only the first `RECT` is overwritten. */
private const val NCCALCSIZE_PARAMS_SIZE = 56L

private const val WS_POPUP = 0x80000000L
private const val WS_CAPTION = 0x00C00000L
private const val WS_THICKFRAME = 0x00040000L
private const val WS_SYSMENU = 0x00080000L

val isNativeWindowFrameSupported: Boolean =
    System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true) &&
            System.getProperty("sun.arch.data.model") == "64"

/**
 * Compose-multiplatform#3388: AWT's `undecorated` is a `WS_POPUP` window Windows never animates; restoring the
 * frame styles with a zero non-client area fixes it, and failure leaves the window as-is.
 */
fun applyNativeWindowFrame(window: ComposeWindow) {
    if (!isNativeWindowFrameSupported) return
    runCatching { NativeWindowFrame(window).install() }
        .onFailure { println("原生窗口边框不可用，最大/最小化将没有系统动画: ${it.message}") }
}

private class NativeWindowFrame(private val window: ComposeWindow) {

    private val hwnd: Long = window.windowHandle

    private var previousProcedure = 0L

    private val stub: MemorySegment = Win32.windowProcedure(
        MethodHandles.lookup().bind(this, "handleMessage", Win32.windowProcedureType),
    )

    /** Order matters: the procedure must be reachable before the style change generates `WM_NCCALCSIZE`. */
    fun install() {
        previousProcedure = Win32.setWindowProcedure(hwnd, stub)
        restoreFrameStyles()
        Win32.refreshFrame(hwnd)
        Win32.extendFrameIntoClientArea(hwnd)
        window.addComponentListener(maximizedBounds)
        maximizedBounds.update()
    }

    /** A `WS_THICKFRAME` window maximized by the platform grows by the frame thickness per side, so pin the work area. */
    private val maximizedBounds = object : ComponentAdapter() {
        override fun componentResized(e: ComponentEvent) = update()
        override fun componentMoved(e: ComponentEvent) = update()

        fun update() {
            val configuration = window.graphicsConfiguration ?: return
            val bounds = configuration.bounds
            val insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration)
            val workArea = Rectangle(
                bounds.x + insets.left,
                bounds.y + insets.top,
                bounds.width - insets.left - insets.right,
                bounds.height - insets.top - insets.bottom,
            )
            if (window.maximizedBounds != workArea) window.maximizedBounds = workArea
        }
    }

    /** Swap `WS_POPUP` for `WS_CAPTION`/`WS_THICKFRAME` so the manager animates and snaps it; [handleMessage] keeps non-client zero. */
    private fun restoreFrameStyles() {
        val style = Win32.getStyle(hwnd)
        val updated = (style and WS_POPUP.inv()) or WS_CAPTION or WS_THICKFRAME or WS_SYSMENU
        if (updated != style) Win32.setStyle(hwnd, updated)
    }

    @Suppress("unused") // Called by Windows through the upcall stub created in `stub`.
    private fun handleMessage(hwnd: Long, message: Int, wParam: Long, lParam: Long): Long = when (message) {
        // `wParam == 0` (FALSE) asks for the client rect a proposed size would produce rather than resizing, so forward it.
        WM_NCCALCSIZE -> if (wParam == 0L) forward(hwnd, message, wParam, lParam) else resizeClientArea(hwnd, lParam)

        WM_DESTROY -> {
            window.removeComponentListener(maximizedBounds)
            Win32.restoreWindowProcedure(hwnd, previousProcedure)
            forward(hwnd, message, wParam, lParam)
        }

        else -> forward(hwnd, message, wParam, lParam)
    }

    /** Maximized, the platform inflates the work area by the frame thickness (~7px); report the work area so DWM owns the overhang. */
    private fun resizeClientArea(hwnd: Long, lParam: Long): Long {
        if (Win32.isMaximized(hwnd)) {
            val workArea = Win32.monitorWorkArea(hwnd)
            if (workArea != null) {
                val rect = MemorySegment.ofAddress(lParam).reinterpret(NCCALCSIZE_PARAMS_SIZE)
                workArea.forEachIndexed { index, value -> rect.set(JAVA_INT, index * JAVA_INT.byteSize(), value) }
                return 0L
            }
        }
        return 0L
    }

    private fun forward(hwnd: Long, message: Int, wParam: Long, lParam: Long): Long =
        Win32.callWindowProc(previousProcedure, hwnd, message, wParam, lParam)
}
