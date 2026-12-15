@file:OptIn(ExperimentalAtomicApi::class)

package mct.gui.state

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import mct.LoggerLevel
import mct.gui.model.LogEntry
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.time.Duration.Companion.milliseconds

private const val BATCH_WINDOW_MILLIS = 40L
private const val MAX_ENTRIES = 5_000
private const val MAX_PENDING_ENTRIES = 4_096
private const val MAX_BATCH_SIZE = 512

private val DEFAULT_LEVELS = setOf(
    LoggerLevel.Info,
    LoggerLevel.Warning,
    LoggerLevel.Error,
    LoggerLevel.Debug,
)

private data class QueuedLog(
    val generation: Long,
    val entry: LogEntry,
)

/** One find-bar hit: the entry it belongs to, plus the matched range inside that entry's message. */
data class LogHit(
    val sequence: Long,
    val range: IntRange,
)

/** Bounded, thread-safe log queue; [collect] coalesces bursts, drops entries a [clear] superseded, and maintains [visible] and [searchHits] incrementally. */
@Suppress("ControlFlowWithEmptyBody")
class LogConsoleState {
    /** Every entry received, including those hidden by [levelFilter]. */
    val lines = mutableStateListOf(LogEntry(null, "就绪。"))

    val visible = mutableStateListOf<LogEntry>()

    private var filteredBy by mutableStateOf(DEFAULT_LEVELS)

    var levelFilter: Set<LoggerLevel>
        get() = filteredBy
        set(value) {
            if (filteredBy == value) return
            filteredBy = value
            rebuildVisible()
        }

    var searchVisible by mutableStateOf(false)
        private set

    /** Bumped by [openSearch] so pressing Ctrl+F again re-focuses an already open field. */
    var searchFocusRequest by mutableIntStateOf(0)
        private set

    private var queriedBy by mutableStateOf("")

    var searchQuery: String
        get() = queriedBy
        set(value) {
            if (queriedBy == value) return
            queriedBy = value
            reindexHits()
        }

    val searchHits = mutableStateListOf<LogHit>()

    /** Index into [searchHits] that the find bar is focused on; -1 when the query has no hit. */
    var searchHitIndex by mutableIntStateOf(-1)
        private set

    val currentHit: LogHit? get() = searchHits.getOrNull(searchHitIndex)

    private val queue = Channel<QueuedLog>(
        capacity = MAX_PENDING_ENTRIES,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val generation = AtomicLong(0)

    /** [collect], the single reader, stamps sequence numbers: stamping in [add] would not be ordered across producers. */
    private var nextSequence = 1L

    init {
        rebuildVisible()
    }

    fun add(entry: LogEntry) {
        queue.trySend(QueuedLog(generation.load(), entry))
    }

    fun clear() {
        val _ = generation.incrementAndFetch()
        while (queue.tryReceive().isSuccess) {
        }
        lines.clear()
        visible.clear()
        searchHits.clear()
        searchHitIndex = -1
    }

    fun openSearch() {
        searchVisible = true
        searchFocusRequest++
    }

    fun closeSearch() {
        searchVisible = false
    }

    fun stepHit(delta: Int) {
        val size = searchHits.size
        if (size == 0) return
        val current = searchHitIndex.takeIf { it in 0 until size } ?: 0
        searchHitIndex = (current + delta).mod(size)
    }

    /** [searchHits] is ordered by sequence, so a row binary-searches its hits instead of walking the whole index. */
    fun hitsFor(sequence: Long): List<IntRange> {
        if (searchHits.isEmpty()) return emptyList()
        var low = 0
        var high = searchHits.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (searchHits[mid].sequence < sequence) low = mid + 1 else high = mid
        }
        if (low == searchHits.size || searchHits[low].sequence != sequence) return emptyList()
        val ranges = ArrayList<IntRange>(4)
        var index = low
        while (index < searchHits.size && searchHits[index].sequence == sequence) {
            ranges += searchHits[index].range
            index++
        }
        return ranges
    }

    suspend fun collect() {
        val batch = ArrayList<QueuedLog>(MAX_BATCH_SIZE)
        while (currentCoroutineContext().isActive) {
            batch += queue.receive()
            delay(BATCH_WINDOW_MILLIS.milliseconds)
            while (batch.size < MAX_BATCH_SIZE) {
                batch += queue.tryReceive().getOrNull() ?: break
            }

            // Filtering the batch is pure CPU work; only the observable list mutations hop onto the UI thread.
            val current = generation.load()
            val entries = batch.asSequence()
                .filter { it.generation == current }
                .map { queued ->
                    // Number in arrival order, once, so the find-bar index stays sorted.
                    queued.entry.takeIf { it.sequence != 0L }
                        ?: queued.entry.copy(sequence = nextSequence++)
                }
                .toList()
            batch.clear()
            if (entries.isEmpty()) continue

            withContext(Dispatchers.Main.immediate) {
                // A `clear()` may have run while this batch was filtered; those entries belong to the discarded run.
                if (generation.load() != current) return@withContext
                lines.appendTrimming(entries, MAX_ENTRIES)
                val added = entries.filter(::shows)
                // A trim drops hits whose entries left the list, so rebuild; trimming is rare, only once the cap is hit.
                if (visible.appendTrimming(added, MAX_ENTRIES)) {
                    reindexHits()
                } else {
                    appendHits(added)
                }
            }
        }
    }

    private fun rebuildVisible() {
        visible.clear()
        visible.addAll(lines.filter(::shows))
        reindexHits()
    }

    private fun reindexHits() {
        searchHits.clear()
        appendHits(visible)
        searchHitIndex = if (searchHits.isEmpty()) -1 else 0
    }

    /** Appends never shift existing hits, so the focused index survives streaming; it is re-seated only when unset or past the end. */
    private fun appendHits(entries: List<LogEntry>) {
        val query = queriedBy
        if (query.isNotEmpty()) {
            for ((val message, val sequence) in entries) {
                for (range in occurrences(message, query)) {
                    searchHits += LogHit(sequence, range)
                }
            }
        }
        searchHitIndex = when {
            searchHits.isEmpty() -> -1
            searchHitIndex !in searchHits.indices -> 0
            else -> searchHitIndex
        }
    }

    private fun shows(entry: LogEntry) = entry.level == null || entry.level in filteredBy
}

private fun MutableList<LogEntry>.appendTrimming(entries: List<LogEntry>, cap: Int): Boolean {
    if (entries.isEmpty()) return false
    val overflow = (size + entries.size - cap).coerceAtLeast(0)
    if (overflow > 0) {
        subList(0, minOf(overflow, size)).clear()
    }
    addAll(entries)
    return overflow > 0
}

private fun occurrences(text: String, query: String): List<IntRange> {
    val result = ArrayList<IntRange>(1)
    var from = 0
    while (true) {
        val at = text.indexOf(query, from, ignoreCase = true)
        if (at < 0) return result
        result += at until at + query.length
        from = at + query.length
    }
}
