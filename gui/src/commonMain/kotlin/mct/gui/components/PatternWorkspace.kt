package mct.gui.components

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mct.gui.service.PatternSlot
import mct.gui.service.tryDraft

private val modes = listOf("编辑", "预览", "JSON", "测试")

@Composable
internal fun PatternWorkspace(
    modifier: Modifier, drafts: List<RuleDraft>, selected: Int, tab: Int, slot: PatternSlot,
    onSelect: (Int) -> Unit, onTab: (Int) -> Unit, onMove: (Int) -> Unit, onCopy: () -> Unit,
    onDelete: () -> Unit, source: (Boolean) -> String, presets: List<*>,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val draft = drafts.getOrNull(selected)
    val scope = rememberCoroutineScope()
    val (inputLabel, example) = when (slot) {
        PatternSlot.Command, PatternSlot.CommandRegex -> "命令 · 每行一条" to "say Hello world"
        PatternSlot.CommandComponent -> "组件名，可用空格追加数据路径" to "minecraft:custom_name"
        PatternSlot.Cext -> "文件相对路径" to "level.dat"
        else -> "数据路径" to ">#Name"
    }
    var input by remember { mutableStateOf(example) }
    var single by remember { mutableStateOf(false) }
    val onlyCurrent = single && draft != null
    var result by remember(
        input,
        tab,
        drafts.map { it.source },
        presets,
        onlyCurrent,
        if (onlyCurrent) draft?.id else null
    ) { mutableStateOf<Result<List<String>>?>(null) }
    var running by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wide = maxWidth >= 720.dp && draft != null
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (wide) {
                val state = rememberLazyListState()
                var query by remember(drafts.size) { mutableStateOf("") }
                val rows = drafts.toList()
                val visible = rows.indices.filter { i ->
                    query.isBlank() || rows[i].source.contains(query.trim(), ignoreCase = true) ||
                            rows[i].preview.getOrNull()?.label?.contains(query.trim(), ignoreCase = true) == true
                }
                LaunchedEffect(selected, query, drafts.size) {
                    val index = visible.indexOf(selected)
                    if (index >= 0 && state.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                        state.animateScrollToItem(index)
                    }
                }
                Column(Modifier.width(228.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextField(
                        query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("搜索 ${drafts.size} 条规则") },
                        leadingIcon = { Icon(Icons.Outlined.Search, null) },
                        trailingIcon = if (query.isEmpty()) null else ({
                            IconButton({ query = "" }) { Icon(Icons.Outlined.Close, "清除搜索") }
                        }),
                        shape = MaterialTheme.shapes.extraLarge,
                        colors = TextFieldDefaults.colors(
                            focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                        ),
                    )
                    if (visible.isEmpty()) Text("无匹配规则", Modifier.padding(16.dp), color = colors.onSurfaceVariant)
                    LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        itemsIndexed(visible, key = { _, i -> rows[i].id }) { _, i ->
                            val node = rows[i].preview.getOrNull()
                            val active = i == selected
                            val color by animateColorAsState(
                                if (active) colors.secondaryContainer else colors.surfaceContainer,
                                motion.fastEffectsSpec()
                            )
                            Surface(
                                onClick = { onSelect(i) },
                                modifier = Modifier.animateItem().fillMaxWidth().semantics { this.selected = active },
                                color = color, shape = MaterialTheme.shapes.large,
                                contentColor = if (active) colors.onSecondaryContainer else colors.onSurface,
                            ) {
                                Row(
                                    Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Surface(
                                        shape = MaterialTheme.shapes.extraLarge,
                                        color = when {
                                            node == null -> colors.errorContainer
                                            active -> colors.secondary
                                            else -> colors.surfaceContainerHighest
                                        },
                                    ) {
                                        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                                            if (node == null) Icon(Icons.Outlined.ErrorOutline, "规则无效")
                                            else Text("${i + 1}", style = MaterialTheme.typography.labelLarge)
                                        }
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            node?.label ?: "检查规则", maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        if (node != null && node.value.isNotBlank()) Text(
                                            node.value, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                    if (active) Icon(Icons.Outlined.Check, "已选中", Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
            Surface(
                Modifier.weight(1f).fillMaxHeight(),
                shape = MaterialTheme.shapes.extraLarge,
                color = colors.surface
            ) {
                Column {
                    if (draft != null) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!wide) IconButton({ onSelect(selected - 1) }, enabled = selected > 0) {
                                Icon(Icons.Outlined.KeyboardArrowLeft, "上一条")
                            }
                            if (wide) {
                                Text(
                                    "规则 #${selected + 1}  ·  ${draft.preview.getOrNull()?.label ?: "待修正"}",
                                    Modifier.weight(1f).padding(start = 12.dp), maxLines = 1,
                                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium
                                )
                                IconButton({ onMove(selected - 1) }, enabled = selected > 0) {
                                    Icon(Icons.Outlined.ArrowUpward, "上移")
                                }
                                IconButton({ onMove(selected + 1) }, enabled = selected < drafts.lastIndex) {
                                    Icon(Icons.Outlined.ArrowDownward, "下移")
                                }
                                IconButton(onCopy, enabled = draft.value.isSuccess) {
                                    Icon(Icons.Outlined.ContentCopy, "复制为新规则")
                                }
                                IconButton(onDelete) { Icon(Icons.Outlined.Delete, "删除规则", tint = colors.error) }
                            } else {
                                var jump by remember { mutableStateOf(false) }
                                Box(Modifier.weight(1f)) {
                                    TextButton({ jump = true }) {
                                        Text(
                                            "#${selected + 1}  ${draft.preview.getOrNull()?.label ?: "待修正"}",
                                            Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                        Icon(Icons.Outlined.ArrowDropDown, "跳转规则")
                                    }
                                    DropdownMenu(jump, { jump = false }) {
                                        drafts.forEachIndexed { i, item ->
                                            DropdownMenuItem(
                                                { Text("#${i + 1}  ${item.preview.getOrNull()?.label ?: "待修正"}") },
                                                { jump = false; onSelect(i) })
                                        }
                                    }
                                }
                            }
                            if (!wide) IconButton({ onSelect(selected + 1) }, enabled = selected < drafts.lastIndex) {
                                Icon(Icons.Outlined.KeyboardArrowRight, "下一条")
                            }
                            var menu by remember { mutableStateOf(false) }
                            if (!wide) Box {
                                IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "规则操作") }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem(
                                        { Text("复制为新规则") },
                                        { menu = false; onCopy() },
                                        enabled = draft.value.isSuccess
                                    )
                                    DropdownMenuItem(
                                        { Text("上移") },
                                        { menu = false; onMove(selected - 1) },
                                        enabled = selected > 0
                                    )
                                    DropdownMenuItem(
                                        { Text("下移") },
                                        { menu = false; onMove(selected + 1) },
                                        enabled = selected < drafts.lastIndex
                                    )
                                    DropdownMenuItem(
                                        { Text("删除规则", color = colors.error) },
                                        { menu = false; onDelete() })
                                }
                            }
                        }
                    }
                    val page = if (draft == null) 3 else tab
                    if (draft != null) {
                        PrimaryTabRow(selectedTabIndex = page) {
                            modes.forEachIndexed { i, title ->
                                Tab(page == i, { onTab(i) }, text = { Text(title, maxLines = 1) })
                            }
                        }
                    }
                    AnimatedContent(page, Modifier.weight(1f), transitionSpec = {
                        (fadeIn(motion.fastEffectsSpec()) + slideInVertically { it / 24 })
                            .togetherWith(fadeOut(motion.fastEffectsSpec()))
                    }) { mode ->
                        key(if (mode == 3) null else draft?.id) {
                            Column(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                if (mode == 3) {
                                    if (draft != null) Choices(
                                        if (onlyCurrent) "one" else "all",
                                        listOf("one" to "仅规则 #${selected + 1}", "all" to "整个文件")
                                    ) { single = it == "one" }
                                    Text(
                                        "使用未保存的草稿试跑，不写入文件", style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant
                                    )
                                    OutlinedTextField(
                                        input, { input = it }, Modifier.fillMaxWidth(), enabled = !running,
                                        minLines = 3, maxLines = 10, label = { Text(inputLabel) },
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
                                    )
                                    Button(enabled = !running && input.isNotBlank(), onClick = {
                                        running = true
                                        result = null
                                        scope.launch {
                                            try {
                                                result = runCatching {
                                                    val json = source(onlyCurrent)
                                                    val sample = input
                                                    withContext(Dispatchers.Default) { slot.tryDraft(json, sample) }
                                                }
                                            } finally {
                                                running = false
                                            }
                                        }
                                    }) {
                                        Icon(Icons.Outlined.PlayArrow, null)
                                        Spacer(Modifier.width(8.dp))
                                        Text(if (running) "测试中…" else "运行测试")
                                    }
                                    result?.let { outcome ->
                                        outcome.exceptionOrNull()
                                            ?.let { Text(it.message ?: "测试失败", color = colors.error) }
                                        outcome.getOrNull()?.let { hits ->
                                            Text(
                                                if (hits.isEmpty()) "未命中" else "命中 ${hits.size} 项",
                                                color = colors.primary
                                            )
                                            hits.forEach { hit ->
                                                Surface(
                                                    Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
                                                    color = colors.tertiaryContainer
                                                ) {
                                                    SelectionContainer {
                                                        Text(
                                                            hit,
                                                            Modifier.padding(12.dp),
                                                            fontFamily = FontFamily.Monospace
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } else if (draft != null) {
                                    val obj = draft.value.getOrNull()
                                    when {
                                        mode == 2 || obj == null -> OutlinedTextField(
                                            draft.source, { draft.source = it }, Modifier.fillMaxWidth(),
                                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                            minLines = 10, label = { Text("规则 JSON") },
                                        )

                                        mode == 1 -> draft.preview.getOrNull()
                                            ?.let { PatternVisualization(it, selected + 1) }

                                        else -> RuleForm(slot, obj) { draft.source = patternJson.encodeToString(it) }
                                    }
                                    draft.preview.exceptionOrNull()
                                        ?.let { Text(it.message ?: "检查规则", color = colors.error) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
