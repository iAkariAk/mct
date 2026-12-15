@file:OptIn(ExperimentalWasmJsInterop::class)

package mct.gui.service.web

import js.atomic.Atomics
import js.buffer.SharedArrayBuffer
import js.numbers.JsNumbers.toJsInt
import js.objects.unsafeJso
import js.typedarrays.Int32Array
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import mct.gui.service.*
import web.events.EventHandler
import web.fs.FileSystemDirectoryHandle
import web.workers.Worker
import kotlin.time.Duration.Companion.seconds

private fun message(): RpcMessage = unsafeJso { version = RpcInvocations.VERSION }

internal object WorkerClient {
    private val queue = Mutex()
    private var serial = 0
    private var root: FileSystemDirectoryHandle? = null
    private var worker: Worker? = null
    private var ready = CompletableDeferred<Unit>()
    private var pending: CompletableDeferred<ByteArray>? = null
    private var cancellation: Int32Array<SharedArrayBuffer>? = null
    private var callback: ((BackendEvent) -> Unit)? = null

    private fun stop(reason: String) {
        worker?.terminate()
        worker = null
        val cause = IllegalStateException(reason)
        ready.completeExceptionally(cause)
        pending?.completeExceptionally(cause)
    }

    private suspend fun connect(directory: FileSystemDirectoryHandle) {
        if (worker == null) {
            val next = Worker("./worker/worker.js?role=compute")
            worker = next
            ready = CompletableDeferred()
            next.onerror = EventHandler { if (worker === next) stop("Worker 启动失败") }
            next.onmessageerror = EventHandler { if (worker === next) stop("无法解析 Worker 消息") }
            next.onmessage = EventHandler { event ->
                if (worker === next) {
                    val data = checkNotNull(event.data).unsafeCast<RpcMessage>()
                    when (data.type) {
                        "ready" -> ready.complete(Unit)
                        "event" -> callback?.invoke(RpcCbor.decodeFromByteArray(checkNotNull(data.payload).copyBytes()))
                        "fatal" -> stop(data.message ?: "Worker 退出")
                        "result" -> if (data.id == serial) pending?.complete(data.payload?.copyBytes() ?: byteArrayOf())
                        else -> if (data.id == serial) pending?.completeExceptionally(
                            IllegalStateException(
                                data.message ?: "Worker 错误"
                            )
                        )
                    }
                }
            }
        }
        try {
            withTimeout(60.seconds) { ready.await() }
            request(message().also { it.type = "mount"; it.root = directory })
            root = directory
        } catch (e: Throwable) {
            stop(e.message ?: "挂载失败")
            throw e
        }
    }

    private suspend fun request(data: RpcMessage): ByteArray {
        data.id = ++serial
        val result = CompletableDeferred<ByteArray>()
        pending = result
        try {
            val next = checkNotNull(worker)
            val buffer = data.payload
            if (buffer == null) next.postMessage(data) else next.postMessage(data, [buffer])
            return result.await()
        } finally {
            pending = null
        }
    }

    suspend fun mount(directory: FileSystemDirectoryHandle) = queue.withLock { connect(directory) }

    fun disconnect() {
        root = null
        stop("已断开工作目录")
    }

    fun cancel() {
        val signal = cancellation ?: return
        Atomics.store(signal, 0, 1.toJsInt())
        worker?.postMessage(message().also { it.type = "cancel"; it.id = serial })
    }

    suspend inline fun <reified I, reified O> call(
        method: RpcInvocation<I, O>, input: I, noinline onEvent: (BackendEvent) -> Unit = {},
    ): O = RpcCbor.decodeFromByteArray(invoke(method.name, RpcCbor.encodeToByteArray(input), onEvent))

    private suspend fun invoke(method: String, payload: ByteArray, onEvent: (BackendEvent) -> Unit) = queue.withLock {
        if (worker == null) connect(checkNotNull(root) { "请先授权工作目录" })
        callback = onEvent
        try {
            cancellation = Int32Array(SharedArrayBuffer(Int.SIZE_BYTES))
            val task = message().also {
                it.type = "invoke"
                it.method = method
                it.payload = payload.toBuffer()
                it.cancellation = cancellation
            }
            withContext(NonCancellable) { request(task) }
        } finally {
            cancellation = null
            callback = null
        }
    }
}

suspend fun browserPathExists(path: String) = WorkerClient.call(RpcInvocations.exists, path)
suspend fun browseDirectory(path: String) = WorkerClient.call(RpcInvocations.browse, path)
