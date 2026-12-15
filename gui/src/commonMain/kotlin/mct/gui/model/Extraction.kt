package mct.gui.model

enum class RunMode(val key: String, val label: String, val description: String) {
    Region("region", "Region (.mca)", "读取区域文件，提取告示牌、方块实体等 NBT 文本。"),
    Datapack("datapack", "Datapack", "读取数据包，提取 MCFunction 命令与 JSON 文本。"),
    Cext("cext", "Cext", "按自定义规则文件中的路径正则提取文本。"),
    ;

    /** Shared constant list: a fresh list per access would defeat recomposition skipping in the rule editor. */
    val patternSlots: List<MCTPatternSlot>
        get() = when (this) {
            Region -> RegionPatternSlots
            Datapack -> DatapackPatternSlots
            Cext -> MCTPatternSlot.entries
        }
}

private val RegionPatternSlots = listOf(
    MCTPatternSlot.Nbt,
    MCTPatternSlot.Command,
    MCTPatternSlot.CommandData,
    MCTPatternSlot.CommandRegex,
)

private val DatapackPatternSlots = listOf(
    MCTPatternSlot.McJson,
    MCTPatternSlot.Command,
    MCTPatternSlot.CommandData,
    MCTPatternSlot.CommandRegex,
)

enum class MCTPatternSlot(
    val label: String,
    val description: String,
    val builtinToggle: Boolean = false,
    val filterToggle: Boolean = false,
) {
    Nbt("Region NBT 规则", "告示牌、方块实体等 Region NBT 文本", builtinToggle = true, filterToggle = true),
    McJson("MCJson 规则", "数据包内 JSON 文本", builtinToggle = true, filterToggle = true),
    Command("MCFunction 命令规则", "命令文本提取规则，如 say、title", builtinToggle = true),
    CommandData("Command Data 规则", "命令参数中的 SNBT / 文本组件数据", builtinToggle = true, filterToggle = true),
    CommandComponent("Command Component 规则", "命令参数中带 component 的数据", builtinToggle = true),
    CommandRegex("Command 正则规则", "补充的正则提取规则"),
    Cext("Cext 自定义规则", "按文件路径正则匹配的自定义提取规则"),
}
