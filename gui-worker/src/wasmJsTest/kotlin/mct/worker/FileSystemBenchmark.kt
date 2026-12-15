@file:OptIn(ExperimentalWasmJsInterop::class, ExperimentalJsExport::class)

package mct.worker

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.promise
import okio.Path.Companion.toPath
import okio.use
import web.fs.FileSystemDirectoryHandle
import kotlin.time.measureTime

/** Run inside a dedicated worker beside worker.js, with a disposable empty OPFS directory. */
@JsExport
fun benchmarkFileSystem(root: FileSystemDirectoryHandle) = CoroutineScope(Dispatchers.Default).promise {
    mount(root)
    val fs = DirectoryFileSystem()
    require(fs.list("/".toPath()).isEmpty())
    val src = "/source".toPath()
    val dst = "/target".toPath()
    val dir = "/a/b/c/d/e".toPath()
    fs.createDirectories(dir)
    val bytes = ByteArray(4 * 1024 * 1024 + 37) { (it * 31 + it / 8192).toByte() }
    val block = ByteArray(4096)
    val times = mutableListOf<String>()
    fun bench(name: String, action: () -> Unit) {
        val samples = List(4) { measureTime(action).inWholeMicroseconds }.drop(1).sorted()
        times += "$name=${samples[1] / 1000.0}ms"
    }
    bench("write") { fs.write(src) { write(bytes) } }
    bench("read") { check(fs.read(src) { readByteArray() }.contentEquals(bytes)) }
    bench("copy") { fs.copy(src, dst) }
    check(fs.read(dst) { readByteArray() }.contentEquals(bytes))
    bench("random") {
        fs.openReadOnly(dst).use { file ->
            repeat(128) {
                val offset = (it * 317 % 1024) * block.size
                check(file.read(offset.toLong(), block, 0, block.size) == block.size)
                check(block.contentEquals(bytes.copyOfRange(offset, offset + block.size)))
            }
        }
    }
    bench("small") { repeat(64) { fs.write(dir / "$it") { write(block) } } }
    bench("stat") { repeat(128) { check(fs.metadata(dir / "${it % 64}").size == 4096L) } }
    fs.openReadWrite(dst).use { file ->
        file.write(7, bytes, 11, 127)
        check(file.size() == bytes.size.toLong())
        check(file.read(7, block, 13, 127) == 127)
        check(block.copyOfRange(13, 140).contentEquals(bytes.copyOfRange(11, 138)))
        file.write(0, bytes, 5, 42)
        file.resize(23)
        file.flush()
        check(file.read(23, block, 0, 1) == -1)
    }
    check(fs.read(dst) { readByteArray() }.contentEquals(bytes.copyOfRange(5, 28)))
    bench("put") { repeat(64) { fs.put(dir / "$it", block) } }
    check(fs.list(dir).size == 64)
    bench("smallRead") {
        repeat(64) { check(fs.read(dir / "$it") { readByteArray() }.contentEquals(block)) }
    }
    val path = dir / "0"
    check(runCatching { fs.sink(path, mustCreate = true).close() }.isFailure)
    fs.delete(path)
    check(!fs.exists(path))
    fs.sink(path, mustCreate = true).close()
    check(fs.read(path) { exhausted() })
    fs.put(path, bytes.copyOf(FileProtocol.CHUNK_SIZE))
    fs.openReadOnly(path).use { file ->
        check(file.size() == FileProtocol.CHUNK_SIZE.toLong())
        check(file.read(file.size() - 3, block, 0, 4) == 3)
        check(file.read(file.size(), block, 0, 1) == -1)
    }
    fs.put(path, byteArrayOf())
    check(fs.metadata(path).size == 0L)
    fs.openReadWrite(path).use { file ->
        file.write(0, bytes, 0, 3)
        file.flush()
        file.write(3, bytes, 3, 5)
    }
    check(fs.read(path) { readByteArray() }.contentEquals(bytes.copyOf(8)))
    val lookupTimes = mutableListOf<Long>()
    bench("list") { check(fs.list(dir).size == 64) }
    repeat(4) {
        val listed = fs.list(dir)
        lookupTimes += measureTime {
            check(listed.size == 64)
            for (item in listed) check(fs.metadata(item).size == if (item == path) 8L else 4096L)
        }.inWholeMicroseconds
    }
    times += "listedStat=${lookupTimes.drop(1).sorted()[1] / 1000.0}ms"
    fs.put(dir / "1", byteArrayOf(1))
    check(fs.metadata(dir / "1").size == 1L)
    fs.openReadOnly(src).use { file ->
        bench("repeatRandom") {
            repeat(128) {
                val at = (it * 317 % 1024) * block.size
                check(file.read(at.toLong(), block, 0, block.size) == block.size)
                check(block.contentEquals(bytes.copyOfRange(at, at + block.size)))
            }
        }
        repeat(300) {
            val at = it * 8192
            check(file.read(at.toLong(), block, 0, block.size) == block.size)
            check(block.contentEquals(bytes.copyOfRange(at, at + block.size)))
        }
    }
    fs.openReadWrite(dst).use { file ->
        val count = FileProtocol.MAX_TRANSFER * 3
        file.write(0, bytes, 17, count)
        file.flush()
        check(file.size() == count.toLong())
        file.write(7, bytes, 111, FileProtocol.MAX_TRANSFER)
        file.resize(43)
    }
    check(fs.read(dst) { readByteArray() }.contentEquals(bytes.copyOfRange(17, 24) + bytes.copyOfRange(111, 147)))
    val limit = FileProtocol.WHOLE_FILE_LIMIT
    val boundary = ByteArray(limit + 1) { (it xor (it ushr 12)).toByte() }
    fs.put(dst, boundary.copyOf(limit))
    fs.openReadOnly(dst).use { file ->
        check(file.size() == limit.toLong())
        repeat(1024) {
            val at = (it * 317 % 4096) * block.size
            check(file.read(at.toLong(), block, 0, block.size) == block.size)
            check(block.contentEquals(boundary.copyOfRange(at, at + block.size)))
        }
        check(file.read(file.size(), block, 0, 1) == -1)
    }
    fs.put(dst, boundary)
    check(fs.read(dst) { readByteArray() }.contentEquals(boundary))
    times.joinToString().toJsString()
}

/** Run with a browser harness that rejects writes of 256 KiB or larger. */
@JsExport
fun verifyAsyncWriteFailure(root: FileSystemDirectoryHandle) = CoroutineScope(Dispatchers.Default).promise {
    mount(root)
    val fs = DirectoryFileSystem()
    require(fs.list("/".toPath()).isEmpty())
    val path = "/failure".toPath()
    fs.put(path, byteArrayOf(42))
    val file = fs.openReadWrite(path)
    val bytes = ByteArray(FileProtocol.CHUNK_SIZE)
    file.write(0, bytes, 0, bytes.size)
    check(runCatching { file.flush() }.exceptionOrNull() is okio.IOException)
    check(runCatching { file.close() }.exceptionOrNull() is okio.IOException)
    check(fs.read(path) { readByteArray() }.contentEquals(byteArrayOf(42)))
    "failure propagated".toJsString()
}
