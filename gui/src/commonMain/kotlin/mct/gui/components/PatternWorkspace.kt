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
import androidx.compose.material.icons.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    onDelete: () -> Unit, source: () -> String,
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
    var result by remember(input, tab, drafts.size) { mutableStateOf<Result<List<String>>?>(null) }
    var running by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wide = maxWidth >= 720.dp && draft != null
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            if (wide) {
                val state = rememberLazyListState()
                LaunchedEffect(selected, drafts.size) { state.animateScrollToItem(selected) }
                Column(Modifier.width(220.dp)) {
                    Text(
                        "文件规则  ·  ${drafts.size}",
                        Modifier.padding(12.dp),
                        style = MaterialTheme.typography.labelLarge
                    )
                    LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        itemsIndexed(drafts, key = { _, it -> it.id }) { i, row ->
                            val node = row.preview.getOrNull()
                            val active = i == selected
                            val color by animateColorAsState(
                                if (active) colors.secondaryContainer else colors.surfaceContainerLow,
                                motion.fastEffectsSpec()
                            )
                            Surface(
                                onClick = { onSelect(i) }, modifier = Modifier.animateItem().fillMaxWidth(),
                                color = color, shape = MaterialTheme.shapes.large
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        "#${i + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.primary
                                    )
                                    Text(
                                        node?.label ?: "检查规则",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (node == null) colors.error else LocalContentColor.current
                                    )
                                    if (node != null && node.value.isNotBlank()) Text(
                                        node.value, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodySmall
                                    )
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
                            Text(
                                "${selected + 1} / ${drafts.size}", Modifier.weight(1f).padding(start = 4.dp),
                                style = MaterialTheme.typography.labelLarge
                            )
                            if (!wide) IconButton({ onSelect(selected + 1) }, enabled = selected < drafts.lastIndex) {
                                Icon(Icons.Outlined.KeyboardArrowRight, "下一条")
                            }
                            var menu by remember { mutableStateOf(false) }
                            Box {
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
                                    Text("测试当前文件 · 含未保存的修改", style = MaterialTheme.typography.titleMedium)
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
                                                    val json = source()
                                                    val sample = input
                                                    withContext(Dispatchers.Default) { slot.tryDraft(json, sample) }
                                                }
                                            } finally {
                                                running = false
                                            }
                                        }
                                    }) {
                                        Icon(Icons.Outlined.PlayArrow, null)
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
                                            SelectionContainer {
                                                Text(hits.joinToString("\n\n"), fontFamily = FontFamily.Monospace)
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
