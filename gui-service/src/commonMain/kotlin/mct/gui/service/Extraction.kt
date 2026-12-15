package mct.gui.service

import kotlinx.serialization.Serializable

@Serializable
enum class PatternSlot { Nbt, McJson, Command, CommandData, CommandComponent, CommandRegex, Cext }

@Serializable
data class PatternEntry(
    val path: String = "",
    val useBuiltin: Boolean = true,
    val filtering: Boolean = true,
)

@Serializable
data class PatternSnapshot(val entries: Map<PatternSlot, PatternEntry> = emptyMap()) {
    operator fun get(slot: PatternSlot): PatternEntry = entries[slot] ?: PatternEntry()
}

@Serializable
data class ExtractRequest(
    val input: String,
    val output: String,
    val mode: String,
    val patterns: PatternSnapshot = PatternSnapshot(),
    val prettyOutput: Boolean = false,
)

@Serializable
data class ExtractSummary(val groupCount: Int, val textCount: Int, val output: String)
