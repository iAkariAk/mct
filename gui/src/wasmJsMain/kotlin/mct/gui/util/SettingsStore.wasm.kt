@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package mct.gui.util

import mct.gui.service.web.workspaceId

import web.storage.localStorage

/** Browser settings live in `localStorage`, keyed by document name. */
actual fun settingsStore(): SettingStore = object : SettingStore {
    private fun key(name: String) = if (name == "projects") "mct:${workspaceId()}:$name" else "mct:$name"

    override fun exists(name: String): Boolean = localStorage.getItem(key(name)) != null

    override fun read(name: String): String? = localStorage.getItem(key(name))

    override fun write(name: String, text: String) = localStorage.setItem(key(name), text)

    override fun describe(name: String): String = "localStorage:${key(name)}"
}
