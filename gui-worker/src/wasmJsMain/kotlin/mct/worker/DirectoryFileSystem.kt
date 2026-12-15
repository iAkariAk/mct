@file:OptIn(ExperimentalWasmJsInterop::class)

package mct.worker

import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import mct.gui.service.DirectoryEntry
import mct.gui.service.RpcCbor
import mct.gui.service.copyBytes
import mct.worker.FileOp.*
import okio.*
import okio.Path.Companion.toPath
import mct.worker.FileProtocol as Protocol

internal class DirectoryFileSystem : FileSystem() {
    private var closed = false
    private var session = fileSession
    private var listing = emptyList<String>()
    private var positions = emptyMap<String, Int>()
    private val metadataCache = mutableMapOf<String, Long>()
    private var lastStat = -1

    private fun forgetListing() {
        listing = emptyList()
        positions = emptyMap()
        metadataCache.clear()
        lastStat = -1
    }

    private fun checkSession() {
        check(!closed)
        if (session != fileSession) {
            forgetListing()
            session = fileSession
        }
    }

    // Only sparse reads of immutable snapshots enter this cache.
    private data class Block(val owner: RemoteHandle, val offset: Long)
    private val blocks = linkedMapOf<Block, ByteArray>()
    private var cachedBytes = 0

    private fun remember(key: Block, bytes: ByteArray) {
        while (blocks.size >= 256 || cachedBytes + bytes.size > 16 * 1024 * 1024) {
            cachedBytes -= blocks.remove(blocks.keys.first())!!.size
        }
        blocks[key] = bytes
        cachedBytes += bytes.size
    }

    private fun resolve(path: Path): Path {
        var depth = 0
        for (part in path.segments) when (part) {
            "." -> Unit
            ".." -> if (depth == 0) throw IOException("Outside mount: $path") else depth--
            else -> depth++
        }
        return ("/".toPath() / path).normalized()
    }

    private fun call(
        op: FileOp,
        handle: Int = 0,
        path: String = "",
        arg: String = "",
        offset: Long = 0,
        data: ByteArray? = null,
        count: Int = 0,
        dataOffset: Int = 0,
    ): SharedChannel {
        checkSession()
        when (op) {
            PUT, MKDIR, DELETE, MOVE, COPY, WRITE, RESIZE, FLUSH -> forgetListing()
            OPEN -> if (arg != "read") forgetListing()
            else -> Unit
        }
        return exchange(op, handle, path, arg, offset.toDouble(), data, count, dataOffset)
    }

    private fun request(op: FileOp, path: Path, arg: String = "", count: Int = 0) =
        call(op, path = resolve(path).toString(), arg = arg, count = count)

    fun put(path: Path, bytes: ByteArray) {
        if (bytes.size <= Protocol.WHOLE_FILE_LIMIT) {
            call(PUT, path = resolve(path).toString(), data = bytes, count = bytes.size)
        } else {
            write(path) { write(bytes) }
        }
    }

    fun browse(path: String) = RpcCbor.decodeFromByteArray<List<DirectoryEntry>>(
        request(BROWSE, path.toPath()).bytes().copyBytes()
    )

    private fun stat(path: String): Long {
        checkSession()
        val index = positions[path]
        if (index != null) {
            val sequential = lastStat >= 0 && index == lastStat + 1
            lastStat = index
            metadataCache[path]?.let { return it }
            if (sequential) {
                val batch = listing.subList(index, minOf(index + Protocol.STAT_BATCH, listing.size))
                val encoded = RpcCbor.encodeToByteArray(batch)
                if (encoded.size <= Protocol.MAX_TRANSFER) {
                    val response = call(STAT_MANY, data = encoded, count = encoded.size)
                    val sizes = RpcCbor.decodeFromByteArray<List<Long>>(response.bytes().copyBytes())
                    metadataCache.clear()
                    sizes.forEachIndexed { i, size ->
                        if (size != Protocol.MISSING) metadataCache[batch[i]] = size
                    }
                    metadataCache[path]?.let { return it }
                }
            }
        }
        return call(STAT, path = path).size
    }

    override fun metadataOrNull(path: Path): FileMetadata? =
        when (val size = stat(resolve(path).toString())) {
            Protocol.MISSING -> null
            Protocol.DIRECTORY -> FileMetadata(isDirectory = true)
            else -> FileMetadata(isRegularFile = true, size = size)
        }

    override fun canonicalize(path: Path) = resolve(path).also { metadata(it) }
    override fun listOrNull(dir: Path): List<Path>? {
        forgetListing()
        val names = request(LIST, dir).bytes().copyBytes()
        if (names.isEmpty()) return null
        val parent = resolve(dir)
        val paths = RpcCbor.decodeFromByteArray<List<String>>(names).map { parent / it }.sorted()
        listing = paths.map { it.toString() }
        positions = listing.indices.associateBy { listing[it] }
        return paths
    }

    override fun list(dir: Path) = listOrNull(dir) ?: throw IOException("Cannot list $dir")
    override fun createDirectory(dir: Path, mustCreate: Boolean) {
        request(MKDIR, dir, mustCreate.toString())
    }

    override fun delete(path: Path, mustExist: Boolean) {
        request(DELETE, path, mustExist.toString())
    }

    override fun copy(source: Path, target: Path) {
        request(COPY, source, resolve(target).toString())
    }

    override fun atomicMove(source: Path, target: Path) {
        request(MOVE, source, resolve(target).toString())
    }

    override fun createSymlink(source: Path, target: Path): Unit = throw IOException("Unsupported symlink")
    override fun source(file: Path) = handle(file, "read", Protocol.CHUNK_SIZE).use { it.source() }
    override fun sink(file: Path, mustCreate: Boolean) =
        handle(file, if (mustCreate) "newSink" else "truncate").use { it.sink() }

    override fun appendingSink(file: Path, mustExist: Boolean) =
        openReadWrite(file, false, mustExist).use { it.sink(it.size()) }

    override fun openReadOnly(file: Path) = handle(file, "read")
    override fun openReadWrite(file: Path, mustCreate: Boolean, mustExist: Boolean): FileHandle {
        require(!mustCreate || !mustExist)
        return handle(file, if (mustCreate) "new" else if (mustExist) "existing" else "write")
    }

    private fun handle(file: Path, mode: String, prefetch: Int = 0): FileHandle {
        val reply = request(OPEN, file, mode, prefetch)
        return RemoteHandle(reply.handle, reply.size, reply.bytes().copyBytes())
    }

    private inner class RemoteHandle(
        private val id: Int,
        private val snapshotSize: Long,
        private var buffer: ByteArray,
    ) : FileHandle(snapshotSize == Protocol.MISSING) {
        private var start = 0L
        private var length = buffer.size
        private var writing = false
        private var writeLimit = Protocol.CHUNK_SIZE
        private var readLimit = if (length > 0) Protocol.MAX_TRANSFER else 32 * 1024
        private var cached = false
        private var nextRead = if (length > 0) length.toLong() else -1L

        private fun drain(op: FileOp = WRITE) {
            if (!writing) {
                if (op != WRITE && id != 0) call(op, id)
                return
            }
            val count = length
            length = 0
            writing = false
            call(op, id, offset = start, data = buffer, count = count)
        }

        override fun protectedSize(): Long {
            if (snapshotSize >= 0) return snapshotSize
            drain()
            return call(SIZE, id).size
        }

        override fun protectedResize(size: Long) {
            drain()
            length = 0
            nextRead = -1
            call(RESIZE, id, offset = size)
        }

        override fun protectedFlush() = drain(FLUSH)
        override fun protectedClose() {
            if (snapshotSize < 0) forgetListing()
            if (cached) {
                val iterator = blocks.entries.iterator()
                while (iterator.hasNext()) {
                    val item = iterator.next()
                    if (item.key.owner === this) {
                        cachedBytes -= item.value.size
                        iterator.remove()
                    }
                }
            }
            drain(CLOSE)
        }

        override fun protectedRead(fileOffset: Long, array: ByteArray, arrayOffset: Int, byteCount: Int): Int {
            if (byteCount == 0) return 0
            drain()
            if (snapshotSize >= 0 && fileOffset >= snapshotSize) return -1
            val relative = fileOffset - start
            if (relative >= 0 && relative < length) {
                val from = relative.toInt()
                val n = minOf(byteCount, length - from)
                buffer.copyInto(array, arrayOffset, from, from + n)
                return n
            }

            val contiguous = fileOffset == nextRead
            val sparse = snapshotSize >= 0 && !contiguous && byteCount <= 64 * 1024
            val key = if (sparse) Block(this, fileOffset) else null
            if (key != null) {
                val hit = blocks.remove(key)
                if (hit != null) {
                    blocks[key] = hit
                    val n = minOf(byteCount, hit.size)
                    hit.copyInto(array, arrayOffset, 0, n)
                    nextRead = fileOffset + n
                    return n
                }
            }
            val size = minOf(Protocol.MAX_TRANSFER, if (contiguous) maxOf(readLimit, byteCount) else byteCount)
            readLimit = when {
                !contiguous -> 32 * 1024
                size < Protocol.CHUNK_SIZE -> Protocol.CHUNK_SIZE
                else -> Protocol.MAX_TRANSFER
            }
            val data = call(READ, id, offset = fileOffset, count = size).bytes()
            length = 0
            if (data.length == 0) return -1
            nextRead = fileOffset + data.length
            if (data.length <= byteCount) {
                data.copyBytes(array, arrayOffset)
                if (key != null) {
                    cached = true
                    remember(key, array.copyOfRange(arrayOffset, arrayOffset + data.length))
                }
                return data.length
            }
            if (buffer.size < data.length) buffer = ByteArray(data.length)
            data.copyBytes(buffer)
            start = fileOffset
            length = data.length
            buffer.copyInto(array, arrayOffset, 0, byteCount)
            return byteCount
        }

        override fun protectedWrite(fileOffset: Long, array: ByteArray, arrayOffset: Int, byteCount: Int) {
            if (byteCount == 0) return
            nextRead = -1
            if (writing && start + length != fileOffset) {
                drain()
                writeLimit = Protocol.CHUNK_SIZE
            }
            var pos = 0
            while (pos < byteCount) {
                // Full blocks can be staged straight from the caller's Wasm array.
                if (!writing && byteCount - pos >= writeLimit) {
                    call(WRITE, id, offset = fileOffset + pos, data = array, count = writeLimit, dataOffset = arrayOffset + pos)
                    pos += writeLimit
                    writeLimit = Protocol.MAX_TRANSFER
                    length = 0
                    continue
                }
                if (!writing) {
                    start = fileOffset + pos
                    length = 0
                    writing = true
                }
                val n = minOf(byteCount - pos, writeLimit - length)
                if (length + n > buffer.size) {
                    buffer = buffer.copyOf(maxOf(length + n, minOf(writeLimit, buffer.size * 2)))
                }
                array.copyInto(buffer, length, arrayOffset + pos, arrayOffset + pos + n)
                length += n
                pos += n
                if (length == writeLimit) {
                    drain()
                    writeLimit = Protocol.MAX_TRANSFER
                }
            }
        }
    }

    override fun close() {
        closed = true
    }
}
