package mct.gui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import mct.gui.model.MCTPatternSlot
import mct.gui.platform.rememberSavePathLauncher
import mct.gui.service.*
import mct.serializer.MCTJson

internal val LocalPatternBackend = staticCompositionLocalOf<GuiBackend<*>> { error("缺少规则文件服务") }
internal val patternJson = Json(MCTJson) { prettyPrint = true }

internal class RuleDraft(val id: Int, initial: JsonElement, val slot: PatternSlot) {
    var source by mutableStateOf(patternJson.encodeToString(initial))
    val value by derivedStateOf { runCatching { MCTJson.parseToJsonElement(source).jsonObject } }
    val preview by derivedStateOf { value.mapCatching { slot.previewRule(it) } }
}

@Composable
internal fun PatternEditButton(slot: MCTPatternSlot, path: String, create: Boolean = false, onSaved: (String) -> Unit) {
    var shown by remember { mutableStateOf(false) }
    FilledTonalIconButton(onClick = { shown = true }) {
        if (create) Icon(Icons.Outlined.Add, "新建${slot.label}文件")
        else Icon(Icons.Outlined.Edit, "编辑${slot.label}")
    }
    if (shown) PatternDialog(slot, path, { shown = false }, onSaved)
}

@Composable
private fun PatternDialog(type: MCTPatternSlot, path: String, dismiss: () -> Unit, onSaved: (String) -> Unit) {
    val backend = LocalPatternBackend.current
    val slot = PatternSlot.valueOf(type.name)
    val scope = rememberCoroutineScope()
    var selected by remember { mutableIntStateOf(0) }
    var tab by remember { mutableIntStateOf(0) }
    val drafts = remember { mutableStateListOf<RuleDraft>() }
    var removed by remember { mutableStateOf<Pair<Int, RuleDraft>?>(null) }
    var nextId by remember { mutableIntStateOf(0) }
    var document by remember { mutableStateOf(PatternDocument(slot, null)) }
    var presets by remember { mutableStateOf(document.presets) }
    var ready by remember { mutableStateOf(false) }
    var baseline by remember { mutableStateOf(emptyList<String>()) }
    var confirmClose by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(path) {
        try {
            document = PatternDocument(slot, if (path.isBlank()) null else backend.readBytes(path).decodeToString())
            presets = document.presets
            document.rules.forEach { drafts.add(RuleDraft(nextId++, it, slot)) }
            baseline = drafts.map { it.source }
            ready = true
        } catch (e: Exception) {
            error = "读取失败 · ${e.message}"
        }
    }
    fun source(single: Boolean = false): String {
        if (single) {
            val draft = drafts[selected]
            draft.preview.getOrThrow()
            return document.encode(listOf(draft.value.getOrThrow()), emptyList())
        }
        val rows = drafts.mapIndexed { i, draft ->
            draft.preview.getOrElse { kotlin.error("规则 ${i + 1} · ${it.message}") }
            draft.value.getOrThrow()
        }
        return document.encode(rows, presets)
    }

    fun save(target: String) {
        if (saving || !ready) return
        saving = true
        scope.launch {
            try {
                backend.writeBytes(target, source().encodeToByteArray())
                dismiss()
                onSaved(target)
            } catch (e: Exception) {
                error = "保存失败 · ${e.message}"
            } finally {
                saving = false
            }
        }
    }

    val saver = rememberSavePathLauncher { save(it) }
    fun add(template: JsonElement = slot.newRule()) {
        drafts.add(RuleDraft(nextId++, template, slot))
        selected = drafts.lastIndex
        tab = 0
        error = null
    }

    fun close() {
        if (saving) return
        if (drafts.map { it.source } != baseline || presets != document.presets) confirmClose = true
        else dismiss()
    }
    if (confirmClose) AlertDialog(
        onDismissRequest = { confirmClose = false },
        title = { Text("放弃未保存的修改？") },
        confirmButton = { TextButton(onClick = dismiss) { Text("放弃修改") } },
        dismissButton = { TextButton(onClick = { confirmClose = false }) { Text("继续编辑") } },
    )
    val empty = ready && drafts.isEmpty() && slot != PatternSlot.Cext
    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.padding(12.dp).widthIn(max = if (empty) 580.dp else 1060.dp).fillMaxWidth()
                .heightIn(max = if (empty) 400.dp else 820.dp).fillMaxHeight(.92f),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(type.label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    if (!empty) FilledTonalButton(enabled = ready && !saving, onClick = {
                        add()
                    }) {
                        Icon(Icons.Outlined.Add, null)
                        Spacer(Modifier.width(8.dp))
                        Text("添加规则")
                    }
                }
                Text(
                    path.ifBlank { "新建自定义规则文件" }, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (slot == PatternSlot.Cext && ready) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((name, label) in listOf("level_dat" to "世界数据", "player_dat" to "玩家数据")) {
                            val preset = buildJsonObject { put("type", name) }
                            val selected = presets.any { (it as? JsonObject)?.get("type") == preset["type"] }
                            FilterChip(selected, {
                                presets = if (selected) presets.filterNot {
                                    (it as? JsonObject)?.get("type") == preset["type"]
                                } else presets + preset
                            }, { Text(label) }, enabled = !saving)
                        }
                    }
                }
                if ((!ready && error == null) || saving) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (empty) {
                    Surface(
                        Modifier.weight(1f).fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.surfaceContainerLow
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                Icons.Outlined.AccountTree,
                                null,
                                Modifier.size(44.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                if (path.isBlank()) "创建第一条规则" else "当前文件包含 0 条规则",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                "这里只编辑自定义规则，内置规则由外层开关控制。",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Spacer(Modifier.height(16.dp))
                            Button({ add() }) { Text("使用示例开始") }
                        }
                    }
                } else if (ready) {
                    PatternWorkspace(
                        Modifier.weight(1f), drafts, selected, tab, slot,
                        onSelect = { selected = it }, onTab = { tab = it },
                        onMove = { target ->
                            drafts.add(target, drafts.removeAt(selected))
                            selected = target
                        },
                        onCopy = { add(drafts[selected].value.getOrThrow()) },
                        onDelete = {
                            removed = selected to drafts.removeAt(selected)
                            selected = selected.coerceAtMost(drafts.lastIndex).coerceAtLeast(0)
                        },
                        source = ::source, presets = presets,
                    )
                } else Spacer(Modifier.weight(1f))
                removed?.let { (index, draft) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("已删除规则 ${index + 1}", Modifier.weight(1f))
                        TextButton(onClick = {
                            selected = index.coerceAtMost(drafts.size)
                            drafts.add(selected, draft)
                            removed = null
                        }) { Text("撤销") }
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, maxLines = 3) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = ::close, enabled = !saving) { Text("取消") }
                    if (path.isNotBlank()) OutlinedButton(enabled = ready && !saving, onClick = {
                        saver.launch(slot.name)
                    }) { Text("另存为") }
                    Button(enabled = ready && !saving, onClick = {
                        if (path.isBlank()) saver.launch(slot.name) else save(path)
                    }) { Text("保存") }
                }
            }
        }
    }
}
