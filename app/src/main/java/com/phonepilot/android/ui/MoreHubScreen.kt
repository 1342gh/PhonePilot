package com.phonepilot.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.phonepilot.android.BuildConfig

@Composable
fun MoreHubScreen(
    vm: MainViewModel,
    onOpenChat: () -> Unit,
    onOpenTasks: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenCapabilities: () -> Unit,
    onOpenLogs: () -> Unit,
    onOpenEditor: () -> Unit,
    onOpenBrowser: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenFileManager: () -> Unit
) {
    val settings by vm.settings.collectAsState()
    val scheduled by vm.scheduledTasks.collectAsState()
    val accessibility by vm.accessibility.collectAsState()
    val shellBackend by vm.shellBackend.collectAsState()
    val automation = when {
        accessibility -> "无障碍"
        shellBackend != null -> "$shellBackend 回退"
        else -> "未就绪"
    }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            PilotTopBar("更多", onOpenChat)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("AI控制台", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Text("版本 ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text(
                            "模型：${settings.model.ifBlank { "未配置" }} · ${permissionLabel(settings.permissionMode)}\n自动化：$automation",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
                Text("工具与设置", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                MoreEntry("设置", "模型、权限档位、黑白名单、高级选项", onOpenSettings)
                MoreEntry("能力与授权", "无障碍、悬浮窗、所有文件访问、Root 状态与权限", onOpenCapabilities)
                MoreEntry("任务中心", "运行中任务、定时任务${if (scheduled.isNotEmpty()) " ${scheduled.size} 个" else ""}、最近运行", onOpenTasks)
                MoreEntry("运行日志", "模型请求、工具步骤和错误记录", onOpenLogs)
                MoreEntry("文件管理", "双面板、多选复制/移动/删除、搜索、书签、回收站、压缩包与 APK 信息", onOpenFileManager)
                MoreEntry("文件编辑器", "打开文件、浏览目录、编辑并保存文本（UTF-8）", onOpenEditor)
                MoreEntry("浏览器", "内置 WebView 浏览器：地址栏、搜索、前进后退、刷新", onOpenBrowser)
                MoreEntry("工具管理", "启用/停用内置工具，下一步请求生效", onOpenTools)
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("文件处理（0.19.0）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "file_inspect：按文件头识别格式并可算 SHA-256。\nfile_archive：ZIP / tar / tar.gz / tar.bz2 / CPIO 的 list、extract、create。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "在对话里点 ＋ 选文件，或让 AI 对指定路径执行；解压默认不覆盖输出。7z/RAR/xz/zstd、PDF/Office 转换仍未加入。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = onOpenChat) { Text("回到对话使用文件工具") }
                    }
                }
            }
            MainBottomNav(selected = "more", onSelect = { tab ->
                when (tab) {
                    "chat" -> onOpenChat()
                    "tasks" -> onOpenTasks()
                }
            })
        }
    }
}

@Composable
private fun MoreEntry(title: String, subtitle: String, onClick: () -> Unit) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onClick) { Text("进入") }
        }
    }
}
