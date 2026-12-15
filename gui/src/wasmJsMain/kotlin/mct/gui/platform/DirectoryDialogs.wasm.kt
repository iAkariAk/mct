@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package mct.gui.platform

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import mct.gui.service.DirectoryEntry
import mct.gui.service.web.WorkspaceState
import mct.gui.service.web.accessWorkspace
import mct.gui.service.web.switchWorkspace

@Composable
internal fun WorkspaceButton(directory: String, enabled: Boolean) {
    var confirm by remember { mutableStateOf(false) }
    TextButton(enabled = enabled, onClick = { confirm = true }) { Text("工作目录") }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("切换工作目录") },
        text = { Text("当前目录为 $directory。切换将刷新页面，未保存的编辑会丢失。") },
        confirmButton = { TextButton(enabled = enabled, onClick = { switchWorkspace() }) { Text("切换目录") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
    )
}

internal suspend fun directoryRows(path: String): List<DirectoryEntry> =
    mct.gui.service.web.browseDirectory(path).also { WasmFiles.record(path, it) }

@Composable
internal fun WorkspaceGate(content: @Composable (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<WorkspaceState?>(null) }
    suspend fun connect(action: String) {
        state = null
        state = accessWorkspace(action)
    }
    val current = state
    val message = current?.message.orEmpty()
    fun request(action: String) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { connect(action) }
    }
    LaunchedEffect(Unit) { connect("restore") }
    if (current is WorkspaceState.Ready) {
        content(current.name)
        if (message.isNotEmpty()) AlertDialog(
            onDismissRequest = { state = current.copy(message = "") }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { state = current.copy(message = "") }) { Text("知道了") } },
        )
        return
    }
    Surface(Modifier.fillMaxSize()) {
        Box(contentAlignment = Alignment.Center) {
            Card(Modifier.padding(20.dp).widthIn(max = 460.dp)) {
                Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("MCT · 工作目录", style = MaterialTheme.typography.headlineSmall)
                    if (current == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text("正在连接工作目录…")
                    } else {
                        Text("请选择一个包含存档、项目和输出文件的文件夹。MCT 将在此目录内读写文件，下次打开时会尝试恢复授权。")
                        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
                        if (current is WorkspaceState.Prompt) Button(onClick = { request("grant") }) { Text("重新授权 ${current.name}") }
                        FilledTonalButton(onClick = { request("choose") }) { Text("选择工作目录") }
                    }
                }
            }
        }
    }
}

@Composable
actual fun rememberDirectoryPathPicker(onPath: (String) -> Unit): PathPickerLauncher =
    rememberBrowserPicker(PickMode.Directory, onPath = onPath)

internal enum class PickMode(val title: String) {
    Directory("选择目录"), Open("打开文件"), Save("保存位置")
}

@Composable
internal fun rememberBrowserPicker(
    mode: PickMode,
    filter: OpenFilter = OpenFilter.AnyFile,
    extension: String = "",
    initial: String = "",
    onPath: (String) -> Unit,
): PathPickerLauncher {
    var visible by remember { mutableStateOf(false) }
    if (visible) BrowserPicker(mode, filter, extension, initial, { visible = false }, onPath)
    return remember { PathPickerLauncher { visible = true } }
}

@Composable
private fun BrowserPicker(
    mode: PickMode,
    filter: OpenFilter,
    extension: String,
    initial: String,
    dismiss: () -> Unit,
    onPath: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf("/") }
    var rows by remember { mutableStateOf(emptyList<DirectoryEntry>()) }
    var busy by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    var name by remember { mutableStateOf(initial) }
    var search by remember { mutableStateOf("") }
    var overwrite by remember { mutableStateOf(false) }
    val atRoot = path == "/"
    val saving = mode == PickMode.Save
    fun select(value: String) {
        dismiss()
        onPath(value)
    }
    suspend fun load(target: String) {
        busy = true
        message = ""
        overwrite = false
        try {
            val result = directoryRows(target)
            path = target
            search = ""
            rows = result.sortedWith(
                compareBy<DirectoryEntry> { !it.isDirectory }.thenBy { it.name.lowercase() }
            )
        } catch (e: Exception) {
            message = e.message ?: "无法打开目录"
        } finally {
            busy = false
        }
    }
    fun navigate(target: String) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { load(target) }
    }
    LaunchedEffect(Unit) { load("/") }
    val visible = remember(rows, search, filter, mode) {
        rows.filter { row ->
            (mode != PickMode.Directory || row.isDirectory) &&
                row.name.contains(search, ignoreCase = true) && (row.isDirectory || filter.extensions.isEmpty() ||
                row.name.substringAfterLast('.', "").lowercase() in filter.extensions)
        }
    }
    val valid = name.isNotBlank() && name !in listOf(".", "..") && name.none { it == '/' || it == '\\' || it.isISOControl() }
    val output = if (extension.isBlank()) name else mct.gui.util.ensureExtension(name, extension)
    val conflict = rows.firstOrNull { it.name.equals(output, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(mode.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = !busy && !atRoot, onClick = {
                        navigate(path.substringBeforeLast('/').ifEmpty { "/" })
                    }) { Text("上一级") }
                    Text(path, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton(enabled = !busy, onClick = { navigate(path) }) { Text("刷新") }
                }
                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("筛选当前目录") })
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
                if (!busy && visible.isEmpty() && message.isEmpty()) Text(if (search.isBlank()) "目录为空" else "没有匹配的项目")
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp).weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(visible, key = { it.name }) { row ->
                        val file = !row.isDirectory
                        val target = mct.gui.util.joinPath(path, row.name)
                        val (icon, tint) = when (if (file) row.name.substringAfterLast('.', "").lowercase() else null) {
                            null -> Icons.Rounded.Folder to Color(0xFFE39B28)
                            "png", "jpg", "jpeg", "webp" -> Icons.Rounded.Image to Color(0xFF36A47F)
                            "json", "toml", "mcfunction" -> Icons.Rounded.Code to Color(0xFF547CD9)
                            "zip", "mctp" -> Icons.Rounded.Archive to Color(0xFFAD69CE)
                            else -> Icons.Rounded.Description to MaterialTheme.colorScheme.primary
                        }
                        Surface(
                            onClick = {
                                when {
                                    !file -> navigate(target)
                                    saving -> { name = row.name; overwrite = false }
                                    else -> select(target)
                                }
                            },
                            enabled = !busy,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        ) {
                            ListItem(
                                leadingContent = { Icon(icon, if (file) "文件" else "目录", tint = tint) },
                                trailingContent = if (file) null else ({ Icon(Icons.Rounded.ChevronRight, null) }),
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            ) { Text(row.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
                if (saving) {
                    OutlinedTextField(name, { name = it; overwrite = false }, Modifier.fillMaxWidth(),
                        label = { Text("文件名") }, singleLine = true, isError = !valid || conflict?.isDirectory == true)
                    if (overwrite) Text("文件 $output 已存在，执行任务时将覆盖。", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            when {
                mode == PickMode.Directory -> Button(enabled = !busy && message.isEmpty(), onClick = { select(path) }) { Text("选择当前目录") }
                saving -> Button(
                    enabled = !busy && message.isEmpty() && valid && conflict?.isDirectory != true,
                    onClick = {
                        if (conflict != null && !overwrite) overwrite = true
                        else select(mct.gui.util.joinPath(path, output))
                    },
                ) { Text(if (overwrite) "确认覆盖" else "选择位置") }
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
    )
}
