package mct.gui.pages

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import mct.gui.service.PatternNode
import mct.gui.service.PatternNode.Layout

@Composable
internal fun PatternPreview(sections: List<PatternNode>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("生效规则", style = MaterialTheme.typography.titleMedium)
        sections.forEach { Disclosure(it) }
    }
}

@Composable
private fun Disclosure(node: PatternNode) {
    var open by remember(node) { mutableStateOf(false) }
    val section = node.layout == Layout.Section
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = when {
            section && open -> colors.secondaryContainer
            section -> colors.surfaceContainerHigh
            else -> colors.surface
        },
    ) {
        Column {
            val toggle = if (node.children.isEmpty()) Modifier else Modifier
                .semantics { stateDescription = if (open) "已展开" else "已折叠" }
                .clickable { open = !open }
            Row(
                Modifier.fillMaxWidth().then(toggle).heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    node.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    fontFamily = if (section) null else FontFamily.Monospace,
                )
                Text(node.value, style = MaterialTheme.typography.labelMedium)
                if (node.children.isNotEmpty()) {
                    Icon(if (open) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowRight, null)
                }
            }
            if (open) {
                Column(
                    Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    node.children.forEachIndexed { index, child ->
                        when (child.layout) {
                            Layout.Command, Layout.Section -> Disclosure(child)
                            Layout.Flow -> CommandFlow(child)
                            else -> RuleCard(child, index + 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RuleCard(node: PatternNode, number: Int) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.medium, color = colors.surface) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Badge(containerColor = colors.primaryContainer) { Text("#$number") }
                Text(node.label, style = MaterialTheme.typography.labelLarge, color = colors.primary)
            }
            CodeValue(node.value)
            if (node.layout == Layout.Regex && node.children.isEmpty()) {
                Text("未配置捕获组", style = MaterialTheme.typography.bodySmall)
            }
            node.children.forEach { child ->
                when (child.layout) {
                    Layout.Section -> Disclosure(child)
                    Layout.Group -> Card(
                        colors = CardDefaults.cardColors(containerColor = colors.tertiaryContainer),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(child.label, style = MaterialTheme.typography.labelLarge)
                            Text(child.value, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    else -> Branch(child, last = true)
                }
            }
        }
    }
}

@Composable
private fun CommandFlow(rule: PatternNode) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Text(rule.label, style = MaterialTheme.typography.labelLarge, color = colors.primary)
        rule.children.forEachIndexed { index, stage ->
            Row(Modifier.fillMaxWidth().drawBehind {
                val x = 12.dp.toPx()
                if (index < rule.children.lastIndex) {
                    drawLine(colors.primary, Offset(x, x), Offset(x, size.height + x), 2.dp.toPx())
                }
            }.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = MaterialTheme.shapes.extraLarge, color = colors.primary) {
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                        Text("${index + 1}", style = MaterialTheme.typography.labelMedium)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(stage.label, Modifier.heightIn(min = 24.dp), style = MaterialTheme.typography.titleSmall)
                    CodeValue(stage.value)
                    stage.children.forEachIndexed { i, child -> Branch(child, i == stage.children.lastIndex) }
                }
            }
        }
    }
}

@Composable
private fun Branch(node: PatternNode, last: Boolean) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().drawBehind {
        val x = 6.dp.toPx()
        val y = 16.dp.toPx()
        val stroke = 1.5.dp.toPx()
        drawLine(colors.outline, Offset(x, 0f), Offset(x, if (last) y else size.height), stroke)
        drawLine(colors.outline, Offset(x, y), Offset(18.dp.toPx(), y), stroke)
    }.padding(start = 18.dp, top = 3.dp, bottom = 3.dp)) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = if (node.children.isEmpty()) colors.surfaceContainerHigh else colors.tertiaryContainer,
        ) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 5.dp)) {
                Text(node.label, style = MaterialTheme.typography.labelLarge)
                CodeValue(node.value)
            }
        }
        node.children.forEachIndexed { index, child -> Branch(child, index == node.children.lastIndex) }
    }
}

@Composable
private fun CodeValue(value: String) {
    if (value.isNotEmpty()) SelectionContainer {
        Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
    }
}
