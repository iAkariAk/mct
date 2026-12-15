@file:OptIn(ExperimentalWasmJsInterop::class)

package mct.gui.service

import js.buffer.ArrayBuffer
import js.buffer.SharedArrayBuffer
import js.typedarrays.Int32Array
import web.fs.FileSystemDirectoryHandle
import kotlin.js.Promise

external interface RpcMessage : JsAny {
    var version: Int
    var id: Int
    var type: String
    var method: String?
    var payload: ArrayBuffer?
    var cancellation: Int32Array<SharedArrayBuffer>?
    var root: FileSystemDirectoryHandle?
    var message: String?
}

external interface DirectoryPermissions : JsAny {
    fun queryPermission(options: JsAny): Promise<JsString>
    fun requestPermission(options: JsAny): Promise<JsString>
}
