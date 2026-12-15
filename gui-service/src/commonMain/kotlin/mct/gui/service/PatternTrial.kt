package mct.gui.service

import mct.Logger
import mct.MCTPattern
import mct.cext.CextPattern
import mct.command.CommandExtractPattern
import mct.command.ComponentPattern
import mct.command.extractTextFromCommands
import mct.dp.compile
import mct.pointer.DataPointer
import mct.pointer.DataPointerPattern
import mct.pointer.compile
import mct.serializer.MCTJson

fun PatternSlot.tryDraft(source: String, sample: String): List<String> {
    fun pointer(value: String) =
        MCTJson.decodeFromString<DataPointer>(MCTJson.encodeToString(value)).compile()

    return when (this) {
        PatternSlot.Command, PatternSlot.CommandRegex -> {
            val pattern = if (this == PatternSlot.Command) {
                MCTPattern(command = MCTJson.decodeFromString<List<CommandExtractPattern>>(source).compile(false))
            } else {
                MCTPattern(command = emptyMap(), commandRegex = MCTJson.decodeFromString(source))
            }
            with(Logger.None) {
                extractTextFromCommands(sample, pattern, useIntrinsic = false).map {
                    "${it.indices}  ·  ${it.format}\n${it.content}"
                }
            }
        }

        PatternSlot.CommandComponent -> {
            val key = sample.substringBefore(' ')
            val rule = MCTJson.decodeFromString<List<ComponentPattern>>(source).firstOrNull {
                "${it.namespace}:${it.name}" == key || it.namespace == "minecraft" && it.name == key
            } ?: return emptyList()
            if (rule.pattern?.match(pointer(sample.substringAfter(' ', ""))) == false) emptyList()
            else listOf("${rule.namespace}:${rule.name}")
        }

        PatternSlot.Cext -> MCTJson.decodeFromString<CextPattern>(source).flatten()
            .firstOrNull { it.patternRegex.matches(sample) }?.let { listOf(it.select) }.orEmpty()

        else -> {
            val path = pointer(sample)
            val rules = MCTJson.decodeFromString<List<DataPointerPattern>>(source)
            val index = rules.indexOfFirst { it.match(path) }
            if (index < 0) emptyList() else listOf("规则 #${index + 1}  ·  ${rules[index].kind}")
        }
    }
}
