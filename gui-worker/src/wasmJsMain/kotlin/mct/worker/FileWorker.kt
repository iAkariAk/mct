@file:OptIn(ExperimentalWasmJsInterop::class, web.experimental.ExperimentalWebApi::class)

package mct.worker

import js.atomic.Atomics
import js.buffer.ArrayBuffer
import js.errors.toThrowable
import js.iterable.isYield
import js.numbers.JsNumbers.toJsInt
import js.objects.unsafeJso
import js.promise.Promise
import js.promise.await
import js.promise.catch
import js.typedarrays.Uint8Array
import kotlinx.coroutines.*
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import mct.gui.service.*
import mct.worker.FileOp.*
import web.blob.arrayBuffer
import web.encoding.TextEncoder
import web.errors.DOMException
import web.events.EventHandler
import web.file.File
import web.fs.*
import web.streams.abort
import web.streams.close
import web.streams.pipeTo
import mct.worker.FileProtocol as Protocol

private suspend fun <T : FileSystemHandle> Promise<T>.optional(): T? =
    catch<T?> { error ->
        when (error?.unsafeCast<DOMException>()?.name?.toString()) {
            "NotFoundError", "TypeMismatchError" -> null
            else -> throw error.toThrowable()
        }
    }.await()

private class Handle(val entry: FileSystemFileHandle, val writable: Boolean, val scope: CoroutineScope) {
    private var snapshot: File? = null
    private var pendingWrite: Deferred<Result<Unit>>? = null
    private var ahead: Deferred<Result<Uint8Array<ArrayBuffer>>>? = null
    private var aheadOffset = -1.0
    private var aheadCount = 0

    private suspend fun readBlock(file: File, offset: Double, count: Int): Uint8Array<ArrayBuffer> {
        val previous = ahead
        ahead = null
        val block = if (previous != null && offset == aheadOffset && count == aheadCount) {
            previous.await().getOrNull()
        } else {
            previous?.cancel()
            null
        }
        val result = block ?: Uint8Array(file.slice(offset, offset + count).arrayBuffer())
        val next = offset + result.length
        if (!writable && count >= Protocol.CHUNK_SIZE && next < file.size && result.length == count) {
            aheadOffset = next
            aheadCount = Protocol.MAX_TRANSFER
            ahead = scope.async {
                runCatching { Uint8Array(file.slice(next, next + Protocol.MAX_TRANSFER).arrayBuffer()) }
            }
        }
        return result
    }

    private var position = 0.0
    private var stream: FileSystemWritableFileStream? = null

    suspend fun openSnapshot(channel: SharedChannel): Uint8Array<ArrayBuffer> {
        val file = entry.getFile()
        snapshot = file
        channel.size = file.size.toLong()
        return when {
            channel.size <= Protocol.WHOLE_FILE_LIMIT -> Uint8Array(file.arrayBuffer())
            channel.length > 0 -> readBlock(file, 0.0, channel.length)
            else -> empty
        }
    }

    suspend fun truncate() {
        stream = entry.createWritable()
    }

    suspend fun operate(channel: SharedChannel): Uint8Array<ArrayBuffer> {
        val op = channel.op
        val offset = channel.offset
        if (op == CLOSE) ahead?.cancel()
        // The browser owns the previous non-shared slice while compute fills the next block.
        // Keep failures sticky so a later close cannot silently commit a partial stream.
        pendingWrite?.await()?.getOrThrow()
        pendingWrite = null
        val finish = op == CLOSE || op == FLUSH || op == PUT
        if (op == WRITE || op == RESIZE || finish && channel.length > 0) {
            check(writable)
            val writer = stream ?: entry.createWritable(unsafeJso {
                keepExistingData = op != RESIZE || offset != 0.0
            }).also {
                stream = it
                position = 0.0
            }
            try {
                if (op == RESIZE) {
                    writer.truncate(offset)
                    position = minOf(position, offset)
                } else {
                    val length = channel.length
                    if (position != offset) writer.seek(offset)
                    // FileSystemWritableFileStream requires a non-shared BufferSource.
                    val bytes = channel.bytes().slice()
                    if (op == WRITE && length >= Protocol.CHUNK_SIZE) {
                        pendingWrite = scope.async(start = CoroutineStart.UNDISPATCHED) {
                            runCatching {
                                try {
                                    writer.write(bytes)
                                    Unit
                                } catch (failure: Throwable) {
                                    stream = null
                                    val _ = runCatching { writer.abort() }
                                    throw failure
                                }
                            }
                        }
                    } else writer.write(bytes)
                    position = offset + length
                }
            } catch (e: Throwable) {
                stream = null
                val _ = runCatching { writer.abort() }
                throw e
            }
            if (!finish) return empty
        }
        val writer = stream
        stream = null
        writer?.close()
        if (finish) return empty
        val file = snapshot ?: entry.getFile()
        channel.size = file.size.toLong()
        if (op == SIZE) return empty
        require(op == READ)
        return readBlock(file, offset, channel.length)
    }
}

private val empty by lazy { Uint8Array<ArrayBuffer>(0) }
private val encoder by lazy { TextEncoder() }
private fun encode(text: String) = encoder.encode(text)
private class Absent(path: String) : Exception(path)

private class FileServer(val root: FileSystemDirectoryHandle, val scope: CoroutineScope) {
    private var serial = 0
    private var operationId = 0
    private val directories = linkedMapOf<String, FileSystemDirectoryHandle>()
    private val handles = mutableMapOf<Int, Handle>()
    private val entries = linkedMapOf<String, FileSystemHandle>()
    private var shared: SharedChannel? = null

    private fun remember(path: String, entry: FileSystemHandle) {
        if (entries.size >= 512) entries.remove(entries.keys.first())
        entries[path] = entry
    }

    private var remainder: Uint8Array<ArrayBuffer>? = null

    private suspend fun locate(path: String): Pair<FileSystemDirectoryHandle, String> {
        if (path == "/") return root to ""
        val parts = path.drop(1).split('/')
        require(path.startsWith('/') && parts.none { it.isEmpty() || it == ".." || it == "." || '\\' in it })
        var dir = root
        var prefix = ""
        for (part in parts.dropLast(1)) {
            prefix += "/$part"
            dir = directories[prefix] ?: (entries[prefix] as? FileSystemDirectoryHandle) ?: run {
                val child = dir.getDirectoryHandleAsync(part).optional() ?: throw Absent(path)
                if (directories.size >= 128) directories.remove(directories.keys.first())
                directories[prefix] = child
                child
            }
        }
        return dir to parts.last()
    }

    private suspend fun operate(request: FileRequest, channel: SharedChannel): Uint8Array<ArrayBuffer> {
        if (operationId != request.operationId) {
            entries.clear()
            directories.clear()
            operationId = request.operationId
        }
        val op = channel.op
        val path = request.path
        val arg = request.arg
        if (op == CONTINUE) return checkNotNull(remainder).also { remainder = null }
        if (channel.handle != 0) {
            val handle = handles.getValue(channel.handle)
            if (op == CLOSE) handles.remove(channel.handle)
            return handle.operate(channel)
        }
        if (op == STAT_MANY) {
            val paths = RpcCbor.decodeFromByteArray<List<String>>(channel.bytes().copyBytes())
            require(paths.size <= Protocol.STAT_BATCH)
            val sizes = coroutineScope {
                paths.chunked(8).flatMap { group ->
                    group.map { item ->
                        async {
                            // A large listing may already have evicted these handles.
                            try {
                                val entry = entries[item] ?: run {
                                    val [parent, child] = locate(item)
                                    parent.getFileHandleAsync(child).optional()
                                        ?: parent.getDirectoryHandleAsync(child).optional()
                                }
                                when (entry) {
                                    is FileSystemDirectoryHandle -> Protocol.DIRECTORY
                                    is FileSystemFileHandle -> entry.getFile().size.toLong()
                                    else -> Protocol.MISSING
                                }
                            } catch (failure: Throwable) {
                                currentCoroutineContext().ensureActive()
                                // Retry failed speculative lookups individually on demand.
                                Protocol.MISSING
                            }
                        }
                    }.awaitAll()
                }
            }
            return Uint8Array(RpcCbor.encodeToByteArray(sizes).toBuffer())
        }
        val [dir, name] = locate(path)
        val entry = entries[path] ?: when {
            name.isEmpty() -> root
            op == MKDIR && arg == "false" -> dir.getDirectoryHandle(name, unsafeJso { create = true })
            op == LIST || op == BROWSE -> dir.getDirectoryHandleAsync(name).optional()
            op == OPEN && (arg == "read" || arg == "existing") || op == COPY || op == MOVE ->
                dir.getFileHandleAsync(name).optional()
            op == PUT || op == OPEN && (arg == "write" || arg == "truncate") ->
                dir.getFileHandle(name, unsafeJso { create = true })
            else -> dir.getFileHandleAsync(name).optional() ?: dir.getDirectoryHandleAsync(name).optional()
        }?.also { remember(path, it) }
        when (op) {
            STAT -> channel.size = when (entry) {
                null -> Protocol.MISSING
                is FileSystemDirectoryHandle -> Protocol.DIRECTORY
                is FileSystemFileHandle -> entry.getFile().size.toLong()
                else -> error("Unknown file system handle")
            }

            LIST, BROWSE -> {
                if (entry !is FileSystemDirectoryHandle) throw Absent(path)
                val rows = mutableListOf<DirectoryEntry>()
                val prefix = path.trimEnd('/') + "/"
                val iterator = entry.values()
                while (true) {
                    val step = iterator.next().await()
                    if (!isYield(step)) break
                    val child = step.value
                    remember(prefix + child.name, child)
                    rows.add(DirectoryEntry(child.name, child is FileSystemDirectoryHandle))
                }
                val bytes = if (op == LIST) {
                    RpcCbor.encodeToByteArray(rows.map { it.name })
                } else RpcCbor.encodeToByteArray(rows)
                return Uint8Array(bytes.toBuffer())
            }

            MKDIR -> {
                check(entry == null || arg != "true" && entry is FileSystemDirectoryHandle) { "Already exists: $path" }
                if (entry == null) remember(path, dir.getDirectoryHandle(name, unsafeJso { create = true }))
            }

            OPEN, PUT -> {
                require(name.isNotEmpty() && entry !is FileSystemDirectoryHandle)
                val exclusive = arg == "new" || arg == "newSink"
                check(entry == null || !exclusive) { "Already exists: $path" }
                val file = when {
                    entry is FileSystemFileHandle -> entry
                    exclusive -> dir.getFileHandle(name, unsafeJso { create = true }).also { remember(path, it) }
                    else -> throw Absent(path)
                }
                val handle = Handle(file, arg != "read", scope)
                if (op == PUT || arg == "truncate" || arg == "newSink") handle.truncate()
                if (op == PUT) return handle.operate(channel)
                val initial = if (arg == "read") handle.openSnapshot(channel) else empty
                // A complete snapshot has no server-side handle to close.
                if (arg == "read" && channel.size <= Protocol.WHOLE_FILE_LIMIT) return initial
                channel.handle = ++serial
                handles[serial] = handle
                return initial
            }

            DELETE, MOVE, COPY -> {
                require(name.isNotEmpty())
                if (entry == null) throw Absent(path)
                if (op != DELETE) {
                    require(entry is FileSystemFileHandle)
                    val [targetDir, targetName] = locate(arg)
                    require(targetName.isNotEmpty())
                    val target = targetDir.getFileHandle(targetName, unsafeJso { create = true })
                    if (entry.isSameEntry(target)) return empty
                    entry.getFile().stream().pipeTo(target.createWritable())
                }
                if (op != COPY) {
                    dir.removeEntry(name)
                    entries.remove(path)
                    if (entry is FileSystemDirectoryHandle) {
                        entries.clear()
                        directories.clear()
                    }
                }
            }

            else -> error("Unknown operation: $op")
        }
        return empty
    }

    suspend fun handle(request: FileRequest) {
        request.memory?.let { shared = SharedChannel(it) }
        val channel = checkNotNull(shared)
        val state = channel.state
        var status = Protocol.OK
        val result = try {
            operate(request, channel)
        } catch (e: Throwable) {
            if (e is CancellationException) {
                currentCoroutineContext().ensureActive()
            }
            val optional = channel.op == STAT || channel.op == LIST || channel.op == DELETE && request.arg == "false"
            if (e is Absent && optional) empty else {
                status = if (e is Absent) Protocol.NOT_FOUND else Protocol.ERROR
                encode(e.message ?: e.toString())
            }
        }
        val buffer = channel.payload
        if (result.length > buffer.length) {
            remainder = result
            status = Protocol.RESIZE
        } else buffer.set(result)
        channel.length = result.length
        Atomics.store(state, Protocol.STATUS, status.toJsInt())
        Atomics.notify(state, Protocol.STATUS)
    }
}

internal fun serveFiles(scope: CoroutineScope) {
    var server: FileServer? = null
    self.onmessage = EventHandler { event ->
        val request = checkNotNull(event.data).unsafeCast<RpcMessage>()
        scope.launch {
            if (request.type == "mount") {
                try {
                    val root: JsAny? = request.root
                    check(root is FileSystemDirectoryHandle)
                    val options = unsafeJso<DirectoryPickerOptions> { mode = FileSystemPermissionMode.readwrite }
                    check(root.unsafeCast<DirectoryPermissions>().queryPermission(options).await().toString() == "granted")
                    server = FileServer(root, scope)
                    send("result")
                } catch (e: Throwable) {
                    if (e is CancellationException) {
                        ensureActive()
                    }
                    fail(0, e.message ?: "目录授权失败")
                }
            } else checkNotNull(server).handle(request.unsafeCast<FileRequest>())
        }
    }
    send("ready")
}
