package mct.gui.components

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import mct.extra.ai.translator.MapInfo
import mct.gui.platform.ioDispatcher
import mct.gui.util.pathExists
import kotlin.time.Duration.Companion.milliseconds

private enum class ActionButtonVisualState {
    Idle,
    Running,
    Cancellable,
}

@Composable
fun SectionTitle(text: String, icon: ImageVector? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (icon != null) {
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                tonalElevation = 1.dp,
                modifier = Modifier.size(28.dp)
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        icon,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }
        }
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

/** [mustExist] flags a missing path under the field instead of letting the run fail later. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PathRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    mustExist: Boolean = true,
    onBrowse: (() -> Unit)? = null,
) {
    val missing = rememberMissingPath(value, mustExist)
    val supporting: (@Composable () -> Unit)? = if (missing) {
        { Text("路径不存在") }
    } else {
        null
    }
    Column {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.weight(1f),
                singleLine = true,
                isError = missing,
                placeholder = { Text(placeholder) },
                supportingText = supporting,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                )
            )
            if (onBrowse != null) {
                FilledTonalButton(
                    onClick = onBrowse,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("浏览")
                }
            }
        }
    }
}

private const val PATH_CHECK_DEBOUNCE_MILLIS = 250L

/** Debounced off-UI-thread existence check so typing does not flash the warning per keystroke. */
@Composable
internal fun rememberMissingPath(value: String, mustExist: Boolean): Boolean {
    var missing by remember { mutableStateOf(false) }
    LaunchedEffect(value, mustExist) {
        missing = false
        if (!mustExist || value.isBlank()) return@LaunchedEffect
        delay(PATH_CHECK_DEBOUNCE_MILLIS.milliseconds)
        missing = withContext(ioDispatcher) { !pathExists(value) }
    }
    return missing
}

@Composable
fun PanelSection(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SectionTitle(title, icon)
            content()
        }
    }
}

/** Equal-width single-select group over `ButtonGroup` `customItem`s: the expressive connected group morphs its shapes, which segmented buttons cannot. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun <T> EnumButtonGroup(
    entries: List<T>,
    selected: T,
    label: (T) -> String,
    onSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    ButtonGroup(
        // Without the overflow indicator, entries that cannot fit would silently disappear into the menu.
        overflowIndicator = { menuState -> ButtonGroupDefaults.OverflowIndicator(menuState = menuState) },
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        val scope = this
        val single = entries.size == 1
        entries.forEachIndexed { index, entry ->
            customItem(
                buttonGroupContent = {
                    val interactionSource = remember { MutableInteractionSource() }
                    // A lone entry has no neighbours, so it keeps the regular shape.
                    val shapes = when {
                        single -> ToggleButtonDefaults.shapesFor(ButtonDefaults.MinHeight)
                        index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        index == entries.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    }
                    ToggleButton(
                        checked = selected == entry,
                        onCheckedChange = { checked -> if (checked) onSelected(entry) },
                        shapes = shapes,
                        interactionSource = interactionSource,
                        modifier = with(scope) {
                            Modifier.animateWidth(interactionSource).weight(1f)
                        },
                    ) {
                        Text(label(entry), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                menuContent = { menuState ->
                    DropdownMenuItem(
                        text = { Text(label(entry)) },
                        onClick = {
                            onSelected(entry)
                            menuState.dismiss()
                        },
                    )
                },
            )
        }
    }
}

/** Smallest weight a collapsing entry keeps, so [androidx.compose.foundation.layout.RowScope.weight] stays valid. */
private const val MinWeight = 0.001f

/** Below this width eight labelled actions no longer fit; the group turns into one menu instead of clipping every label. */
private val CompactActionBarWidth = 700.dp

/** Action group that morphs into one cancel button while an action runs, and becomes a menu when the row cannot hold every label. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun <T> CollapsibleActionButtonGroup(
    entries: List<T>,
    label: (T) -> String,
    icon: (T) -> ImageVector,
    cancelLabel: (T) -> String,
    enabled: Boolean,
    running: T?,
    onAction: (T) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        when {
            running != null && maxWidth < CompactActionBarWidth -> CompactCancelButton(
                label = cancelLabel(running),
                onCancel = onCancel,
            )

            running == null && maxWidth < CompactActionBarWidth -> CompactActionMenu(
                entries = entries,
                label = label,
                icon = icon,
                enabled = enabled,
                onAction = onAction,
            )

            else -> ConnectedActionButtonGroup(
                entries = entries,
                label = label,
                icon = icon,
                cancelLabel = cancelLabel,
                enabled = enabled,
                running = running,
                onAction = onAction,
                onCancel = onCancel,
            )
        }
    }
}

@Composable
private fun <T> CompactActionMenu(
    entries: List<T>,
    label: (T) -> String,
    icon: (T) -> ImageVector,
    enabled: Boolean,
    onAction: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    // Another operation can start outside the menu, which would leave a disabled trigger over live items.
    LaunchedEffect(enabled) {
        if (!enabled) expanded = false
    }
    Box(Modifier.fillMaxWidth()) {
        Button(
            onClick = { expanded = true },
            enabled = enabled,
            shapes = ButtonDefaults.shapes(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("项目操作", maxLines = 1)
            Spacer(Modifier.weight(1f))
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            entries.forEach { entry ->
                DropdownMenuItem(
                    text = { Text(label(entry)) },
                    leadingIcon = { Icon(icon(entry), contentDescription = null) },
                    onClick = {
                        expanded = false
                        onAction(entry)
                    },
                )
            }
        }
    }
}

@Composable
private fun CompactCancelButton(label: String, onCancel: () -> Unit) {
    Button(
        onClick = onCancel,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        ),
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The connected group, only used when the labels fit: its weighted children cannot overflow into the menu. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun <T> ConnectedActionButtonGroup(
    entries: List<T>,
    label: (T) -> String,
    icon: (T) -> ImageVector,
    cancelLabel: (T) -> String,
    enabled: Boolean,
    running: T?,
    onAction: (T) -> Unit,
    onCancel: () -> Unit,
) {
    val motionScheme = MaterialTheme.motionScheme
    // One progress for the whole group keeps every entry in step.
    val collapse by animateFloatAsState(
        targetValue = if (running != null) 1f else 0f,
        animationSpec = motionScheme.defaultSpatialSpec(),
        label = "action-collapse",
    )
    // Fast curve: contents fade before the buttons are narrow enough to clip them.
    val contentAlpha by animateFloatAsState(
        targetValue = if (running != null) 0f else 1f,
        animationSpec = motionScheme.fastEffectsSpec(),
        label = "action-collapse-content",
    )

    ButtonGroup(
        overflowIndicator = { menuState -> ButtonGroupDefaults.OverflowIndicator(menuState = menuState) },
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        val scope = this
        val single = entries.size == 1
        entries.forEachIndexed { index, entry ->
            val isRunning = running == entry
            val collapsed = running != null && !isRunning
            customItem(
                buttonGroupContent = {
                    val shapes = when {
                        // Collapsed, the survivor is a lone button.
                        collapse > 0.5f && isRunning -> ButtonDefaults.shapes()
                        single -> ButtonDefaults.shapes()
                        index == 0 -> ButtonShapes(
                            shape = ButtonGroupDefaults.connectedLeadingButtonShape,
                            pressedShape = ButtonGroupDefaults.connectedLeadingButtonPressShape,
                        )

                        index == entries.lastIndex -> ButtonShapes(
                            shape = ButtonGroupDefaults.connectedTrailingButtonShape,
                            pressedShape = ButtonGroupDefaults.connectedTrailingButtonPressShape,
                        )

                        else -> ButtonShapes(
                            shape = ShapeDefaults.Small,
                            pressedShape = ButtonGroupDefaults.connectedMiddleButtonPressShape,
                        )
                    }
                    // The running entry takes the weight others give up, keeping the row's width;
                    // a collapsed sliver stays above zero because `Modifier.weight` rejects zero.
                    val weight = when {
                        collapsed -> (1f - collapse).coerceAtLeast(MinWeight)
                        isRunning -> 1f + (entries.size - 1) * collapse
                        else -> 1f
                    }
                    Button(
                        // A collapsed sliver must not fire its action if a click still lands on it.
                        onClick = {
                            when {
                                running == null -> onAction(entry)
                                isRunning -> onCancel()
                                else -> Unit
                            }
                        },
                        enabled = isRunning || running == null && enabled,
                        shapes = shapes,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        colors = if (isRunning) {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError,
                            )
                        } else {
                            ButtonDefaults.buttonColors()
                        },
                        modifier = with(scope) {
                            Modifier
                                .weight(weight)
                                .graphicsLayer { alpha = if (collapsed) 1f - collapse else 1f }
                        },
                    ) {
                        AnimatedContent(
                            targetState = isRunning,
                            transitionSpec = {
                                val enter = fadeIn(animationSpec = motionScheme.defaultEffectsSpec()) +
                                        scaleIn(animationSpec = motionScheme.defaultSpatialSpec(), initialScale = 0.9f)
                                val exit = fadeOut(animationSpec = motionScheme.fastEffectsSpec()) +
                                        scaleOut(animationSpec = motionScheme.fastSpatialSpec(), targetScale = 0.9f)
                                enter togetherWith exit
                            },
                            contentAlignment = Alignment.Center,
                            label = "action-entry",
                        ) { canceling ->
                            Row(
                                modifier = Modifier.graphicsLayer {
                                    if (collapsed) alpha = contentAlpha
                                },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (canceling) {
                                    Icon(
                                        Icons.Outlined.Stop,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(cancelLabel(entry), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                } else {
                                    Icon(icon(entry), contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(label(entry), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                },
                menuContent = { menuState ->
                    DropdownMenuItem(
                        text = { Text(label(entry)) },
                        onClick = {
                            menuState.dismiss()
                            onAction(entry)
                        },
                    )
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ActionButton(
    label: String,
    running: Boolean,
    onClick: () -> Unit,
    enabled: Boolean,
    onCancel: (() -> Unit)? = null,
    cancelLabel: String = "取消",
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val hasCancel = onCancel != null
    val density = LocalDensity.current
    val motionScheme = MaterialTheme.motionScheme
    val visualState = when {
        running && hasCancel -> ActionButtonVisualState.Cancellable
        running -> ActionButtonVisualState.Running
        else -> ActionButtonVisualState.Idle
    }
    val buttonEnabled = if (visualState == ActionButtonVisualState.Cancellable) {
        true
    } else {
        enabled && visualState == ActionButtonVisualState.Idle
    }

    val containerColor by animateColorAsState(
        targetValue = if (visualState == ActionButtonVisualState.Cancellable) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.primary
        },
        animationSpec = motionScheme.defaultEffectsSpec(),
        label = "cancelBtnContainerColor"
    )

    val contentColor by animateColorAsState(
        targetValue = if (visualState == ActionButtonVisualState.Cancellable) {
            MaterialTheme.colorScheme.onError
        } else {
            MaterialTheme.colorScheme.onPrimary
        },
        animationSpec = motionScheme.defaultEffectsSpec(),
        label = "cancelBtnContentColor"
    )

    // Hover is a bounded transition: an infinite cancel pulse would recompose the whole button for as long as a translation runs.
    val scale = animateFloatAsState(
        targetValue = when {
            !isHovered -> 1f
            visualState == ActionButtonVisualState.Cancellable -> 1.03f
            else -> 1.015f
        },
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "action-button-scale",
    )
    val elevation = animateFloatAsState(
        targetValue = when {
            !isHovered -> 0f
            visualState == ActionButtonVisualState.Cancellable -> 6f
            else -> 2f
        },
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "action-button-elevation",
    )

    val shapes = ButtonDefaults.shapes()

    Button(
        onClick = {
            if (visualState == ActionButtonVisualState.Cancellable) onCancel?.invoke()
            else onClick()
        },
        shapes = shapes,
        enabled = buttonEnabled,
        modifier = modifier
            .fillMaxWidth()
            // A minimum, not a fixed height: a wrapped label must grow rather than be clipped.
            .heightIn(min = 44.dp)
            .hoverable(interactionSource, enabled = buttonEnabled)
            .graphicsLayer {
                // Re-runs every frame of the hover animation: nothing allocatable here.
                scaleX = scale.value
                scaleY = scale.value
                shadowElevation = with(density) { elevation.value.dp.toPx() }
                this.shape = shapes.shape
                clip = true
            },
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
    ) {
        AnimatedContent(
            targetState = visualState,
            transitionSpec = {
                val enter = fadeIn(animationSpec = motionScheme.defaultEffectsSpec()) +
                        scaleIn(animationSpec = motionScheme.defaultSpatialSpec(), initialScale = 0.92f)
                val exit = fadeOut(animationSpec = motionScheme.fastEffectsSpec()) +
                        scaleOut(animationSpec = motionScheme.fastSpatialSpec(), targetScale = 0.92f)
                enter togetherWith exit
            },
            contentAlignment = Alignment.Center,
            label = "action-button-content",
        ) { state ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (state) {
                    ActionButtonVisualState.Cancellable -> {
                        Icon(
                            Icons.Outlined.Stop,
                            contentDescription = cancelLabel,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(cancelLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    ActionButtonVisualState.Running -> {
                        LoadingIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("运行中...", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    ActionButtonVisualState.Idle -> {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
fun TextSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp),
            maxLines = Int.MAX_VALUE,
            overflow = TextOverflow.Visible
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LiteratureStyleField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    title: String = "自定义翻译风格提示词",
    optimizing: Boolean = false,
    onOptimizeClick: (() -> Unit)? = null,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (onOptimizeClick != null) {
                FilledTonalButton(
                    onClick = onOptimizeClick,
                    enabled = !optimizing,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    if (optimizing) {
                        LoadingIndicator(
                            modifier = Modifier.size(16.dp),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    } else {
                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("AI 优化")
                    }
                }
            }
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp),
            minLines = 4,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
            )
        )
    }
}

@Composable
fun MapInfoFields(
    value: MapInfo,
    onValueChange: (MapInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Raw text is kept locally so a half-typed value (trailing ", ", a lone space) is not normalized away mid-typing; only the parsed form is emitted.
    var name by remember { mutableStateOf(value.name.orEmpty()) }
    var source by remember { mutableStateOf(value.source.orEmpty()) }
    var version by remember { mutableStateOf(value.version.orEmpty()) }
    var minecraftVersion by remember { mutableStateOf(value.minecraftVersion.orEmpty()) }
    var description by remember { mutableStateOf(value.description.orEmpty()) }
    var authors by remember { mutableStateOf(value.authors.joinToString(", ")) }

    LaunchedEffect(value.name) { value.name.orEmpty().let { if (it != name.trim()) name = it } }
    LaunchedEffect(value.source) { value.source.orEmpty().let { if (it != source.trim()) source = it } }
    LaunchedEffect(value.version) { value.version.orEmpty().let { if (it != version.trim()) version = it } }
    LaunchedEffect(value.minecraftVersion) {
        value.minecraftVersion.orEmpty().let { if (it != minecraftVersion.trim()) minecraftVersion = it }
    }
    LaunchedEffect(value.description) {
        value.description.orEmpty().let { if (it != description.trim()) description = it }
    }
    LaunchedEffect(value.authors) {
        val parsed = authors.split(',').map(String::trim).filter(String::isNotEmpty)
        if (parsed != value.authors) authors = value.authors.joinToString(", ")
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "地图信息（可选）",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            "提供给 AI 以帮助理解地图背景；作者名会被视为不翻译的人名。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ConfigTextField(
            value = name,
            onValueChange = {
                name = it
                onValueChange(value.copy(name = it.trim().ifBlank { null }))
            },
            label = { Text("地图名称") },
            placeholder = { Text("例如：Aetherial Ascent") },
        )
        ConfigTextField(
            value = source,
            onValueChange = {
                source = it
                onValueChange(value.copy(source = it.trim().ifBlank { null }))
            },
            label = { Text("地图来源") },
            placeholder = { Text("发布页或下载地址，例如 https://...") },
        )
        ConfigTextField(
            value = version,
            onValueChange = {
                version = it
                onValueChange(value.copy(version = it.trim().ifBlank { null }))
            },
            label = { Text("地图版本") },
            placeholder = { Text("地图自身的版本号") },
        )
        ConfigTextField(
            value = minecraftVersion,
            onValueChange = {
                minecraftVersion = it
                onValueChange(value.copy(minecraftVersion = it.trim().ifBlank { null }))
            },
            label = { Text("Minecraft 版本") },
            placeholder = { Text("例如：1.20.1") },
        )
        ConfigTextField(
            value = description,
            onValueChange = {
                description = it
                onValueChange(value.copy(description = it.trim().ifBlank { null }))
            },
            label = { Text("地图简介") },
            placeholder = { Text("简要描述剧情、背景或玩法") },
            singleLine = false,
        )
        ConfigTextField(
            value = authors,
            onValueChange = {
                authors = it
                onValueChange(
                    value.copy(
                        authors = it.split(',').map(String::trim).filter(String::isNotEmpty)
                    )
                )
            },
            label = { Text("地图作者") },
            placeholder = { Text("多个作者请用英文逗号分隔") },
        )
    }
}

@Composable
fun ExtraPromptsField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "额外提示词（可选）",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            "会追加到所有 AI 提示词末尾；内容不当可能破坏翻译结果或数据结构。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp),
            minLines = 4,
            placeholder = { Text("仅填写必须补充的翻译规则或上下文") },
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
            ),
        )
    }
}

@Composable
fun ConfigTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: @Composable () -> Unit,
    placeholder: @Composable (() -> Unit)? = null,
    singleLine: Boolean = true,
    modifier: Modifier = Modifier.fillMaxWidth(),
    visualTransformation: VisualTransformation = VisualTransformation.None,
    readOnly: Boolean = false,
    isError: Boolean = false,
    trailingIcon: @Composable (() -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        placeholder = placeholder,
        singleLine = singleLine,
        modifier = modifier,
        visualTransformation = visualTransformation,
        trailingIcon = trailingIcon,
        readOnly = readOnly,
        isError = isError,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
        )
    )
}
