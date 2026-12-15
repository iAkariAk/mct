package mct.gui.service.core

import mct.MCTPattern
import mct.cext.CextFormatKind
import mct.command.ArgSelection
import mct.command.IndexSelector
import mct.command.PostCondition
import mct.command.PreCondition
import mct.gui.service.PatternNode.Layout
import mct.model.DataPointerPatternKind
import mct.model.patch.ContentKind
import mct.pointer.DataPointerPattern
import mct.command.PostCondition.Companion as Post
import mct.command.PreCondition.Companion as Pre
import mct.gui.service.PatternNode as Node

internal fun MCTPattern.preview(): List<Node> = listOf(
    commands(),
    regexes(),
    paths("Region NBT", nbt),
    paths("MCJson", mcjson),
    paths("Command Data", commandData),
    section("Command Component", commandComponent?.map {
        Node("${it.namespace}:${it.name}", children = listOf(it.pattern?.node() ?: Node("整个组件")))
    }),
    section("Cext", cext?.flatten()?.map {
        val effective = it.kind.attachTo(this)
        val (type, rules) = when (val kind = it.kind) {
            is CextFormatKind.MCJson -> "MCJson" to listOf(paths("MCJson", effective.mcjson))
            is CextFormatKind.Nbt -> "NBT · ${kind.compression}" to listOf(paths("NBT", effective.nbt))
            is CextFormatKind.Snbt -> "SNBT" to listOf(paths("SNBT", effective.nbt))
            is CextFormatKind.MCFunction -> "MCFunction" to listOf(
                effective.commands(), paths("Command Data", effective.commandData), effective.regexes()
            )
        }
        Node(type, it.select, rules, Layout.File)
    }),
)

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
        Node("规则 ${index + 1}", children = listOf(
            Node("前置条件", children = listOf(rule.preCondition.node())),
            rule.selector.node(),
            Node("后置条件", children = listOf(rule.postCondition.node())),
        ), layout = Layout.Flow)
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
        Node(argument(entry.key), when (val selection = entry.value) {
            null, ArgSelection.PlainEntire -> "全文"
            ArgSelection.TextComponentEntire -> "文本组件"
            ArgSelection.SnbtEntire -> "SNBT"
            ArgSelection.ItemStack -> "物品堆叠"
            ArgSelection.BlockState -> "方块状态"
            is ArgSelection.WithInfo -> listOfNotNull(selection.syntax, selection.format).joinToString(" · ")
        })
    })
}
