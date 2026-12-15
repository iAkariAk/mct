@file:OptIn(ExperimentalWasmJsInterop::class, web.experimental.ExperimentalWebApi::class)

package mct.gui.service.web

import js.objects.unsafeJso
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.await
import mct.gui.service.DirectoryPermissions
import web.crypto.crypto
import web.events.EventHandler
import web.fs.*
import web.globals.crossOriginIsolated
import web.globals.isSecureContext
import web.idb.*
import web.storage.sessionStorage
import web.window.window

private external interface Saved : JsAny {
    var handle: FileSystemDirectoryHandle
    var id: String
}

private suspend fun workspace(value: Saved? = null): Saved? {
    val opened = CompletableDeferred<IDBDatabase>()
    val req = indexedDB.open("mct-workspace")
    req.onupgradeneeded = EventHandler { req.result.createObjectStore("handles") }
    req.onerror = EventHandler { opened.completeExceptionally(IllegalStateException("无法打开工作目录记录")) }
    req.onsuccess = EventHandler { opened.complete(req.result) }
    val db = opened.await()
    try {
        val tx =
            db.transaction("handles", if (value == null) IDBTransactionMode.readonly else IDBTransactionMode.readwrite)
        val store = tx.objectStore("handles")
        val done = CompletableDeferred<Unit>()
        tx.oncomplete = EventHandler { done.complete(Unit) }
        tx.onabort = EventHandler { done.completeExceptionally(IllegalStateException("无法保存目录授权")) }
        val read = if (value == null) store.get(IDBValidKey("root")) else null
        if (value != null) store.put(value, IDBValidKey("root"))
        done.await()
        return read?.result?.unsafeCast<Saved>()
    } finally {
        db.close()
    }
}

private fun supportsPicker(): Boolean = js("typeof window.showDirectoryPicker === 'function'")
private var stored: Saved? = null

fun workspaceId() = stored?.id.orEmpty()
fun switchWorkspace() {
    sessionStorage.setItem("mct:select", "1")
    window.location.reload()
}

sealed interface WorkspaceState {
    val message: String

    data class Choose(override val message: String) : WorkspaceState
    data class Prompt(val name: String, override val message: String) : WorkspaceState
    data class Ready(val name: String, override val message: String) : WorkspaceState
}

suspend fun accessWorkspace(action: String): WorkspaceState {
    fun prompt(reason: String = "") = stored?.let { WorkspaceState.Prompt(it.handle.name, reason) }
        ?: WorkspaceState.Choose(reason)
    return try {
        check(isSecureContext && supportsPicker()) { "请使用支持目录访问的浏览器，并通过 HTTPS 或 localhost 打开。" }
        check(crossOriginIsolated) { "页面未启用跨源隔离，请检查 COOP 和 COEP 响应头。" }
        val options = unsafeJso<DirectoryPickerOptions> { mode = FileSystemPermissionMode.readwrite }
        val handle = if (action == "restore") {
            stored = runCatching { workspace() }.getOrNull()
            val switch = runCatching {
                sessionStorage.getItem("mct:select").also { sessionStorage.removeItem("mct:select") }
            }.getOrNull()
            val previous = stored?.handle ?: return prompt()
            if (switch != null || previous.unsafeCast<DirectoryPermissions>().queryPermission(options).await()
                    .toString() != "granted"
            ) return prompt()
            previous
        } else {
            val selected = if (action == "grant") checkNotNull(stored).handle else showDirectoryPicker(options)
            if (selected.unsafeCast<DirectoryPermissions>().requestPermission(options).await()
                    .toString() != "granted"
            ) return prompt("未获得目录读写权限")
            selected
        }
        WorkerClient.mount(handle)
        val previous = stored
        val same = previous != null && runCatching { handle.isSameEntry(previous.handle) }.getOrDefault(false)
        stored = unsafeJso<Saved>().also { it.handle = handle; it.id = if (same) previous.id else crypto.randomUUID() }
        val warning = if (action == "choose" && runCatching { workspace(stored) }.isFailure)
            "浏览器未保存目录句柄，刷新后需要重新选择。" else ""
        WorkspaceState.Ready(handle.name, warning)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        prompt(e.message.orEmpty().takeUnless { it.contains("AbortError") }.orEmpty())
    }
}
