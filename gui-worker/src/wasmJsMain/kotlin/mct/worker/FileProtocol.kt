@file:OptIn(ExperimentalWasmJsInterop::class)

package mct.worker

import js.buffer.DataView
import js.buffer.SharedArrayBuffer
import js.typedarrays.Int32Array
import js.typedarrays.Uint8Array

internal object FileProtocol {
    const val STATUS = 0
    const val HEADER_BYTES = 32
    const val MISSING = -1L
    const val DIRECTORY = -2L
    const val WHOLE_FILE_LIMIT = 16 * 1024 * 1024
    const val MAX_TRANSFER = 512 * 1024
    const val STAT_BATCH = 32
    const val CHUNK_SIZE = 256 * 1024

    const val NOT_FOUND = -2
    const val ERROR = -1
    const val PENDING = 0
    const val OK = 1
    const val RESIZE = 3

    const val POLL_MS = 100
    const val IO_TIMEOUT_MS = 30_000
    const val MOVE_TIMEOUT_MS = 300_000
}

internal enum class FileOp {
    STAT, OPEN, READ, WRITE, SIZE, RESIZE, FLUSH, CLOSE, LIST, BROWSE, MKDIR, DELETE, MOVE, COPY, CONTINUE, PUT, STAT_MANY
}

// One outstanding request. postMessage publishes the request, STATUS publishes the reply.
internal class SharedChannel(val memory: SharedArrayBuffer) {
    val state = Int32Array(memory, 0, 1)
    val payload = Uint8Array(memory, FileProtocol.HEADER_BYTES)
    private val header = DataView(memory, 0, FileProtocol.HEADER_BYTES)
    var length: Int
        get() = header.getInt32(4)
        set(value) = header.setInt32(4, value)
    var handle: Int
        get() = header.getInt32(8)
        set(value) = header.setInt32(8, value)
    var op: FileOp
        get() = FileOp.entries[header.getInt32(12)]
        set(value) = header.setInt32(12, value.ordinal)
    var offset: Double
        get() = header.getFloat64(16)
        set(value) = header.setFloat64(16, value)
    var size: Long
        get() = header.getFloat64(24).toLong()
        set(value) = header.setFloat64(24, value.toDouble())

    fun bytes() = payload.subarray(0, length)
}
