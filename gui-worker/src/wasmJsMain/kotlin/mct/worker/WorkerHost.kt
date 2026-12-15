@file:OptIn(ExperimentalWasmJsInterop::class)

package mct.worker

import js.atomic.Atomics
import js.atomic.WaitStatus
import js.atomic.timedOut
import js.buffer.SharedArrayBuffer
import js.globals.globalThis
import js.numbers.JsNumbers.toJsInt
import js.numbers.JsNumbers.toKotlinInt
import js.objects.unsafeJso
import js.typedarrays.Int32Array
import js.typedarrays.Uint8Array
import kotlinx.coroutines.*
import mct.gui.service.*
import okio.FileNotFoundException
import okio.IOException
import web.encoding.TextDecoder
import web.events.EventHandler
import web.fs.FileSystemDirectoryHandle
import web.workers.DedicatedWorkerGlobalScope
import web.workers.Worker
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import mct.worker.FileProtocol as Protocol

internal val self = globalThis.unsafeCast<DedicatedWorkerGlobalScope>()

internal external interface FileRequest : JsAny {
    var type: String
    var memory: SharedArrayBuffer?
    var path: String
    var arg: String
    var operationId: Int
}

// Chrome's TextDecoder requires a non-shared view. Only error messages use this path.
private val decoder by lazy { TextDecoder() }
private fun decode(data: Uint8Array<*>): String =
    if (data.length == 0) "" else decoder.decode(data.slice())

internal fun send(type: String, id: Int = 0, payload: ByteArray? = null, message: String? = null) {
    val buffer = payload?.toBuffer()
    self.postMessage(unsafeJso<RpcMessage>().also {
        it.type = type
        it.id = id
        it.payload = buffer
        it.message = message
    }, transfer = if (buffer == null) [] else [buffer])
}

internal fun reply(id: Int, payload: ByteArray) = send("result", id, payload)
internal fun fail(id: Int, message: String) = send("error", id, message = message)
internal fun event(payload: ByteArray) = send("event", payload = payload)

internal fun ready(scope: CoroutineScope, invoke: (Int, String, ByteArray) -> (() -> Unit)) {
    var active = 0
    var cancel: (() -> Unit)? = null
    self.onmessage = EventHandler { event ->
        val data = checkNotNull(event.data).unsafeCast<RpcMessage>()
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                check(data.version == RpcInvocations.VERSION) { "协议版本不匹配" }
                when (data.type) {
                    "mount" -> {
                        mount(checkNotNull(data.root))
                        send("result", data.id)
                    }

                    "invoke" -> {
                        active = data.id
                        operationId = active
                        fileSession++
                        cancellation = data.cancellation
                        cancel = invoke(active, checkNotNull(data.method), checkNotNull(data.payload).copyBytes())
                    }

                    "cancel" -> if (data.id == active) cancel?.invoke()
                    else -> error("未知操作")
                }
            } catch (e: Throwable) {
                if (e is CancellationException) {
                    ensureActive()
                }
                fail(data.id, e.message ?: e.toString())
            }
        }
    }
    send("ready")
}

private var cancellation: Int32Array<SharedArrayBuffer>? = null
internal var fileSession = 0
    private set
private var operationId = 0
private var service: Worker? = null
private var shared: SharedChannel? = null

internal suspend fun mount(root: FileSystemDirectoryHandle) {
    val next = Worker("./worker.js?role=fs")
    val mounted = CompletableDeferred<Unit>()
    next.onerror = EventHandler { event ->
        val reason = event.message.ifBlank { "文件服务异常退出" }
        if (!mounted.completeExceptionally(IOException(reason)) && service === next) send("fatal", message = reason)
    }
    next.onmessage = EventHandler { event ->
        val data = checkNotNull(event.data).unsafeCast<RpcMessage>()
        when (data.type) {
            "ready" -> next.postMessage(unsafeJso<RpcMessage>().also { it.type = "mount"; it.root = root })
            "result" -> mounted.complete(Unit)
            else -> mounted.completeExceptionally(IOException(data.message ?: "目录挂载失败"))
        }
    }
    try {
        withTimeout(60.seconds) { mounted.await() }
        service?.terminate()
        shared = null
        fileSession++
        service = next
    } catch (e: Throwable) {
        next.terminate()
        throw e
    }
}

// The result aliases the shared buffer and is valid only until the next exchange.
internal fun exchange(
    op: FileOp,
    handle: Int,
    path: String,
    arg: String,
    offset: Double,
    bytes: ByteArray?,
    count: Int,
    dataOffset: Int,
): SharedChannel {
    val worker = checkNotNull(service)
    if (cancelled()) abort(worker, "已取消")
    var operation = op
    var capacity = maxOf(Protocol.MAX_TRANSFER, count)
    var resultSize = Protocol.MISSING
    while (true) {
        val previous = shared
        val channel = previous?.takeIf { it.payload.length >= capacity }
            ?: SharedChannel(SharedArrayBuffer(Protocol.HEADER_BYTES + capacity))
        val state = channel.state
        channel.op = operation
        channel.handle = handle
        channel.offset = offset
        channel.size = resultSize
        channel.length = count
        if (bytes != null && operation != FileOp.CONTINUE) bytes.copyToView(channel.payload, count, dataOffset)
        Atomics.store(state, Protocol.STATUS, Protocol.PENDING.toJsInt())
        worker.postMessage(unsafeJso<FileRequest>().also {
            it.type = "fs"
            it.memory = if (channel !== previous) channel.memory else null
            it.path = path
            it.arg = arg
            it.operationId = operationId
        })
        shared = channel
        val timeout = if (op == FileOp.MOVE || op == FileOp.COPY) Protocol.MOVE_TIMEOUT_MS else Protocol.IO_TIMEOUT_MS
        val start = TimeSource.Monotonic.markNow()
        while (Atomics.wait(state, Protocol.STATUS, Protocol.PENDING, Protocol.POLL_MS) == WaitStatus.timedOut) {
            if (cancelled()) abort(worker, "已取消")
            if (start.elapsedNow().inWholeMilliseconds >= timeout) abort(worker, "文件服务响应超时")
        }
        val status = Atomics.load(state, Protocol.STATUS).toKotlinInt()
        val size = channel.length
        if (status == Protocol.RESIZE) {
            // CONTINUE returns only the pending payload. Preserve the snapshot size for EOF.
            resultSize = channel.size
            capacity = size
            operation = FileOp.CONTINUE
            continue
        }
        if (status == Protocol.NOT_FOUND) throw FileNotFoundException(decode(channel.bytes()))
        if (status < 0) throw IOException(decode(channel.bytes()))
        return channel
    }
}

private fun cancelled() = cancellation?.let { Atomics.load(it, 0).toKotlinInt() != 0 } == true

private fun abort(worker: Worker, reason: String): Nothing {
    worker.terminate()
    service = null
    shared = null
    send("fatal", message = reason)
    if (cancelled()) throw CancellationException(reason)
    throw IOException(reason)
}
