package com.phonepilot.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.phonepilot.android.tools.Tool
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Composable
fun ToolManagementScreen(vm: MainViewModel, onBack: () -> Unit) {
    val settings by vm.settings.collectAsState()
    val tools = remember { vm.builtinTools().sortedBy { it.name } }
    var expanded by remember { mutableStateOf<Set<String>>(emptySet()) }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            PilotTopBar("工具管理", onBack)
            Text(
                "停用的内置工具不会出现在 Agent 的工具列表；修改在下一次模型请求生效（运行中的任务也会刷新）。点“说明”查看用途与参数。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp
                ),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(tools, key = { it.name }) { tool ->
                    ToolToggleRow(
                        tool = tool,
                        enabled = tool.name !in settings.disabledTools,
                        expanded = tool.name in expanded,
                        onToggle = { checked -> vm.setToolEnabled(tool.name, checked) },
                        onToggleHelp = {
                            expanded = if (tool.name in expanded) expanded - tool.name else expanded + tool.name
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolToggleRow(
    tool: Tool,
    enabled: Boolean,
    expanded: Boolean,
    onToggle: (Boolean) -> Unit,
    onToggleHelp: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(tool.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        tool.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (expanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(10.dp))
                TextButton(onClick = onToggleHelp) { Text(if (expanded) "收起" else "说明") }
                Switch(checked = enabled, onCheckedChange = onToggle)
            }
            if (expanded) {
                Spacer(Modifier.height(6.dp))
                val params = parameterSummary(tool.parameters)
                if (params.isNotBlank()) {
                    Text(
                        params,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

private fun parameterSummary(parameters: JsonObject): String {
    val properties = parameters["properties"] as? JsonObject ?: return ""
    val required = parameters["required"]?.jsonArray
        ?.mapNotNull { it.jsonPrimitive.content }
        ?.toSet()
        ?: emptySet()
    return properties.entries.joinToString("\n") { (name, raw) ->
        val obj = raw as? JsonObject
        val type = obj?.get("type")?.jsonPrimitive?.content ?: ""
        val desc = obj?.get("description")?.jsonPrimitive?.content ?: ""
        val mark = if (name in required) "（必填）" else ""
        "- $name（$type）$mark${if (desc.isNotBlank()) "：$desc" else ""}"
    }
}
