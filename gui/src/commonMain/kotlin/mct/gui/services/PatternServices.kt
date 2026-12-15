package mct.gui.services

import mct.dp.mcjson.BuiltinMCJsonPatterns
import mct.gui.model.MCTPatternState
import mct.gui.service.PatternEntry
import mct.gui.service.PatternSlot
import mct.gui.service.PatternSnapshot
import mct.nbt.BuiltinNbtPatterns
import mct.pointer.DataPointerPattern

fun builtinPointers(kind: String): List<DataPointerPattern> = when (kind) {
    "mcjson" -> BuiltinMCJsonPatterns
    "region" -> BuiltinNbtPatterns.toList()
    else -> error("未知 kind: $kind")
}

internal fun MCTPatternState.snapshot() = PatternSnapshot(
    entries.entries.associate { (slot, entry) ->
        PatternSlot.valueOf(slot.name) to PatternEntry(entry.path, entry.useBuiltin, entry.filtering)
    }
)
