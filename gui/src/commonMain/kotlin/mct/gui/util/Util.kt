package mct.gui.util

import okio.FileSystem
import okio.Path
import kotlin.time.Clock

fun Int.renderWithUnit(): String = toLong().renderWithUnit()

/** Write through a sibling `<name>.tmp` atomic-moved onto [target], so a failed serialization, full disk or power loss keeps the old file; a stale `.tmp` is deleted first because okio creates exclusively, and the parent is created for not-yet-existing panels. */
fun writeAtomically(fs: FileSystem, target: Path, write: (Path) -> Unit) {
    val parent = target.parent
    if (parent != null) fs.createDirectories(parent)
    val temp = (parent ?: target) / (target.name + ".tmp")
    runCatching { fs.delete(temp) }
    write(temp)
    fs.atomicMove(temp, target)
}

fun Long.renderWithUnit(): String = when {
    this <= 1000 -> "$this"
    this < 1_000_000 -> "${twoDecimals(this / 1000.0)}k"
    else -> "${twoDecimals(this / 1_000_000.0)}M"
}

/** Two decimals, matching `"%.2f".format(v)`; `String.format` is JVM-only and locale-dependent. */
fun twoDecimals(value: Double): String = fixedDecimals(value, 2)

fun oneDecimal(value: Double): String = fixedDecimals(value, 1)

private fun fixedDecimals(value: Double, digits: Int): String {
    val factor = if (digits == 1) 10L else 100L
    val scaled = kotlin.math.round(value * factor).toLong()
    val whole = scaled / factor
    val fraction = kotlin.math.abs(scaled % factor).toString().padStart(digits, '0')
    return "$whole.$fraction"
}

/** `#RRGGBBAA`, i.e. what `"#%08X".format(argb)` produced. */
fun hexColor(argb: Int): String = "#" + argb.toUInt().toString(16).padStart(8, '0').uppercase()

/** Wall-clock milliseconds; `System.currentTimeMillis` is JVM-only. */
fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()

fun ensureExtension(path: String, extension: String): String =
    if (path.endsWith(".$extension", ignoreCase = true)) path else "$path.$extension"

fun ensureJsonExt(path: String): String = ensureExtension(path, "json")

/** "刚刚" / "N 分钟前" / "N 小时前" / "N 天前" / date. */
fun formatElapsed(sinceEpochMillis: Long, now: Long = nowMillis()): String {
    val seconds = ((now - sinceEpochMillis) / 1000).coerceAtLeast(0)
    return when {
        sinceEpochMillis <= 0 -> "从未打开"
        seconds < 60 -> "刚刚"
        seconds < 3_600 -> "${seconds / 60} 分钟前"
        seconds < 86_400 -> "${seconds / 3_600} 小时前"
        seconds < 2_592_000 -> "${seconds / 86_400} 天前"
        else -> mct.gui.platform.formatEpochDate(sinceEpochMillis)
    }
}
