package com.phonepilot.android.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phonepilot.android.util.RuntimeLog
import com.phonepilot.android.util.RuntimeLogEntry
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LogScreen(onBack: () -> Unit) {
    val entries by RuntimeLog.entries.collectAsState()
    val context = LocalContext.current
    val allText = remember(entries) {
        entries.joinToString("\n") { "${it.displayTime()} ${it.level}/${it.tag} ${it.message}" }
    }
    val cacheSummary = remember(entries) {
        val last = entries.lastOrNull { it.tag == "LLM" && it.message.contains("缓存命中=") }
        if (last == null) {
            null
        } else {
            val message = last.message
            val prompt = Regex("输入=(\\d+)").find(message)?.groupValues?.get(1)?.toLongOrNull()
            val hit = Regex("缓存命中=(\\d+)").find(message)?.groupValues?.get(1)?.toLongOrNull()
            val miss = Regex("未命中=(\\d+)").find(message)?.groupValues?.get(1)?.toLongOrNull()
            when {
                hit != null -> buildString {
                    append("最近缓存命中：").append(hit)
                    if (prompt != null && prompt > 0) {
                        append(" / ").append(prompt).append(" tokens（")
                            .append(hit * 100 / prompt).append("%）")
                    }
                    miss?.let { append(" · 未命中 ").append(it) }
                }
                prompt != null -> "最近缓存命中：接口未返回缓存计数字段（输入 $prompt tokens）"
                else -> null
            }
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
        ) {
            PilotTopBar("运行日志", onBack)
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(
                    "最近 ${entries.size} 条 · 仅保存在本机",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "记录模型请求、自动化后端和任务错误；不会保存 API Key，也不会发送到网络。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                cacheSummary?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        it,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Spacer(Modifier.height(8.dp))
                androidx.compose.foundation.layout.Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            clipboard?.setPrimaryClip(ClipData.newPlainText("AI控制台运行日志", allText))
                            Toast.makeText(context, "已复制全部日志", Toast.LENGTH_SHORT).show()
                        },
                        enabled = entries.isNotEmpty()
                    ) { Text("复制全部") }
                    TextButton(
                        onClick = {
                            RuntimeLog.clear()
                            Toast.makeText(context, "日志已清空", Toast.LENGTH_SHORT).show()
                        },
                        enabled = entries.isNotEmpty()
                    ) { Text("清空") }
                }
            }
            Spacer(Modifier.height(4.dp))
            if (entries.isEmpty()) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "暂无日志。发一条消息或运行任务后，这里会出现模型请求和自动化后端记录。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(entries.asReversed()) { entry ->
                        RuntimeLogRow(entry)
                    }
                    item { Spacer(Modifier.height(12.dp)) }
                }
            }
        }
    }
}

@Composable
private fun RuntimeLogRow(entry: RuntimeLogEntry) {
    val isError = entry.level == "ERROR"
    val container = when {
        isError -> MaterialTheme.colorScheme.errorContainer
        entry.level == "WARN" -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = container
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            androidx.compose.foundation.layout.Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date(entry.timestamp)),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(0.dp))
                Text(
                    "  ${entry.tag}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isError) MaterialTheme.colorScheme.onErrorContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "  ${entry.level}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (isError) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                entry.message,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 18.sp
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
