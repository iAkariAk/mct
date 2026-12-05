package mct.gui.services

import com.github.ajalt.clikt.command.main
import com.github.ajalt.clikt.core.terminal
import com.github.ajalt.mordant.rendering.AnsiLevel
import com.github.ajalt.mordant.terminal.Terminal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import mct.Env
import mct.LoggerLevel
import mct.cli.CliExit
import mct.cli.MCT
import mct.gui.platform.ioDispatcher
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.charset.Charset
import kotlin.time.Duration.Companion.milliseconds

/** Android and desktop share this byte for byte: the CLI is a JVM library and so are the swap primitives. */
context(env: Env)
internal actual suspend fun runCliCommand(arguments: List<String>) {
    val cliArguments = arguments + listOf(
        // The CLI is silent by default (`ColorTerminalLogger(emptyList())`), so its info, warning and error lines must be enabled explicitly.
        "-l", "Info", "-l", "Warning", "-l", "Error",
    )
    env.logger.info { "CLI > mct ${cliArguments.joinToString(" ")}" }
    withContext(ioDispatcher) {
        // The CLI prints through its own terminal to `System.out`, which in process is the GUI's stdout, so its output is routed into the console during the run.
        // `System.out` is global, so the swap is serialized: an overlapping teardown/setup would leave stdout bound to a dead capture stream.
        cliRunLock.withLock {
            val originalOut = System.out
            val originalErr = System.err
            val console = PrintStream(LineCollectingStream { line -> logCliLine(env, line) }, true)
            System.setOut(console)
            System.setErr(console)
            try {
                // ANSI is forced on: colour is the only signal that a `Terminal.println` line is an error or warning, and the capture turns it into a level.
                MCT()
                    .apply { configureContext { terminal = Terminal(ansiLevel = AnsiLevel.ANSI16) } }
                    .main(cliArguments.toTypedArray())
                // The CLI's logger prints from its own single-thread dispatcher, so its last lines can arrive after the command returns.
                delay(150.milliseconds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                // Clikt reports a usage error by "exiting", which surfaces as `mct.cli`'s `CliExit` with only the status code as its message; the parse error itself is already in the console.
                // Matched on the type, not `e::class.simpleName`, because the build obfuscates the CLI's class name.
                throw if (e is CliExit) {
                    IllegalStateException("CLI 参数错误（${e.message}），详见上方控制台输出", e)
                } else {
                    e
                }
            } finally {
                System.out.flush()
                System.err.flush()
                System.setOut(originalOut)
                System.setErr(originalErr)
            }
        }
    }
}

// A [Mutex], not a JVM lock: the run suspends and may resume on another thread, which a thread-affine lock could not release.
private val cliRunLock = Mutex()

/** SGR escape sequences, stripped for display and read to recover the level. */
private val AnsiEscape = Regex("\u001B\\[[0-9;]*[A-Za-z]")

/** The level prefixes the CLI's `ColorTerminalLogger` writes (`LoggerLevel.prefix`). */
private val LevelPrefixes = listOf(
    "[INFO]" to LoggerLevel.Info,
    "[DEBUG]" to LoggerLevel.Debug,
    "[WARN]" to LoggerLevel.Warning,
    "[ERROR]" to LoggerLevel.Error,
)

// The CLI signals level via an `[INFO]`/`[WARN]` prefix or colour on a whole `Terminal.println` line; the prefix wins and is stripped.
private fun logCliLine(env: Env, raw: String) {
    val text = raw.replace(AnsiEscape, "").trimEnd()
    if (text.isBlank()) return
    val prefixed = LevelPrefixes.firstOrNull { text.startsWith(it.first) }
    val level = prefixed?.second ?: levelFromAnsi(raw) ?: LoggerLevel.Info
    val message = prefixed?.let { text.removePrefix(it.first).trimStart() } ?: text
    env.logger.log(level, message)
}

/** Most severe first, so a line highlighting a number in red still reads as an error. */
private fun levelFromAnsi(raw: String): LoggerLevel? {
    val codes = AnsiEscape.findAll(raw)
        .flatMap { match ->
            match.value.removePrefix("\u001B[").removeSuffix("m")
                .split(';')
                .mapNotNull(String::toIntOrNull)
        }
        .toList()
    return when {
        codes.any { it == 31 || it == 91 } -> LoggerLevel.Error
        codes.any { it == 33 || it == 93 } -> LoggerLevel.Warning
        codes.any { it == 90 } -> LoggerLevel.Debug
        codes.any { it in setOf(32, 34, 35, 36, 92, 94, 95, 96) } -> LoggerLevel.Info
        else -> null
    }
}

// Hands over complete lines, keeping a partial tail; bytes not chars, since the front `PrintStream` encodes with the platform charset and per-byte decoding would mojibake multi-byte characters.
private class LineCollectingStream(private val onLine: (String) -> Unit) : OutputStream() {
    private val buffer = ByteArrayOutputStream()

    // The CLI writes from its own threads (its logger has its own dispatcher), so writes are serialized to keep lines whole.
    @Synchronized
    override fun write(b: Int) {
        if (b == NEWLINE) {
            onLine(buffer.toString(Charset.defaultCharset()))
            buffer.reset()
        } else if (b != CARRIAGE_RETURN) {
            buffer.write(b)
        }
    }

    @Synchronized
    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        for (i in offset until offset + length) write(bytes[i].toInt())
    }

    private companion object {
        const val NEWLINE = '\n'.code
        const val CARRIAGE_RETURN = '\r'.code
    }
}
