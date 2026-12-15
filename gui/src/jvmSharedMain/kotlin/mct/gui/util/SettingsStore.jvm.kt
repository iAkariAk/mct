package mct.gui.util

import mct.gui.platform.platformFileSystem
import mct.gui.platform.settingsDirectory
import mct.gui.service.core.writeAtomically

/** `~/.mct/<name>.json` on both JVM targets. */
actual fun settingsStore(): SettingStore = object : SettingStore {
    private fun path(name: String) = settingsDirectory / ("$name.json")

    override fun exists(name: String): Boolean =
        runCatching { platformFileSystem.exists(path(name)) }.getOrDefault(false)

    override fun read(name: String): String? =
        runCatching { platformFileSystem.read(path(name)) { readUtf8() } }.getOrNull()

    override fun write(name: String, text: String) {
        val target = path(name)
        writeAtomically(platformFileSystem, target) { temp ->
            platformFileSystem.write(temp) { writeUtf8(text) }
        }
    }

    override fun describe(name: String): String = path(name).toString()
}
