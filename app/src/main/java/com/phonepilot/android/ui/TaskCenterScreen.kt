package com.phonepilot.android.ui

import android.app.TimePickerDialog
import android.widget.Toast
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.phonepilot.android.agent.AgentStatus
import com.phonepilot.android.data.RunRecord
import com.phonepilot.android.schedule.ScheduledTask
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private fun taskTime(timestamp: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))

private fun runStatusLabel(raw: String): String =
    runCatching { statusLabel(AgentStatus.valueOf(raw)) }.getOrDefault(raw)

@Composable
fun TaskCenterScreen(
    vm: MainViewModel,
    onOpenChat: () -> Unit,
    onOpenMore: () -> Unit,
    onOpenRun: (Long) -> Unit
) {
    val runtime by vm.runtimeState.collectAsState()
    val recent by vm.recentRuns.collectAsState()
    val scheduled by vm.scheduledTasks.collectAsState()
    val active = runtime.status == AgentStatus.RUNNING || runtime.status == AgentStatus.WAITING_CONFIRMATION ||
        runtime.status == AgentStatus.WAITING_USER || runtime.status == AgentStatus.WAITING_PLAN

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            PilotTopBar("任务", onOpenChat)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (runtime.status == AgentStatus.IDLE) {
                    EmptyTaskCard()
                } else {
                    ActiveTaskCard(runtime.goal, runtime.status, runtime.steps.size, runtime.summary, active, onOpenChat, vm::stopRun)
                }
                ScheduledTasksPanel(
                    tasks = scheduled,
                    onAdd = vm::addScheduledTask,
                    onRemove = vm::removeScheduledTask,
                    onToggle = vm::setScheduledTaskEnabled
                )
                RecentRunsPanel(recent.take(12), onOpenRun)
            }
            MainBottomNav(selected = "tasks", onSelect = { tab ->
                when (tab) {
                    "chat" -> onOpenChat()
                    "more" -> onOpenMore()
                }
            })
        }
    }
}

@Composable
private fun EmptyTaskCard() {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("当前没有运行中的任务", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "回到对话发送目标；运行、等待确认和等待回答的任务会显示在这里。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ActiveTaskCard(
    goal: String,
    status: AgentStatus,
    stepCount: Int,
    summary: String,
    active: Boolean,
    onOpenChat: () -> Unit,
    onStop: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (active) "运行中" else "最近一次任务",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(Modifier.weight(1f))
                Text(
                    statusLabel(status),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Text(
                goal.ifBlank { "（无目标文本）" },
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            if (summary.isNotBlank()) {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "$stepCount 步",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onOpenChat) { Text("打开对话") }
                if (active) TextButton(onClick = onStop) { Text("停止") }
            }
        }
    }
}

@Composable
private fun ScheduledTasksPanel(
    tasks: List<ScheduledTask>,
    onAdd: (String, String, Long, String) -> Boolean,
    onRemove: (String) -> Unit,
    onToggle: (String, Boolean) -> Unit
) {
    val context = LocalContext.current
    var editing by rememberSaveable { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf("") }
    var goal by rememberSaveable { mutableStateOf("") }
    var repeat by rememberSaveable { mutableStateOf("once") }
    val defaultTime = remember {
        Calendar.getInstance().apply { add(Calendar.MINUTE, 10) }
    }
    var hour by rememberSaveable { mutableIntStateOf(defaultTime.get(Calendar.HOUR_OF_DAY)) }
    var minute by rememberSaveable { mutableIntStateOf(defaultTime.get(Calendar.MINUTE)) }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("定时任务", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "本机计划 · 到点后启动一次 Agent 运行",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { editing = !editing }) { Text(if (editing) "取消" else "新建") }
            }
            if (editing) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("名称（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = goal,
                    onValueChange = { goal = it },
                    label = { Text("到点要执行的完整指令") },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            TimePickerDialog(context, { _, h, m ->
                                hour = h
                                minute = m
                            }, hour, minute, true).show()
                        }
                    ) { Text(String.format(Locale.getDefault(), "%02d:%02d", hour, minute)) }
                    FilterChip(selected = repeat == "once", onClick = { repeat = "once" }, label = { Text("仅一次") })
                    FilterChip(selected = repeat == "daily", onClick = { repeat = "daily" }, label = { Text("每天") })
                }
                Button(
                    onClick = {
                        if (goal.isBlank()) {
                            Toast.makeText(context, "请填写到点要执行的指令", Toast.LENGTH_SHORT).show()
                        } else {
                            val cal = Calendar.getInstance().apply {
                                set(Calendar.HOUR_OF_DAY, hour)
                                set(Calendar.MINUTE, minute)
                                set(Calendar.SECOND, 0)
                                set(Calendar.MILLISECOND, 0)
                                if (timeInMillis <= System.currentTimeMillis() + 1000L) add(Calendar.DAY_OF_MONTH, 1)
                            }
                            if (onAdd(title, goal, cal.timeInMillis, repeat)) {
                                Toast.makeText(context, "已安排：${taskTime(cal.timeInMillis)}", Toast.LENGTH_SHORT).show()
                                title = ""
                                goal = ""
                                editing = false
                            } else {
                                Toast.makeText(context, "定时任务创建失败", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("保存并安排闹钟") }
                Text(
                    "系统可能因省电延迟执行；模型未配置或已有任务运行中时会推迟 5 分钟重试。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (tasks.isEmpty()) {
                Text(
                    "还没有定时任务。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                tasks.forEach { task ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(task.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text(task.goal, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    "${taskTime(task.triggerAt)} · ${task.repeatLabel}" +
                                        (task.lastRunAt?.let { " · 上次 ${taskTime(it)}" } ?: "") +
                                        (task.lastStatus?.let { " · $it" } ?: ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(checked = task.enabled, onCheckedChange = { onToggle(task.id, it) })
                            TextButton(onClick = { onRemove(task.id) }) { Text("删除") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentRunsPanel(recent: List<RunRecord>, onOpenRun: (Long) -> Unit) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("最近运行", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (recent.isEmpty()) {
                Text("还没有运行记录。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else recent.forEach { run ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    modifier = Modifier.fillMaxWidth().clickable { onOpenRun(run.sessionId) }
                ) {
                    Column(Modifier.padding(horizontal = 11.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                run.goal.lineSequence().firstOrNull().orEmpty().take(60),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                runStatusLabel(run.status),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (run.status == AgentStatus.FAILED.name) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(taskTime(run.startedAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
