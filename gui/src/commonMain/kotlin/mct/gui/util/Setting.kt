@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package mct.gui.util

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

val SettingsJson = Json { ignoreUnknownKeys = true; encodeDefaults = false }

/** One named settings document; the host decides where it lives (a file on JVM, `localStorage` in the browser). */
interface SettingStore {
    fun exists(name: String): Boolean

    fun read(name: String): String?

    fun write(name: String, text: String)

    /** User-visible location, used in log messages. */
    fun describe(name: String): String
}

expect fun settingsStore(): SettingStore

interface Setting<T> {
    val path: String
    fun exists(): Boolean

    fun loadOrNull(): T?

    fun load(): T

    suspend fun save(value: T): Boolean
}

inline fun <reified T> setting(name: String, crossinline default: () -> T): Setting<T> = object : Setting<T> {
    override val path: String get() = settingsStore().describe(name)

    /** Serialises writes: debounced auto-save, shutdown flush and project-history updates could otherwise interleave. */
    private val writeLock = Mutex()

    override fun exists(): Boolean = settingsStore().exists(name)

    override fun loadOrNull(): T? {
        val store = settingsStore()
        if (!store.exists(name)) return null
        return runCatching { SettingsJson.decodeFromString<T>(store.read(name).orEmpty()) }.getOrNull()
    }

    override fun load(): T = loadOrNull() ?: default()

    /** A failed write is reported to the caller, which logs it; the previous document stays readable. */
    override suspend fun save(value: T): Boolean = writeLock.withLock {
        runCatching {
            settingsStore().write(name, SettingsJson.encodeToString<T>(value))
            true
        }.getOrElse { false }
    }
}
