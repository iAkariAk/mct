package mct.gui.service.core

import mct.Env
import mct.EnvHolder
import mct.MCTPattern
import mct.cext.CextPattern
import mct.command.*
import mct.dp.compile
import mct.dp.mcjson.BuiltinMCJsonPatterns
import mct.env
import mct.gui.service.PatternSlot
import mct.gui.service.PatternSnapshot
import mct.nbt.BuiltinNbtPatterns
import mct.pointer.DataPointerPattern
import mct.serializer.MCTJson
import okio.Path.Companion.toPath

inline fun <reified T> readPatternJson(env: Env, path: String): T? =
    path.takeIf(String::isNotBlank)
        ?.let { env.fs.read(it.toPath()) { readUtf8() } }
        ?.let { MCTJson.decodeFromString<T>(it) }

// Mirrors the CLI's `--pattern-*` / `--disable-builtin-*` / `--disable-filter-*`: filter off yields `null` (extract everything); custom-only means builtins are not merged. Single construction point for every extraction and patch entry.
context(_: EnvHolder)
fun composePattern(patterns: PatternSnapshot): MCTPattern {
    fun PatternSlot.pointers(): List<DataPointerPattern>? =
        readPatternJson<List<DataPointerPattern>>(env, patterns[this].path)

    fun PatternSlot.resolve(builtin: List<DataPointerPattern>): List<DataPointerPattern>? {
        val entry = patterns[this]
        if (!entry.filtering) return null
        val custom = pointers().orEmpty()
        return if (entry.useBuiltin) builtin + custom else custom
    }

    val commandEntry = patterns[PatternSlot.Command]
    val command = readPatternJson<List<CommandExtractPattern>>(env, commandEntry.path)
        ?.compile(commandEntry.useBuiltin)
        ?: BuiltinCommandPatterns

    val componentEntry = patterns[PatternSlot.CommandComponent]
    val commandComponent = readPatternJson<List<ComponentPattern>>(env, componentEntry.path)
        ?.let { if (componentEntry.useBuiltin) BuiltinMinecraftComponentPatterns + it else it }
        ?: BuiltinMinecraftComponentPatterns

    return MCTPattern(
        nbt = PatternSlot.Nbt.resolve(BuiltinNbtPatterns),
        mcjson = PatternSlot.McJson.resolve(BuiltinMCJsonPatterns),
        command = command,
        commandData = PatternSlot.CommandData.resolve(BuiltinCommandDataPatterns),
        commandComponent = commandComponent,
        commandRegex = readPatternJson<List<CommandRegexPattern>>(env, patterns[PatternSlot.CommandRegex].path)
            .orEmpty(),
        cext = readPatternJson<CextPattern>(env, patterns[PatternSlot.Cext].path),
    )
}
