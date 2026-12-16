package mct.gui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*
import mct.gui.service.PatternSlot
import mct.gui.service.newRule

internal fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

@Composable
internal fun RuleForm(slot: PatternSlot, obj: JsonObject, change: (JsonObject) -> Unit) {
    fun put(key: String, value: JsonElement) = change(JsonObject(obj + (key to value)))
    @Composable
    fun field(key: String, label: String, default: String = "") {
        OutlinedTextField(
            if (key in obj) obj.string(key) else default, { put(key, JsonPrimitive(it)) },
            Modifier.fillMaxWidth(), label = { Text(label) }, maxLines = 6,
        )
    }
    when (slot) {
        PatternSlot.Command -> {
            field("command", "命令名")
            CommandFields(obj, change)
        }

        PatternSlot.CommandRegex -> {
            field("regex", "正则表达式")
            val groups = obj["groups"] as? JsonObject ?: JsonObject(emptyMap())
            Text("捕获组 · 0 表示完整匹配", style = MaterialTheme.typography.labelLarge)
            IndexedFields(groups, groupsMode = true) { put("groups", it) }
        }

        PatternSlot.CommandComponent -> {
            field("namespace", "命名空间", "minecraft")
            field("name", "组件名")
            val pattern = obj["pattern"] as? JsonObject
            TextSwitch(pattern != null, {
                put("pattern", if (it) PatternSlot.CommandData.newRule() else JsonNull)
            }, "限定组件路径")
            if (pattern != null) RuleForm(PatternSlot.CommandData, pattern) { put("pattern", it) }
        }

        PatternSlot.Cext -> {
            field("select", "文件路径正则")
            val kind = obj["kind"] as? JsonObject
            Choices(
                kind?.string("type").orEmpty(), listOf(
                    "nbt" to "NBT", "snbt" to "SNBT", "mcjson" to "MCJson", "mcfunction" to "MCFunction",
                )
            ) { put("kind", buildJsonObject { put("type", it) }) }
            if (kind?.string("type") == "nbt") {
                Text("压缩方式", style = MaterialTheme.typography.labelLarge)
                Choices(
                    kind.string("compression").ifBlank { "none" },
                    listOf("none" to "无", "gzip" to "Gzip", "zlib" to "Zlib")
                ) {
                    put("kind", JsonObject(kind + ("compression" to JsonPrimitive(it))))
                }
            }
        }

        else -> {
            val mode = obj.string("type")
            val key = if (mode == "equal") "value" else mode
            Choices(mode, listOf("right" to "路径后缀", "equal" to "完整路径", "regex" to "路径正则")) {
                val next = if (it == "equal") "value" else it
                change(JsonObject(obj - key + ("type" to JsonPrimitive(it)) + (next to JsonPrimitive(obj.string(key)))))
            }
            field(key, if (mode == "regex") "路径正则" else "数据路径")
            TextSwitch(obj.string("negative") == "true", { put("negative", JsonPrimitive(it)) }, "反向匹配")
            val kind = obj["kind"] as? JsonObject
            Choices(
                kind?.string("type") ?: "text", listOf(
                    "text" to "文本", "command" to "命令", "structure" to "结构",
                )
            ) { selected ->
                put("kind", buildJsonObject {
                    put("type", selected)
                    if (selected == "structure") {
                        put("format", "json_str")
                        put("patterns", buildJsonObject {
                            put("type", "inherit_from")
                            put("inherit", "mcjson")
                        })
                    }
                })
            }
            if (kind?.string("type") == "structure") {
                Choices(kind.string("format"), formats) {
                    put("kind", JsonObject(kind + ("format" to JsonPrimitive(it))))
                }
                val patterns = kind["patterns"] as? JsonObject
                if (patterns?.string("type") == "inherit_from") {
                    Text("继承规则", style = MaterialTheme.typography.labelLarge)
                    Choices(
                        patterns.string("inherit"), listOf(
                            "nbt" to "NBT", "mcjson" to "MCJson", "command_data" to "Command Data",
                        )
                    ) {
                        val next = JsonObject(patterns + ("inherit" to JsonPrimitive(it)))
                        put("kind", JsonObject(kind + ("patterns" to next)))
                    }
                }
            }
        }
    }
}

@Composable
internal fun Choices(selected: String, options: List<Pair<String, String>>, select: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (value, label) ->
            FilterChip(
                selected = selected == value,
                onClick = { if (selected != value) select(value) },
                label = { Text(label) },
                leadingIcon = if (selected == value) ({ Icon(Icons.Outlined.Check, null) }) else null,
                shape = MaterialTheme.shapes.extraLarge,
            )
        }
    }
}

private val formats = listOf(
    "plain_str" to "纯文本", "json_str" to "JSON 字符串", "snbt_str" to "SNBT 字符串",
    "json_obj" to "JSON 对象", "nbt_obj" to "NBT 对象",
)

@Composable
internal fun IndexedFields(entries: JsonObject, groupsMode: Boolean, change: (JsonObject) -> Unit) {
    val label = if (groupsMode) "捕获组" else "参数"
    entries.forEach { (index, value) ->
        val info = value as? JsonObject ?: JsonObject(emptyMap())
        fun update(next: JsonElement) = change(JsonObject(entries + (index to next)))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$label $index", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            IconButton({ change(JsonObject(entries - index)) }) { Icon(Icons.Outlined.Delete, "移除$label $index") }
        }
        if (groupsMode) {
            fun set(key: String, option: String) {
                update(JsonObject(if (option.isEmpty()) info - key else info + (key to JsonPrimitive(option))))
            }
            Choices(
                info.string("syntax"), listOf(
                    "" to "未指定", "Compound" to "复合", "List" to "列表", "SingleQuoteString" to "单引号",
                    "DoubleQuoteString" to "双引号", "LiteralString" to "字面量",
                )
            ) { set("syntax", it) }
            Choices(info.string("format"), listOf("" to "自动推断") + formats) { set("format", it) }
        } else {
            Choices(
                info.string("type").ifBlank { "plain_entire" }, listOf(
                    "plain_entire" to "全文", "text_component_entire" to "文本组件", "snbt_entire" to "SNBT",
                    "item_stack" to "物品堆叠", "block_state" to "方块状态",
                )
            ) { update(buildJsonObject { put("type", it) }) }
        }
    }
    var input by remember { mutableStateOf("") }
    val index = input.toIntOrNull()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            input, { input = it }, Modifier.weight(1f), singleLine = true,
            label = { Text(if (groupsMode) "组号 ≥ 0" else "位置（负数倒数）") })
        FilledTonalButton(
            enabled = index != null && index.toString() !in entries && (if (groupsMode) index >= 0 else index != 0),
            onClick = {
                change(JsonObject(entries + (index.toString() to JsonNull)))
                input = ""
            },
        ) { Text("添加$label") }
    }
}
