package mct.gui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import mct.gui.platform.OpenFilter
import mct.gui.platform.rememberOpenPathPicker
import mct.gui.services.resolveProjectPath
import mct.gui.state.ProjectPatternSlotEditor
import mct.gui.util.oneDecimal
import kotlin.math.round

@Composable
fun HoverHint(
    hint: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(hint) } },
        state = rememberTooltipState(),
        modifier = modifier,
        content = content,
    )
}

@Composable
fun ConfigGroup(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(title, icon)
                if (trailing != null) {
                    Spacer(Modifier.weight(1f))
                    trailing()
                }
            }
            content()
        }
    }
}

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
)

/** A `mct.toml` string field; [value] is a [State] so typing recomposes only this field. */
@Composable
fun ConfigTextField(
    label: String,
    hint: String,
    value: State<String>,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    monospace: Boolean = false,
    placeholder: String? = null,
) = ConfigTextFieldBody(
    label = label,
    hint = hint,
    value = value.value,
    onValueChange = onValueChange,
    modifier = modifier,
    singleLine = singleLine,
    minLines = minLines,
    monospace = monospace,
    placeholder = placeholder,
)

/** Separate from [ConfigTextField] because the two `State` types erase to the same JVM signature. */
@Composable
fun ConfigNullableTextField(
    label: String,
    hint: String,
    value: State<String?>,
    onValueChange: (String?) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    monospace: Boolean = false,
    placeholder: String? = null,
) = ConfigTextFieldBody(
    label = label,
    hint = hint,
    value = value.value.orEmpty(),
    onValueChange = { entered -> onValueChange(entered.ifBlank { null }) },
    modifier = modifier,
    singleLine = singleLine,
    minLines = minLines,
    monospace = monospace,
    placeholder = placeholder,
)

@Composable
private fun ConfigTextFieldBody(
    label: String,
    hint: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    minLines: Int = 1,
    monospace: Boolean = false,
    placeholder: String? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        supportingText = { Text(hint, style = MaterialTheme.typography.bodySmall) },
        singleLine = singleLine,
        minLines = minLines,
        textStyle = if (monospace) {
            MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
        } else {
            LocalTextStyle.current
        },
        colors = fieldColors(),
    )
}

/** A `mct.toml` integer field (not a slider: these values have no upper bound). */
@Composable
fun ConfigIntField(
    label: String,
    hint: String,
    value: State<Int>,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val current = value.value
    // Local text so half-typed numbers are not normalised back; re-sync only when the value changed elsewhere.
    var text by remember { mutableStateOf(current.toString()) }
    LaunchedEffect(current) {
        if (text.toIntOrNull() != current) text = current.toString()
    }
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            val digits = raw.filter(Char::isDigit).take(9)
            text = digits
            digits.toIntOrNull()?.let(onValueChange)
        },
        modifier = modifier
            .fillMaxWidth()
            // An emptied box stores nothing, so the stored number must reappear on blur rather than the field claiming a change.
            .onFocusChanged { focus ->
                if (!focus.isFocused && text.toIntOrNull() == null) text = current.toString()
            },
        label = { Text(label) },
        supportingText = { Text(hint, style = MaterialTheme.typography.bodySmall) },
        singleLine = true,
        colors = fieldColors(),
    )
}

/** Separate from [ConfigIntField] for the same JVM erasure reason; an emptied box stores `null`. */
@Composable
fun ConfigNullableIntField(
    label: String,
    hint: String,
    value: State<Int?>,
    onValueChange: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val current = value.value
    // Local text so half-typed numbers are not normalised back; re-sync only when the value changed elsewhere.
    var text by remember { mutableStateOf(current?.toString().orEmpty()) }
    LaunchedEffect(current) {
        if (text.toIntOrNull() != current) text = current?.toString().orEmpty()
    }
    OutlinedTextField(
        value = text,
        onValueChange = { raw ->
            val digits = raw.filter(Char::isDigit).take(9)
            text = digits
            onValueChange(digits.toIntOrNull())
        },
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        supportingText = { Text(hint, style = MaterialTheme.typography.bodySmall) },
        singleLine = true,
        colors = fieldColors(),
    )
}

@Composable
fun ConfigSwitchRow(
    label: String,
    hint: String,
    checked: State<Boolean>,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HoverHint(hint, Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 16.dp),
            )
        }
        Switch(checked = checked.value, onCheckedChange = onCheckedChange)
    }
}

/** A bounded number as a slider; `null` is a switch instead, since "no value" is not on the scale. */
@Composable
fun ConfigSliderField(
    label: String,
    hint: String,
    value: State<Double?>,
    onValueChange: (Double?) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..2f,
    steps: Int = 19,
) {
    val current = value.value
    val useDefault = remember { derivedStateOf { value.value == null } }
    val sliderState = rememberSliderState(
        value = (current ?: valueRange.start.toDouble()).toFloat().coerceIn(valueRange),
        steps = steps,
        trackRange = valueRange,
    )
    LaunchedEffect(current) {
        if (current != null) sliderState.value = current.toFloat().coerceIn(valueRange)
    }
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HoverHint(hint, Modifier.weight(1f)) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(end = 16.dp),
                )
            }
            Text(
                current?.let { oneDecimal(it) } ?: "默认",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (current != null) {
            Slider(
                state = sliderState,
                onValueChange = { value ->
                    sliderState.value = value
                    onValueChange((round(value * 10f) / 10f).toDouble())
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (useDefault.value) "使用模型默认值" else "自定义",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = useDefault.value,
                onCheckedChange = { useModelDefault ->
                    onValueChange(
                        if (useModelDefault) null
                        else ((valueRange.start + valueRange.endInclusive) / 2f).toDouble()
                    )
                },
            )
        }
    }
}

@Composable
fun <T> ConfigButtonGroupRow(
    label: String,
    hint: String,
    entries: List<T>,
    selected: State<T>,
    entryLabel: (T) -> String,
    onSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HoverHint(hint) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
        }
        EnumButtonGroup(
            entries = entries,
            selected = selected.value,
            label = entryLabel,
            onSelected = onSelected,
        )
    }
}

// `/` separators because ktoml does not escape a backslash before `u`/`U`; picked files stay absolute since they may lie outside the project.
@Composable
fun ConfigPatternSlotField(
    slot: ProjectPatternSlotEditor,
    projectDirectory: String,
    modifier: Modifier = Modifier,
) {
    val paths = slot.paths.value
    val type = mct.gui.model.MCTPatternSlot.valueOf(slot.slot.name)
    val picker = rememberOpenPathPicker(OpenFilter.Json) { path ->
        slot.addPath(path.replace('\\', '/'))
    }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HoverHint("patterns.${slot.slot.key} — ${slot.slot.hint}", Modifier.weight(1f)) {
                Text(
                    slot.slot.label,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(end = 12.dp),
                )
            }
            if (slot.slot.supportsBuiltin) {
                HoverHint("patterns.${slot.slot.key}.has_builtin — 与该类的内置规则合并；关闭后只使用上面列出的文件") {
                    Text(
                        "内置",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
                Switch(checked = slot.hasBuiltin.value, onCheckedChange = slot::setHasBuiltin)
            }
            PatternEditButton(type, "", create = true) { slot.addPath(it.replace('\\', '/')) }
        }
        if (paths.isEmpty()) {
            Text(
                if (slot.slot.supportsBuiltin && slot.hasBuiltin.value) "仅使用内置规则" else "未添加规则文件",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            paths.forEach { path ->
                key(path) {
                    val missing = rememberMissingPath(resolveProjectPath(projectDirectory, path), mustExist = true)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    path,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (missing) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                                if (missing) {
                                    Text(
                                        "文件不存在",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                            val resolved = resolveProjectPath(projectDirectory, path)
                            PatternEditButton(type, resolved) { saved ->
                                if (saved != resolved) {
                                    slot.replacePaths(paths.map { if (it == path) saved.replace('\\', '/') else it }
                                        .distinct())
                                }
                            }
                            IconButton(onClick = { slot.removePath(path) }) {
                                Icon(
                                    Icons.Outlined.Close,
                                    contentDescription = "移除 $path",
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        TextButton(onClick = { picker.launch() }, shapes = ButtonDefaults.shapes()) {
            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("添加规则文件")
        }
    }
}
