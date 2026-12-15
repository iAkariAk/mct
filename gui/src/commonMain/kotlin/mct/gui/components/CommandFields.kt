package mct.gui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*

private val groups = linkedMapOf("and" to "全部满足 · AND", "or" to "任一满足 · OR", "none" to "均不满足 · NONE")
private val preTypes = mapOf("with_size" to "参数数量", "with_size_in" to "数量范围")
private val postTypes = mapOf("equal" to "等于", "contain" to "包含", "at" to "指定参数 · AT")

private fun condition(type: String) = buildJsonObject {
    put("type", type)
    when (type) {
        "with_size" -> put("size", 1)
        "with_size_in" -> put("range", buildJsonArray { add(1); add(3) })
        "regex" -> put("regex", ".+")
        "equal", "contain" -> put("content", "")
        "at" -> {
            put("position", 1)
            put("condition", buildJsonObject { put("type", "equal"); put("content", "") })
        }
    }
}

private fun JsonObject.updated(key: String, item: JsonElement) = JsonObject(this + (key to item))

@Composable
private fun NumberField(
    label: String,
    value: JsonElement?,
    modifier: Modifier = Modifier,
    change: (JsonPrimitive) -> Unit
) {
    val input = (value as? JsonPrimitive)?.contentOrNull.orEmpty()
    OutlinedTextField(
        input, { change(it.toIntOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(it)) },
        modifier, label = { Text(label) }, singleLine = true, isError = input.toIntOrNull() == null
    )
}

@Composable
internal fun CommandFields(obj: JsonObject, change: (JsonObject) -> Unit) {
    for ((key, name) in listOf("pre" to "前置条件", "selector" to "参数选择", "post" to "后置条件")) {
        val part = obj[key] as? JsonObject ?: condition("any")
        fun update(next: JsonObject) = change(obj.updated(key, next))
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                if (key != "selector") {
                    ConditionFields(part, key == "pre", 0, null, ::update)
                } else {
                    val greedy = part.string("type") == "greedy"
                    Choices(part.string("type"), listOf("greedy" to "从指定位置到末尾", "non_greedy" to "逐项选择")) {
                        update(buildJsonObject {
                            put("type", it)
                            if (it == "greedy") put("position", 1)
                            else put("positions", buildJsonObject { put("1", JsonNull) })
                        })
                    }
                    if (greedy) {
                        NumberField("起始位置 · 负数从末尾计数", part["position"], Modifier.fillMaxWidth()) {
                            update(part.updated("position", it))
                        }
                    } else IndexedFields(part["positions"] as? JsonObject ?: JsonObject(emptyMap()), false) {
                        update(part.updated("positions", it))
                    }
                }
            }
        }
    }
}

@Composable
private fun ConditionFields(
    obj: JsonObject, pre: Boolean, depth: Int, remove: (() -> Unit)?, change: (JsonObject) -> Unit,
) {
    val type = obj.string("type")
    val options = mapOf("any" to "无限制") + groups + (if (pre) preTypes else postTypes) + ("regex" to "正则匹配")
    val children = (obj["conditions"] as? JsonArray).orEmpty()
    val leaf = if (pre) "with_size" else "equal"
    fun put(key: String, item: JsonElement) = change(obj.updated(key, item))
    fun replace(items: List<JsonElement>) = put("conditions", JsonArray(items))
    var menu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().animateContentSize(MaterialTheme.motionScheme.fastSpatialSpec()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                FilledTonalButton({ menu = true }) {
                    Text(options[type] ?: type)
                    Icon(Icons.Outlined.ArrowDropDown, null)
                }
                DropdownMenu(menu, { menu = false }) {
                    options.forEach { (mode, label) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = {
                            menu = false
                            if (mode != type) change(
                                when {
                                    mode in groups && type in groups -> obj.updated("type", JsonPrimitive(mode))
                                    mode in groups -> condition(mode).updated(
                                        "conditions", JsonArray(
                                            listOf(
                                                if (type == "any") condition(leaf) else obj, condition(leaf),
                                            )
                                        )
                                    )

                                    mode == "at" && type != "any" -> condition(mode).updated("condition", obj)
                                    else -> condition(mode)
                                }
                            )
                        })
                    }
                }
            }
            if (remove != null) IconButton(remove) { Icon(Icons.Outlined.Close, "移除条件") }
        }
        when (type) {
            in groups -> {
                children.forEachIndexed { i, child ->
                    Surface(
                        modifier = Modifier.padding(start = if (depth < 3) 8.dp else 0.dp),
                        shape = MaterialTheme.shapes.medium,
                        color = if (depth % 2 == 0) colors.surfaceContainerHigh else colors.surfaceContainerLow,
                    ) {
                        Column(Modifier.padding(horizontal = if (depth < 3) 10.dp else 2.dp, vertical = 8.dp)) {
                            ConditionFields(
                                child as? JsonObject ?: condition("any"), pre, depth + 1,
                                { replace(children.toMutableList().apply { removeAt(i) }) }) {
                                replace(children.toMutableList().apply { set(i, it) })
                            }
                        }
                    }
                }
                TextButton({ replace(children + condition(leaf)) }) {
                    Icon(Icons.Outlined.Add, null)
                    Text("添加子条件")
                }
            }

            "at" -> {
                NumberField("参数位置 · 从 1 开始，-1 为末尾", obj["position"], Modifier.fillMaxWidth()) {
                    put("position", it)
                }
                ConditionFields(obj["condition"] as? JsonObject ?: condition(leaf), false, depth + 1, null) {
                    put("condition", it)
                }
            }

            "with_size" -> {
                NumberField("参数数量", obj["size"], Modifier.fillMaxWidth()) { put("size", it) }
                TextSwitch(obj.string("strict") == "true", { put("strict", JsonPrimitive(it)) }, "要求数量完全相等")
            }

            "with_size_in" -> {
                val range = obj["range"] as? JsonArray
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("最少", "最多").forEachIndexed { i, label ->
                        NumberField(label, range?.getOrNull(i), Modifier.weight(1f)) { number ->
                            put(
                                "range",
                                JsonArray(List(2) { if (it == i) number else range?.getOrNull(it) ?: JsonPrimitive(1) })
                            )
                        }
                    }
                }
            }

            "regex", "equal", "contain" -> {
                val key = if (type == "regex") "regex" else "content"
                OutlinedTextField(
                    obj.string(key), { put(key, JsonPrimitive(it)) }, Modifier.fillMaxWidth(),
                    label = { Text(if (key == "regex") "正则表达式" else "内容") }, maxLines = 6
                )
            }
        }
    }
}
