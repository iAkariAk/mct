@file:OptIn(
    kotlin.js.ExperimentalWasmJsInterop::class,
    kotlin.wasm.ExperimentalWasmInterop::class,
    kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class
)

package mct.gui.service

import js.buffer.ArrayBuffer
import js.typedarrays.Uint8Array
import kotlin.wasm.unsafe.WebAssembly
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

private fun memoryBuffer(memory: WebAssembly.Memory): ArrayBuffer = js("memory.buffer")

// Views into linear memory must never outlive the allocation or be transferred.
fun ByteArray.toBuffer(offset: Int = 0, count: Int = size - offset): ArrayBuffer {
    if (count == 0) return ArrayBuffer(0)
    return withScopedMemoryAllocator { allocator ->
        val ptr = allocator.allocate(count)
        repeat(count) { (ptr + it).storeByte(this[offset + it]) }
        val start = ptr.address.toInt()
        memoryBuffer(wasmMemory).slice(start, start + count)
    }
}

fun ArrayBuffer.copyBytes(target: ByteArray = ByteArray(byteLength), offset: Int = 0): ByteArray {
    return Uint8Array(this).copyBytes(target, offset)
}

fun Uint8Array<*>.copyBytes(target: ByteArray = ByteArray(length), offset: Int = 0): ByteArray {
    val count = length
    if (count == 0) return target
    withScopedMemoryAllocator { allocator ->
        val ptr = allocator.allocate(count)
        Uint8Array(memoryBuffer(wasmMemory), ptr.address.toInt(), count).set(this)
        repeat(count) { target[offset + it] = (ptr + it).loadByte() }
    }
    return target
}

fun ByteArray.copyToView(target: Uint8Array<*>, count: Int, offset: Int = 0) {
    require(offset in 0..size && count in 0..minOf(size - offset, target.length))
    if (count == 0) return
    withScopedMemoryAllocator { allocator ->
        val ptr = allocator.allocate(count)
        repeat(count) { (ptr + it).storeByte(this[offset + it]) }
        target.set(Uint8Array(memoryBuffer(wasmMemory), ptr.address.toInt(), count))
    }
}
