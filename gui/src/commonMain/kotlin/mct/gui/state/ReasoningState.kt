package mct.gui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import mct.gui.model.GuiSettings
import mct.gui.util.nowMillis
import kotlin.time.Duration.Companion.milliseconds

private const val BATCH_WINDOW_MILLIS = 32L
private const val MAX_BATCH_SIZE = 512

private const val PUBLISH_INTERVAL_MILLIS = 250L
private const val PUBLISH_CHAR_THRESHOLD = 4_096

data class ReasoningUpdate(val reasoningContent: String, val id: Int, val terminated: Boolean = false)

/** Streaming reasoning per request id: [accept] is thread-safe, [collect] batches, and text reaches [contents] only while [visible]. */
class ReasoningState {
    /** Published text per request id; only maintained while [visible]. */
    val contents = mutableStateMapOf<Int, String>()

    val active = mutableStateMapOf<Int, Boolean>()

    private val builders = LinkedHashMap<Int, StringBuilder>()
    private val terminated = LinkedHashMap<Int, Boolean>()
    private val publishedLength = HashMap<Int, Int>()
    private val publishedAt = HashMap<Int, Long>()

    private var opened by mutableStateOf(false)

    var visible: Boolean
        get() = opened
        set(value) {
            if (opened == value) return
            opened = value
            if (value) publishAll() else clearPublished()
        }

    private val queue = Channel<ReasoningUpdate>(capacity = Channel.UNLIMITED)

    fun accept(update: ReasoningUpdate) {
        queue.trySend(update)
    }

    fun clear() {
        builders.clear()
        terminated.clear()
        publishedLength.clear()
        publishedAt.clear()
        clearPublished()
    }

    suspend fun collect() {
        val batch = ArrayList<ReasoningUpdate>(MAX_BATCH_SIZE)
        while (currentCoroutineContext().isActive) {
            batch += queue.receive()
            delay(BATCH_WINDOW_MILLIS.milliseconds)
            while (batch.size < MAX_BATCH_SIZE) {
                batch += queue.tryReceive().getOrNull() ?: break
            }

            apply(batch)
            batch.clear()
        }
    }

    /** Streaming responses deliver deltas that append; one-shot responses resend the whole text and replace. */
    private fun apply(batch: List<ReasoningUpdate>) {
        val touched = LinkedHashSet<Int>()
        batch.forEach { update ->
            val builder = builders.getOrPut(update.id, ::StringBuilder)
            if (GuiSettings.useStreamApi) {
                builder.append(update.reasoningContent)
            } else {
                builder.setLength(0)
                builder.append(update.reasoningContent)
            }
            terminated[update.id] = update.terminated
            touched += update.id
        }

        if (!opened) return
        touched.forEach(::publish)
    }

    private fun publish(id: Int, force: Boolean = false) {
        // Publish immediately on finish; otherwise throttle so growing text is not copied into snapshot state every 32 ms.
        val finished = terminated[id] == true
        val length = builders[id]?.length ?: 0
        if (!force) {
            if (!finished && !opened) return
            if (!finished) {
                val grewBy = length - (publishedLength[id] ?: 0)
                val elapsed = nowMillis() - (publishedAt[id] ?: 0L)
                if (grewBy < PUBLISH_CHAR_THRESHOLD && elapsed < PUBLISH_INTERVAL_MILLIS) return
            }
        }
        contents[id] = builders[id]?.toString().orEmpty()
        active[id] = !finished
        publishedLength[id] = length
        publishedAt[id] = nowMillis()
    }

    private fun publishAll() {
        builders.keys.forEach { publish(it, force = true) }
    }

    private fun clearPublished() {
        contents.clear()
        active.clear()
        publishedLength.clear()
        publishedAt.clear()
    }
}
