@file:OptIn(ExperimentalWasmJsInterop::class)
@file:Suppress("unused")

package mct.util

import js.regexp.RegExp
import js.regexp.RegExpExecArray
import org.intellij.lang.annotations.Language

actual typealias Destructured = MatchResult.Destructured

actual class MatchGroup2 actual constructor(
    actual val value: String,
    actual val range: IntRange,
)

actual interface MatchGroupCollection2 : Collection<MatchGroup2?> {
    actual operator fun get(index: Int): MatchGroup2?
    actual operator fun get(name: String): MatchGroup2?
}

actual interface MatchResult2 : MatchResult

internal interface HasGroups2 {
    val groups2: MatchGroupCollection2
}

actual val MatchResult2.groups2: MatchGroupCollection2
    get() = (this as HasGroups2).groups2

actual class Regex2 actual constructor(
    @Language("RegExp") pattern: String,
    options: Set<RegexOption>,
) {
    actual val pattern = pattern
    actual val options = options.toSet()
    private val inline = parseLeadingOptions(pattern)
    private val effectiveOptions = this.options + inline.second
    private val compiledPattern = translatePattern(inline.first, effectiveOptions)
    private val flags = buildFlags(compiledPattern, effectiveOptions)

    /**
     * Whole-input match: `^(?:p)(?![\s\S])`.
     *
     * JS has no whole-input matcher, and `exec` returns the leftmost alternative (`a|ab` against `ab`
     * gives `a`). The leading `^` plus the `(?![\s\S])` end-of-input assertion makes the engine
     * backtrack until the entire string is consumed, which is what the JVM's `matches` requires. A
     * trailing `$` would not do: under `MULTILINE` it also matches before a line terminator, so a
     * shorter alternative would win where the JVM would have backtracked further.
     */
    private val anchoredPattern = "^(?:$compiledPattern)(?![\\s\\S])"

    private val namedGroupIndices = namedGroupIndices(compiledPattern)

    // Every exec restores its own cursor, including after a suspended sequence or a nested replace.
    private val singleRegex = RegExp(compiledPattern, flags)
    private val anchoredRegex by lazy { RegExp(anchoredPattern, flags) }
    private val stickyRegex by lazy { RegExp(compiledPattern, flags.replace('g', 'y')) }

    actual constructor(@Language("RegExp") pattern: String) : this(pattern, emptySet())
    actual constructor(@Language("RegExp") pattern: String, option: RegexOption) : this(pattern, setOf(option))

    actual infix fun matches(input: CharSequence): Boolean =
        anchoredRegex.withLastIndex(0).exec(input.toString())?.index == 0

    actual fun containsMatchIn(input: CharSequence): Boolean =
        singleRegex.withLastIndex(0).test(input.toString())

    actual fun find(input: CharSequence, startIndex: Int): MatchResult2? {
        checkIndex(input, startIndex)
        return findFrom(input.toString(), startIndex)
    }

    private fun findFrom(input: String, index: Int): Result? {
        if (index > input.length) return null
        val match = singleRegex.withLastIndex(index).exec(input) ?: return null
        // Unicode RegExp may rewind a cursor inside a surrogate pair.
        if (match.index < index) return findFrom(input, index + 1)
        return Result(match, input)
    }

    actual fun findAll(input: CharSequence, startIndex: Int): Sequence<MatchResult2> {
        checkIndex(input, startIndex)
        return generateSequence({ findFrom(input.toString(), startIndex) }) { it.next() }
    }

    actual fun matchEntire(input: CharSequence): MatchResult2? {
        val str = input.toString()
        val match = anchoredRegex.withLastIndex(0).exec(str) ?: return null
        return if (match.index == 0) Result(match, str) else null
    }

    actual fun matchAt(input: CharSequence, index: Int): MatchResult2? {
        checkIndex(input, index)
        val str = input.toString()
        val match = stickyRegex.withLastIndex(index).exec(str) ?: return null
        return if (match.index == index) Result(match, str) else null
    }

    actual fun matchesAt(input: CharSequence, index: Int): Boolean {
        checkIndex(input, index)
        return stickyRegex.withLastIndex(index).exec(input.toString())?.index == index
    }

    private inner class Result(private val match: RegExpExecArray, private val input: String) : MatchResult2, HasGroups2 {
        override val value = matchValue(match, 0)!!
        override val range = match.index until match.index + value.length
        override val groups by lazy { groupCollectionFrom(match) }
        override val groups2 by lazy { groups2From(match, namedGroupIndices) }
        override val groupValues by lazy { List(matchLength(match)) { matchValue(match, it).orEmpty() } }

        override fun next(): Result? {
            val end = range.last + 1
            if (value.isNotEmpty()) return findFrom(input, end)
            if (end == input.length) return null
            val pair = 'u' in flags && input[end].isHighSurrogate() && input.getOrNull(end + 1)?.isLowSurrogate() == true
            return findFrom(input, end + if (pair) 2 else 1)
        }
    }

    /**
     * Replace every match, expanding [replacement] the way the JVM does.
     *
     * The expansion is done here rather than by `String.replace`: JS reads `$&`/`` $` `` and treats a
     * lone `$` as a literal, while the JVM reads `$1`/`${name}` and rejects anything else. Sharing
     * the JVM's parser is what keeps the two targets producing the same text.
     */
    actual fun replace(input: CharSequence, replacement: String): String =
        replaceAll(input.toString()) { expandReplacement(replacement, it) }

    actual fun replace(input: CharSequence, transform: (MatchResult) -> CharSequence): String =
        replaceAll(input.toString()) { transform(it) }

    actual fun replaceFirst(input: CharSequence, replacement: String): String {
        val str = input.toString()
        val match = findFrom(str, 0) ?: return str
        return str.replaceRange(match.range, expandReplacement(replacement, match))
    }

    actual fun split(input: CharSequence, limit: Int): List<String> =
        splitToSequence(input, limit).toList()

    actual fun splitToSequence(input: CharSequence, limit: Int): Sequence<String> {
        require(limit >= 0) { "Limit must be non-negative, but was $limit" }
        return sequence {
            val str = input.toString()
            var lastEnd = 0
            var remaining = if (limit == 0) Int.MAX_VALUE else limit - 1
            if (remaining > 0) {
                for (match in findAll(str)) {
                    yield(str.substring(lastEnd, match.range.first))
                    lastEnd = match.range.last + 1
                    if (--remaining == 0) break
                }
            }
            yield(str.substring(lastEnd))
        }
    }

    actual override fun toString(): String = pattern

    private fun replaceAll(str: String, transform: (MatchResult2) -> CharSequence): String {
        var match = findFrom(str, 0) ?: return str
        return buildString {
            var lastEnd = 0
            while (true) {
                append(str, lastEnd, match.range.first)
                append(transform(match))
                lastEnd = match.range.last + 1
                match = match.next() ?: break
            }
            append(str, lastEnd, str.length)
        }
    }

    actual companion object {
        actual fun fromLiteral(literal: String): Regex2 = Regex2(literal.jsRegexEscape(), emptySet())
        actual fun escape(literal: String): String = Regex.escape(literal)
        actual fun escapeReplacement(literal: String): String = Regex.escapeReplacement(literal)
    }
}


// ---------------------------------------------------------------------------
// helpers
// ---------------------------------------------------------------------------

/** JS has no inline flag groups; JVM's leading `(?ismx)` applies to the whole pattern, so hoist it into options. */
private fun parseLeadingOptions(pattern: String): Pair<String, Set<RegexOption>> {
    val match = Regex("^\\(\\?([imsx]+)\\)").find(pattern) ?: return pattern to emptySet()
    val options = match.groupValues[1].mapNotNull {
        when (it) {
            'i' -> RegexOption.IGNORE_CASE
            'm' -> RegexOption.MULTILINE
            's' -> RegexOption.DOT_MATCHES_ALL
            'x' -> RegexOption.COMMENTS
            else -> null
        }
    }.toSet()
    return pattern.removeRange(match.range) to options
}

private fun buildFlags(pattern: String, options: Set<RegexOption>): String {
    val sb = StringBuilder("gd")
    if (RegexOption.IGNORE_CASE in options) sb.append("i")
    if (RegexOption.MULTILINE in options) sb.append("m")
    if (RegexOption.DOT_MATCHES_ALL in options) sb.append("s")
    // `\p{…}`/`\P{…}` are Unicode property escapes only in `u` mode; without it JS turns the class
    // into a literal character set, so a pattern like `[^\p{L}\p{M}]` would reject CJK where the JVM
    // accepts it. `u` also makes constructs the JVM tolerates (a lone `]`, for one) a syntax error,
    // so it is only switched on when the pattern needs it.
    if (needsUnicodeMode(pattern)) sb.append("u")
    return sb.toString()
}

/**
 * Translate the options JS's engine cannot express into the pattern text.
 *
 * `LITERAL` quotes the whole pattern; `COMMENTS` strips whitespace and `#` comments; `UNIX_LINES`
 * makes `.` stop at `\n` alone (JS's `.` already refuses to match any line terminator, and the JVM
 * with `UNIX_LINES` only excludes `\n`). The one thing left to the JS engine is `^`/`$` under
 * `MULTILINE`: JS breaks lines on `\r`, `\u2028` and `\u2029` too, where the JVM with `UNIX_LINES`
 * breaks on `\n` only.
 */
private fun translatePattern(pattern: String, options: Set<RegexOption>): String {
    if (RegexOption.LITERAL in options) return pattern.jsRegexEscape()
    var result = pattern
    if (RegexOption.COMMENTS in options) result = result.stripPatternComments()
    if (RegexOption.UNIX_LINES in options && RegexOption.DOT_MATCHES_ALL !in options) result = result.withUnixLines()
    return result
}

private fun needsUnicodeMode(pattern: String): Boolean =
    pattern.contains("\\p{") || pattern.contains("\\P{")

/** Drop whitespace and `#`-to-end-of-line comments, as the JVM's `COMMENTS` mode does. */
private fun String.stripPatternComments(): String = buildString {
    var inClass = false
    var i = 0
    while (i < length) {
        val c = this@stripPatternComments[i]
        when {
            c == '\\' && i + 1 < length -> {
                append(c); append(this@stripPatternComments[i + 1]); i += 2
            }

            c == '[' -> {
                inClass = true; append(c); i++
            }

            c == ']' -> {
                inClass = false; append(c); i++
            }

            !inClass && c == '#' -> while (i < length && this@stripPatternComments[i] != '\n') i++
            !inClass && c.isWhitespace() -> i++
            else -> {
                append(c); i++
            }
        }
    }
}

/** `UNIX_LINES`: a dot matches everything but `\n`, where JS's default dot excludes more. */
private fun String.withUnixLines(): String = buildString {
    var inClass = false
    var i = 0
    while (i < length) {
        val c = this@withUnixLines[i]
        when {
            c == '\\' && i + 1 < length -> {
                append(c); append(this@withUnixLines[i + 1]); i += 2
            }

            c == '[' -> {
                inClass = true; append(c); i++
            }

            c == ']' -> {
                inClass = false; append(c); i++
            }

            !inClass && c == '.' -> {
                append("[^\\n]"); i++
            }

            else -> {
                append(c); i++
            }
        }
    }
}

private fun String.jsRegexEscape(): String = buildString {
    for (c in this@jsRegexEscape) {
        if (c in "\\^$\\.+*?()[]{}|") append('\\').append(c) else append(c)
    }
}

private fun checkIndex(input: CharSequence, index: Int) {
    if (index !in 0..input.length) throw IndexOutOfBoundsException("Index $index outside 0..${input.length}")
}

private fun RegExp.withLastIndex(index: Int): RegExp = apply { lastIndex = index }

/**
 * Expand a replacement string the way the JVM's `Matcher.appendReplacement` does.
 *
 * `$1`/`$0` select a numbered group, `${name}` a named one, `\x` is the literal `x`, and anything
 * else after `$` is an error — the same contract `Regex.replace` documents on the JVM. A group that
 * did not participate in the match expands to nothing, and a numbered reference past the last group
 * is an `IndexOutOfBoundsException`, both as on the JVM.
 */
private fun expandReplacement(replacement: String, match: MatchResult2): String = buildString {
    var i = 0
    while (i < replacement.length) {
        val c = replacement[i]
        when {
            c == '\\' -> {
                require(i + 1 < replacement.length) { "character to be escaped is missing" }
                append(replacement[i + 1])
                i += 2
            }

            c == '$' -> {
                require(i + 1 < replacement.length) { "Illegal group reference" }
                when (val next = replacement[i + 1]) {
                    '$' -> {
                        append('$'); i += 2
                    }

                    '{' -> {
                        val end = replacement.indexOf('}', i + 2)
                        require(end >= 0) { "Named group reference is missing the closing brace" }
                        val name = replacement.substring(i + 2, end)
                        match.groups2[name]?.value?.let { append(it) }
                        i = end + 1
                    }

                    else -> {
                        require(next.isDigit()) { "Illegal group reference" }
                        val lastGroup = match.groupValues.lastIndex
                        var ref = next - '0'
                        var j = i + 2
                        while (j < replacement.length && replacement[j].isDigit() &&
                            ref * 10 + (replacement[j] - '0') <= lastGroup
                        ) {
                            ref = ref * 10 + (replacement[j] - '0')
                            j++
                        }
                        // The JVM reports a missing numeric group as IndexOutOfBoundsException, not as
                        // the IllegalArgumentException it uses for a malformed reference.
                        if (ref > lastGroup) throw IndexOutOfBoundsException("No group $ref")
                        // `groupValues` maps an unmatched group to "", which is exactly what the JVM
                        // appends for one.
                        append(match.groupValues[ref])
                        i = j
                    }
                }
            }

            else -> {
                append(c); i++
            }
        }
    }
}

private fun groupCollectionFrom(match: RegExpExecArray): MatchGroupCollection {
    val items = List(matchLength(match)) { i ->
        matchValue(match, i)?.let { MatchGroup(it, matchRange(match, i)) }
    }
    return object : AbstractCollection<MatchGroup?>(), MatchGroupCollection {
        override val size: Int get() = items.size
        override fun get(index: Int): MatchGroup? = items.getOrNull(index)
        override fun iterator(): Iterator<MatchGroup?> = items.iterator()
    }
}

private fun groups2From(match: RegExpExecArray, namedGroupIndices: Map<String, Int>): MatchGroupCollection2 {
    val items = List(matchLength(match)) { i ->
        matchValue(match, i)?.let { MatchGroup2(it, matchRange(match, i)) }
    }
    return object : MatchGroupCollection2, AbstractCollection<MatchGroup2?>() {
        override val size: Int get() = items.size
        override fun get(index: Int): MatchGroup2? = items.getOrNull(index)
        override fun get(name: String): MatchGroup2? {
            val index = namedGroupIndices[name]
                ?: throw IllegalArgumentException("No group with name <$name>")
            return get(index)
        }

        override fun iterator(): Iterator<MatchGroup2?> = items.iterator()
    }
}

private fun matchLength(match: RegExpExecArray): Int =
    js("match.length")

private fun matchValue(match: RegExpExecArray, index: Int): String? =
    js("match[index] ?? null")

private fun matchRange(match: RegExpExecArray, index: Int): IntRange {
    val start = matchRangeStart(match, index)
    val endExclusive = matchRangeEndExclusive(match, index)
    return start until endExclusive
}

private fun matchRangeStart(match: RegExpExecArray, index: Int): Int =
    js("match.indices[index][0]")

private fun matchRangeEndExclusive(match: RegExpExecArray, index: Int): Int =
    js("match.indices[index][1]")
