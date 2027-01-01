package com.phonepilot.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.phonepilot.android.R
import com.phonepilot.android.agent.AgentTask
import com.phonepilot.android.agent.PlanProposal
import com.phonepilot.android.agent.StepInfo
import com.phonepilot.android.util.Json as AppJson
import kotlinx.serialization.json.Json as KxJson
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class AgentSidePanelData(
    val status: String,
    val goal: String,
    val model: String,
    val permission: String,
    val planMode: Boolean,
    val automation: String,
    val shellBackend: String?,
    val maxSteps: Int,
    val queuedCount: Int,
    val tasks: List<AgentTask>,
    val steps: List<StepInfo>,
    val plan: PlanProposal?,
    val planPending: Boolean
)

private val sidePanelTabs = listOf("plan" to "计划", "trace" to "轨迹", "status" to "状态")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentSidePanel(
    data: AgentSidePanelData,
    selectedTab: String,
    onSelectTab: (String) -> Unit,
    onDismiss: () -> Unit,
    onOpenLogs: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.34f))
                .clickable(onClick = onDismiss)
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .fillMaxWidth(0.92f)
                    .widthIn(max = 420.dp)
                    .pointerInput(Unit) { detectTapGestures(onTap = {}) }
            ) {
                Column(Modifier.fillMaxSize().systemBarsPadding()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "任务面板",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "计划、轨迹与运行状态",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(
                                painterResource(R.drawable.ic_arrow_back),
                                contentDescription = "关闭任务面板",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        sidePanelTabs.forEach { (key, label) ->
                            FilterChip(
                                selected = selectedTab == key,
                                onClick = { onSelectTab(key) },
                                label = { Text(label) }
                            )
                        }
                    }
                    when (selectedTab) {
                        "plan" -> PlanSideTab(data.plan, data.planPending)
                        "trace" -> TraceSideTab(data.steps)
                        else -> StatusSideTab(data, onOpenLogs)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanSideTab(plan: PlanProposal?, pending: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (plan == null) {
            Text(
                "还没有计划。\n\n打开计划模式后，模型完成观察会用 submit_plan 提交一份完整计划；你也可以在审查卡上打开这里查看全文。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Surface(
                shape = RoundedCornerShape(50),
                color = if (pending) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Text(
                    if (pending) "待审查 · 等待你的批准" else "最近提交的计划",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (pending) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                plan.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            SelectionContainer {
                AssistantMarkdown(plan.content)
            }
        }
    }
}

@Composable
private fun TraceSideTab(steps: List<StepInfo>) {
    val shown = steps.takeLast(60)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            if (steps.isEmpty()) "还没有工具调用" else "${steps.size} 个工具步骤 · 点卡片展开参数与结果",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (steps.size > shown.size) {
            Text(
                "仅显示最近 ${shown.size} 步（共 ${steps.size} 步）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        shown.forEachIndexed { index, step ->
            AgentToolCallCard(
                step = step,
                nextTimestamp = shown.getOrNull(index + 1)?.timestamp
            )
        }
    }
}

@Composable
private fun StatusSideTab(data: AgentSidePanelData, onOpenLogs: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        StatusLine("当前状态", data.status)
        StatusLine("执行权限", data.permission)
        StatusLine("运行模式", if (data.planMode) "计划模式" else "执行模式")
        StatusLine("模型", data.model.ifBlank { "未配置" })
        StatusLine("自动化", data.automation)
        StatusLine("Shell 后端", data.shellBackend ?: "未就绪")
        StatusLine("步数", "${data.steps.size} / ${if (data.maxSteps > 0) data.maxSteps else "不限"}")
        StatusLine("待处理插话", data.queuedCount.toString())
        if (data.goal.isNotBlank()) {
            Text(
                "当前目标",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            SelectionContainer {
                Text(data.goal, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (data.tasks.isNotEmpty()) {
            val done = data.tasks.count { it.status == "done" }
            Text(
                "任务板 · $done/${data.tasks.size} 完成",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            data.tasks.forEach { task ->
                val mark = when (task.status) {
                    "done" -> "✓"
                    "doing" -> "▶"
                    "blocked" -> "!"
                    else -> "○"
                }
                Text(
                    "$mark ${task.title}" + if (task.note.isNotBlank()) " — ${task.note}" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (task.status == "done") MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onSurface
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        OutlinedButton(
            onClick = onOpenLogs,
            modifier = Modifier.fillMaxWidth()
        ) { Text("打开完整运行日志") }
    }
}

@Composable
private fun StatusLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            label,
            modifier = Modifier.width(78.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SelectionContainer(Modifier.weight(1f)) {
            Text(value, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun PendingPlanReviewCard(
    plan: PlanProposal,
    onOpenPlan: () -> Unit,
    onApprove: () -> Unit,
    onRequestChanges: (String) -> Unit
) {
    var showFeedback by remember(plan) { mutableStateOf(false) }
    var feedback by remember(plan) { mutableStateOf("") }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                "计划待审查",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                plan.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                planPreview(plan.content),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenPlan,
                    modifier = Modifier.weight(1f)
                ) { Text("查看完整计划") }
                Button(
                    onClick = onApprove,
                    modifier = Modifier.weight(1f)
                ) { Text("批准并执行") }
            }
            if (!showFeedback) {
                TextButton(onClick = { showFeedback = true }) { Text("要求修改") }
            } else {
                OutlinedTextField(
                    value = feedback,
                    onValueChange = { if (it.length <= 2000) feedback = it },
                    placeholder = { Text("告诉 AI 要改什么，例如：不要卸载应用，改为先备份…") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 4
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = {
                        showFeedback = false
                        feedback = ""
                    }) { Text("取消") }
                    Button(
                        onClick = { onRequestChanges(feedback.trim()) },
                        enabled = feedback.isNotBlank()
                    ) { Text("发送修改意见") }
                }
            }
            Text(
                "批准后会自动退出计划模式并开始执行；要求修改会把意见交回模型重新出计划。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
            )
        }
    }
}

internal fun planFromSteps(steps: List<StepInfo>): PlanProposal? {
    val step = steps.lastOrNull { it.tool == "submit_plan" && it.args.isNotBlank() } ?: return null
    val obj = runCatching {
        AppJson.instance.parseToJsonElement(step.args) as? JsonObject
    }.getOrNull() ?: return null
    val title = (obj["title"] as? JsonPrimitive)?.content?.trim().orEmpty().ifBlank { "计划" }
    val content = (obj["content"] as? JsonPrimitive)?.content?.trim().orEmpty()
    if (content.isBlank()) return null
    return PlanProposal(title = title, content = content)
}

private fun planPreview(content: String): String {
    val plain = content.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("```") }
        .joinToString(" ")
        .replace(Regex("[#*`>]"), "")
        .take(260)
    return plain.ifBlank { "（计划内容为空）" }
}

/** DSH-style collapsible tool card: compact header by default, arguments/output on demand. */
@Composable
internal fun AgentToolCallCard(step: StepInfo, nextTimestamp: Long? = null) {
    var expanded by remember(step.index, step.timestamp, step.status) { mutableStateOf(false) }
    val bad = step.status.contains("失败") || step.status.contains("阻止") ||
        step.status.contains("驳回") || step.status.contains("拒绝") || step.status.contains("停止")
    val statusColor = when {
        bad -> MaterialTheme.colorScheme.error
        step.status == "成功" -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val durationMs = if (step.durationMs > 0) step.durationMs else {
        nextTimestamp?.minus(step.timestamp)?.takeIf { it in 1..600_000L } ?: 0
    }
    val args = remember(step.args) { prettyArgs(step.args) }
    val time = remember(step.timestamp) {
        if (step.timestamp > 0) SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(step.timestamp)) else ""
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(
                            if (bad) MaterialTheme.colorScheme.errorContainer
                            else MaterialTheme.colorScheme.primaryContainer
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        step.index.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (bad) MaterialTheme.colorScheme.onErrorContainer
                        else MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        step.tool,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        listOf(step.risk, time).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        step.status,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColor
                    )
                    if (durationMs > 0) {
                        Text(
                            shortDuration(durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Icon(
                    painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                    contentDescription = if (expanded) "收起 ${step.tool}" else "展开 ${step.tool}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 42.dp, end = 10.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "参数",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (args.isBlank()) {
                        Text(
                            "这一步没有记录参数（旧版本步骤，或调用在参数解析前被拦截）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            SelectionContainer {
                                Text(
                                    args,
                                    modifier = Modifier.padding(9.dp),
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        lineHeight = 18.sp
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                    Text(
                        "结果",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SelectionContainer {
                        Text(
                            step.message.ifBlank { "（没有结果文本）" },
                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                            color = if (bad) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

private fun prettyArgs(raw: String): String {
    if (raw.isBlank()) return ""
    return runCatching {
        val element = AppJson.instance.parseToJsonElement(raw)
        KxJson { prettyPrint = true }.encodeToString(JsonElement.serializer(), element)
    }.getOrElse { raw }
}

private fun shortDuration(ms: Long): String = when {
    ms < 1000 -> "${ms}ms"
    ms < 60_000 -> String.format(Locale.US, "%.1fs", ms / 1000.0)
    else -> "${ms / 60_000}m ${(ms % 60_000) / 1000}s"
}
