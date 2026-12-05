package mct.gui.util

import mct.gui.platform.appWorkingDirectory
import okio.Path.Companion.toPath

data class PathLink(
    val range: IntRange,
    val path: String,
)

// Everything up to the next whitespace or quote; may not start with `:` (punctuation such as `已写入:`), and non-ASCII is allowed because paths contain Chinese (`D:\我的世界\…`).
private val PathCandidate = Regex("""[^\s"'<>|:][^\s"'<>|]*""")
private val DrivePrefix = Regex("""^[A-Za-z]:""")
private val FileExtension = Regex("""\.[A-Za-z0-9]{1,6}$""")

/** Paths may contain spaces, so a failed token is retried with following words; capped to avoid scanning prose. */
private const val MAX_EXTRA_WORDS = 3

/** Paths in [message] that exist on disk, left to right; a token needs a separator, drive prefix or extension to count, and relative paths resolve against [workingDirectory]. */
fun findPathLinks(
    message: String,
    workingDirectory: String = appWorkingDirectory,
): List<PathLink> {
    val links = ArrayList<PathLink>(2)
    var searchFrom = 0
    while (true) {
        val match = PathCandidate.find(message, searchFrom) ?: return links
        searchFrom = match.range.last + 1

        for (end in candidateEnds(message, match.range.last + 1)) {
            val token = message.substring(match.range.first, end)
                .trimEnd('.', ',', ';', ':', '，', '。', '、', '；', '：', ')', '）', ']', '】', '」')
            if (!looksLikePath(token)) break
            val path = if (token.toPath().isAbsolute) token else joinPath(workingDirectory, token)
            if (pathExists(path)) {
                links += PathLink(match.range.first until (match.range.first + token.length), absolutePathOf(path))
                searchFrom = end
                break
            }
        }
    }
}

private fun candidateEnds(message: String, firstEnd: Int): Sequence<Int> = sequence {
    yield(firstEnd)
    var end = firstEnd
    repeat(MAX_EXTRA_WORDS) {
        if (end >= message.length || message[end] != ' ') return@sequence
        var next = end
        while (next < message.length && message[next] == ' ') next++
        while (next < message.length && message[next] != ' ') next++
        end = next
        yield(end)
    }
}

private fun looksLikePath(token: String): Boolean =
    token.any { it == '/' || it == '\\' } ||
            DrivePrefix.containsMatchIn(token) ||
            FileExtension.containsMatchIn(token)
