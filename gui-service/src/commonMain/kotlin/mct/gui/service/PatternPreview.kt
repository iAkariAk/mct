package mct.gui.service

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import mct.MCTPattern
import mct.cext.CextFormatKind
import mct.cext.CextPatternEntry
import mct.command.*
import mct.gui.service.PatternNode.Layout
import mct.model.DataPointerPatternKind
import mct.model.patch.ContentKind
import mct.pointer.DataPointerPattern
import mct.serializer.MCTJson
import mct.util.toRegex2
import mct.command.PostCondition.Companion as Post
import mct.command.PreCondition.Companion as Pre
import mct.gui.service.PatternNode as Node

fun MCTPattern.preview(): List<Node> = listOf(
    commands(),
    regexes(),
    paths("Region NBT", nbt),
    paths("MCJson", mcjson),
    paths("Command Data", commandData),
    section("Command Component", commandComponent?.map {
        Node("${it.namespace}:${it.name}", children = listOf(it.pattern?.node() ?: Node("整个组件")))
    }),
    section("Cext", cext?.flatten()?.map {
        fileNode(it, this)
    }),
)

private fun fileNode(entry: CextPatternEntry, base: MCTPattern): Node {
    val effective = entry.kind.attachTo(base)
    val (type, rules) = when (val kind = entry.kind) {
        is CextFormatKind.MCJson -> "MCJson" to listOf(paths("MCJson", effective.mcjson))
        is CextFormatKind.Nbt -> "NBT · ${kind.compression}" to listOf(paths("NBT", effective.nbt))
        is CextFormatKind.Snbt -> "SNBT" to listOf(paths("SNBT", effective.nbt))
        is CextFormatKind.MCFunction -> "MCFunction" to listOf(
            effective.commands(), paths("Command Data", effective.commandData), effective.regexes()
        )
    }
    return Node(type, entry.select, rules, Layout.File)
}

private fun section(title: String, items: List<Node>?, disabled: String = "未启用") =
    Node(title, if (items == null) disabled else "${items.size} 项", items.orEmpty(), Layout.Section)

private fun paths(title: String, patterns: List<DataPointerPattern>?) =
    section(title, patterns?.map { it.node() }, "不过滤 · 提取全部")

private fun DataPointerPattern.node(): Node {
    val (mode, path, inverse) = when (this) {
        is DataPointerPattern.Equal -> Triple("完整路径", value, negative)
        is DataPointerPattern.Right -> Triple("路径后缀", right, negative)
        is DataPointerPattern.Regex -> Triple("路径正则", regex, negative)
    }
    val target = when (val content = kind) {
        ContentKind.Text -> Node("文本")
        ContentKind.Command -> Node("命令")
        is ContentKind.Structure -> when (val source = content.patterns) {
            is DataPointerPatternKind.InheritFrom -> Node("结构 · ${content.format}", "继承 ${source.inherit}")
            is DataPointerPatternKind.Custom -> Node(
                "结构 · ${content.format}", source.inheritFrom?.let { "继承 $it" }.orEmpty(),
                source.patterns.orEmpty().map { it.node() }
            )
        }
    }
    return Node(if (inverse) "非$mode" else mode, path, listOf(target), Layout.Path)
}

private fun MCTPattern.regexes() = section("Command Regex", commandRegex.map { rule ->
    Node(
        rule.regex.options.joinToString().ifEmpty { "正则表达式" }, rule.regex.pattern,
        rule.groups.map { entry ->
            val info = entry.value
            Node(
                if (entry.key == 0) "组 0 · 完整匹配" else "捕获组 ${entry.key}",
                "语法  ${info?.syntax ?: "未指定"}    ·    格式  ${info?.format ?: "自动推断"}",
                layout = Layout.Group
            )
        }, Layout.Regex
    )
})

private fun MCTPattern.commands() = section("Command", command.map { entry ->
    Node("/${entry.key}", "${entry.value.size} 条规则", entry.value.mapIndexed { index, rule ->
        Node(
            "规则 ${index + 1}", children = listOf(
                Node("前置条件", children = listOf(rule.preCondition.node())),
                rule.selector.node(),
                Node("后置条件", children = listOf(rule.postCondition.node())),
            ), layout = Layout.Flow
        )
    }, Layout.Command)
})

private fun PreCondition.node(): Node = when (this) {
    Pre.Any -> Node("无限制")
    is Pre.And -> Node("全部满足", children = conditions.map { it.node() })
    is Pre.Or -> Node("任一满足", children = conditions.map { it.node() })
    is Pre.None -> Node("均不满足", children = conditions.map { it.node() })
    is Pre.WithSize -> Node("参数数量", "${if (strict) "=" else "≥"} $size")
    is Pre.WithSizeIn -> Node("参数数量", range.toString())
    is Pre.Regex -> Node("命令正则", regex)
    else -> Node("自定义条件")
}

private fun PostCondition.node(): Node = when (this) {
    Post.Any -> Node("无限制")
    is Post.And -> Node("全部满足", children = conditions.map { it.node() })
    is Post.Or -> Node("任一满足", children = conditions.map { it.node() })
    is Post.None -> Node("均不满足", children = conditions.map { it.node() })
    is Post.At -> Node(argument(position), children = listOf(condition.node()))
    is Post.MatchRegex -> Node("参数正则", regex)
    is Post.Contain -> Node("包含", content)
    is Post.Equal -> Node("等于", content)
    else -> Node("内置条件", toString().removePrefix("Matches{").removeSuffix("}"))
}

private fun argument(index: Int) = if (index < 0) "倒数第 ${-index} 个参数" else "参数 $index"

private fun IndexSelector.node() = when (this) {
    is IndexSelector.Greedy -> Node("贪婪选择", "从${argument(position)}到末尾")
    is IndexSelector.NonGreedy -> Node("逐项选择", children = positions.map { entry ->
        Node(
            argument(entry.key), when (val selection = entry.value) {
                null, ArgSelection.PlainEntire -> "全文"
                ArgSelection.TextComponentEntire -> "文本组件"
                ArgSelection.SnbtEntire -> "SNBT"
                ArgSelection.ItemStack -> "物品堆叠"
                ArgSelection.BlockState -> "方块状态"
                is ArgSelection.WithInfo -> listOfNotNull(selection.syntax, selection.format).joinToString(" · ")
            }
        )
    })
}

fun PatternSlot.previewRule(value: JsonElement): Node = when (this) {
    PatternSlot.Command -> {
        val rule = MCTJson.decodeFromJsonElement<CommandExtractPattern>(value)
        rule.preCondition.validate()
        rule.postCondition.validate()
        (rule.selector as? IndexSelector.NonGreedy)?.let {
            require(it.positions.isNotEmpty() && 0 !in it.positions) { "请至少选择一个非零参数位置" }
        }
        require(rule.command.isNotBlank()) { "请输入命令名" }
        MCTPattern(command = mapOf(rule.command to listOf(rule))).commands().children.single().children.single()
            .copy(label = "/${rule.command}")
    }

    PatternSlot.CommandRegex -> {
        val rule = MCTJson.decodeFromJsonElement<CommandRegexPattern>(value)
        MCTPattern(commandRegex = listOf(rule)).regexes().children.single()
    }

    PatternSlot.CommandComponent -> {
        val rule = MCTJson.decodeFromJsonElement<ComponentPattern>(value)
        require(rule.name.isNotBlank()) { "请输入组件名" }
        Node("${rule.namespace}:${rule.name}", children = listOf(rule.pattern?.node() ?: Node("整个组件")))
    }

    PatternSlot.Cext -> {
        val rule = MCTJson.decodeFromJsonElement<CextPatternEntry>(value)
        rule.patternRegex
        fileNode(rule, MCTPattern.Default)
    }

    else -> {
        val rule = MCTJson.decodeFromJsonElement<DataPointerPattern>(value)
        if (rule is DataPointerPattern.Regex) rule.regex.toRegex2()
        rule.node()
    }
}

fun PatternSlot.newRule() = MCTJson.parseToJsonElement(
    when (this) {
        PatternSlot.Command -> """{"command":"say","pre":{"type":"any"},"selector":{"type":"greedy","position":1},"post":{"type":"any"}}"""
        PatternSlot.CommandComponent -> """{"namespace":"minecraft","name":"custom_name"}"""
        PatternSlot.CommandRegex -> """{"regex":"(.+)","groups":{"1":null}}"""
        PatternSlot.Cext -> """{"select":"level[.]dat","kind":{"type":"nbt","compression":"gzip"}}"""
        else -> """{"type":"right","right":">#Name"}"""
    }
)

private fun PreCondition.validate() {
    when (this) {
        is Pre.And -> conditions.validateGroup { it.validate() }
        is Pre.Or -> conditions.validateGroup { it.validate() }
        is Pre.None -> conditions.validateGroup { it.validate() }
        is Pre.WithSize -> require(size >= 0) { "参数数量不能为负数" }
        is Pre.WithSizeIn -> require(range.first >= 0 && !range.isEmpty()) { "参数范围应满足 0 ≤ 最少 ≤ 最多" }
        is Pre.Regex -> regex.toRegex2()
    }
}

private fun PostCondition.validate() {
    when (this) {
        is Post.And -> conditions.validateGroup { it.validate() }
        is Post.Or -> conditions.validateGroup { it.validate() }
        is Post.None -> conditions.validateGroup { it.validate() }
        is Post.At -> {
            require(position != 0) { "指定参数位置不能为 0" }
            condition.validate()
        }

        is Post.MatchRegex -> regex.toRegex2()
    }
}

private inline fun <T> List<T>.validateGroup(check: (T) -> Unit) {
    require(isNotEmpty()) { "条件组至少需要一个子条件" }
    forEach(check)
}
