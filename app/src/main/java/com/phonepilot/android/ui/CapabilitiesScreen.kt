package com.phonepilot.android.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.phonepilot.android.R
import com.phonepilot.android.data.AppSettings
import com.phonepilot.android.service.FloatingBallService
import com.phonepilot.android.shell.RootManager
import com.phonepilot.android.system.SystemAccess

/**
 * Single home for capability and authorization details/actions. The settings hub only links here;
 * permission switching itself lives under the chat composer.
 */
@Composable
fun CapabilityScreen(vm: MainViewModel, onBack: () -> Unit) {
    val settings by vm.settings.collectAsState()
    val accessibility by vm.accessibility.collectAsState()
    val overlayGranted by vm.overlayGranted.collectAsState()
    val writeSettingsGranted by vm.writeSettingsGranted.collectAsState()
    val notificationsEnabled by vm.notificationsEnabled.collectAsState()
    val allFilesGranted by vm.allFilesGranted.collectAsState()
    val floatingRunning by FloatingBallService.running.collectAsState()
    val shizuku by vm.shizukuState.collectAsState()
    val shellBackend by vm.shellBackend.collectAsState()
    val rootGranted by RootManager.granted.collectAsState()
    val rootInProgress by RootManager.inProgress.collectAsState()
    val showRoot = shouldShowRootUi(rootGranted, settings.showRootFeatures)
    val context = LocalContext.current
    val rootManagerPackage = remember {
        listOf(
            "me.weishu.kernelsu",
            "com.rifsxd.ksunext",
            "com.sukisu.ultra",
            "com.topjohnwu.magisk",
            "me.bmax.apatch"
        ).firstOrNull { context.packageManager.getLaunchIntentForPackage(it) != null }
    }
    val method = when {
        accessibility -> "无障碍"
        shellBackend != null -> "$shellBackend 回退"
        else -> "未就绪"
    }
    val automationReady = accessibility || shellBackend != null

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
        ) {
            PilotTopBar("能力与授权", onBack)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OverviewCard(
                    automationReady = automationReady,
                    method = method,
                    shellBackend = shellBackend,
                    settings = settings
                )
                StatusCard(
                    accessibility = accessibility,
                    shellBackend = shellBackend,
                    rootGranted = rootGranted,
                    showRoot = showRoot,
                    shizuku = shizuku,
                    settings = settings
                )
                SystemPermissionsCard(
                    accessibility = accessibility,
                    overlayGranted = overlayGranted,
                    writeSettingsGranted = writeSettingsGranted,
                    notificationsEnabled = notificationsEnabled,
                    allFilesGranted = allFilesGranted,
                    onOpenAccessibility = { SystemAccess.openAccessibilitySettings(context) },
                    onOpenOverlay = { SystemAccess.openOverlaySettings(context) },
                    onOpenWriteSettings = { SystemAccess.openWriteSettings(context) },
                    onOpenNotifications = { SystemAccess.openNotificationSettings(context) },
                    onOpenAllFiles = { SystemAccess.openAllFilesSettings(context) }
                )
                FloatingControlsCard(
                    overlayGranted = overlayGranted,
                    running = floatingRunning,
                    onToggle = {
                        when {
                            !overlayGranted -> SystemAccess.openOverlaySettings(context)
                            floatingRunning -> FloatingBallService.stop(context)
                            else -> FloatingBallService.start(context)
                        }
                    }
                )
                ActionsCard(
                    accessibility = accessibility,
                    rootGranted = rootGranted,
                    showRoot = showRoot,
                    rootInProgress = rootInProgress,
                    shizuku = shizuku,
                    rootManagerPackage = rootManagerPackage,
                    onOpenAccessibility = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onCheckRoot = vm::requestRootPermission,
                    onRequestShizuku = vm::requestShizukuPermission,
                    onRefresh = vm::refreshCapabilities
                )
                NotesCard(shellBackend, showRoot)
            }
        }
    }
}

@Composable
private fun OverviewCard(
    automationReady: Boolean,
    method: String,
    shellBackend: String?,
    settings: AppSettings
) {
    val container = if (automationReady) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val onContainer = if (automationReady) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = container),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(onContainer)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (automationReady) "自动化已就绪" else "自动化未就绪",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = onContainer
                )
            }
            Text(
                "当前方式：$method" + (shellBackend?.let { " · Shell：$it" } ?: " · Shell：无"),
                style = MaterialTheme.typography.bodyMedium,
                color = onContainer
            )
            Text(
                "执行权限：${permissionLabel(settings.permissionMode)} · 可在聊天输入框下方切换",
                style = MaterialTheme.typography.bodySmall,
                color = onContainer
            )
        }
    }
}

@Composable
private fun StatusCard(
    accessibility: Boolean,
    shellBackend: String?,
    rootGranted: Boolean,
    showRoot: Boolean,
    shizuku: Boolean,
    settings: AppSettings
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("当前状态", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            StatusLine(
                label = "无障碍服务（可选）",
                ok = accessibility,
                detail = if (accessibility) "已连接" else if (shellBackend != null) "未开启；可用 Shell 回退" else "未开启；请打开后使用界面控制"
            )
            StatusLine(
                label = "Shell UI 回退",
                ok = shellBackend != null,
                detail = shellBackend?.let { "当前 Shell：$it" } ?: "无可用 Shell"
            )
            if (showRoot) {
                StatusLine(
                    label = "Root（App 自有授权，优先）",
                    ok = rootGranted,
                    detail = if (rootGranted) "已授权" else "未授权"
                )
            }
            StatusLine(
                label = "Shizuku",
                ok = shizuku,
                detail = if (shizuku) "可用" else "未就绪"
            )
            StatusLine(
                label = "AI 模型已配置",
                ok = settings.isModelConfigured,
                detail = if (settings.isModelConfigured) settings.model else "未配置"
            )
        }
    }
}

@Composable
private fun StatusLine(label: String, ok: Boolean, detail: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(9.dp)
                .clip(CircleShape)
                .background(
                    if (ok) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
                )
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            if (ok) "就绪" else "未就绪",
            style = MaterialTheme.typography.labelSmall,
            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SystemPermissionsCard(
    accessibility: Boolean,
    overlayGranted: Boolean,
    writeSettingsGranted: Boolean,
    notificationsEnabled: Boolean,
    allFilesGranted: Boolean,
    onOpenAccessibility: () -> Unit,
    onOpenOverlay: () -> Unit,
    onOpenWriteSettings: () -> Unit,
    onOpenNotifications: () -> Unit,
    onOpenAllFiles: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("系统权限（无需终端）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "这些权限由 Android 系统设置授予，不依赖 Root/Shizuku；授予后 AI 可直接用系统 API 控制。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            PermissionRow(
                label = "无障碍服务",
                granted = accessibility,
                detail = "读屏、节点点击、输入、滑动、手势、锁屏",
                action = if (accessibility) "管理" else "去开启",
                onAction = onOpenAccessibility
            )
            PermissionRow(
                label = "悬浮窗",
                granted = overlayGranted,
                detail = "悬浮球 / 快捷面板 / 确认浮层",
                action = if (overlayGranted) "管理" else "去开启",
                onAction = onOpenOverlay
            )
            PermissionRow(
                label = "修改系统设置",
                granted = writeSettingsGranted,
                detail = "无 Root 直写亮度、旋转、自动亮度、屏幕超时",
                action = if (writeSettingsGranted) "管理" else "去开启",
                onAction = onOpenWriteSettings
            )
            PermissionRow(
                label = "显示通知",
                granted = notificationsEnabled,
                detail = "悬浮球的通知栏返回 / 主页 / 关闭按钮",
                action = if (notificationsEnabled) "管理" else "去开启",
                onAction = onOpenNotifications
            )
            PermissionRow(
                label = "所有文件访问",
                granted = allFilesGranted,
                detail = "无 Root 读写共享存储：file_* 与 ffmpeg；不授予也能读写 App 自己的文件",
                action = if (allFilesGranted) "管理" else "去开启",
                onAction = onOpenAllFiles
            )
        }
    }
}

@Composable
private fun PermissionRow(
    label: String,
    granted: Boolean,
    detail: String,
    action: String,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(9.dp).clip(CircleShape).background(
                if (granted) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)
            )
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
private fun FloatingControlsCard(
    overlayGranted: Boolean,
    running: Boolean,
    onToggle: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("悬浮球 / 快捷磁贴（无需终端）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                "开启后屏幕边缘有可拖动的 AI 悬浮球；点一下展开 返回 / 主页 / 最近 / 通知栏 / 锁屏 / 打开AI控制台，操作通过无障碍服务发送。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
                Text(
                    when {
                        !overlayGranted -> "先开启悬浮窗权限"
                        running -> "关闭悬浮球"
                        else -> "开启悬浮球"
                    }
                )
            }
            Text(
                "通知栏：悬浮球运行时，常驻通知提供“返回 / 主页 / 关闭”按钮。快捷磁贴：在系统快捷设置编辑页添加“AI悬浮球”，点一下切换悬浮球。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ActionsCard(
    accessibility: Boolean,
    rootGranted: Boolean,
    showRoot: Boolean,
    rootInProgress: Boolean,
    shizuku: Boolean,
    rootManagerPackage: String?,
    onOpenAccessibility: () -> Unit,
    onCheckRoot: () -> Unit,
    onRequestShizuku: () -> Unit,
    onRefresh: () -> Unit
) {
    val context = LocalContext.current
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("授权与操作", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (accessibility) {
                OutlinedButton(onClick = onOpenAccessibility, modifier = Modifier.fillMaxWidth()) {
                    Text("管理无障碍设置（已开启）")
                }
            } else {
                Button(onClick = onOpenAccessibility, modifier = Modifier.fillMaxWidth()) {
                    Text("开启无障碍（可选）")
                }
            }
            if (showRoot) {
                Button(
                    onClick = onCheckRoot,
                    enabled = !rootInProgress,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        when {
                            rootInProgress -> "正在检查 Root…"
                            rootGranted -> "重新检查 Root"
                            else -> "授权 / 检查 Root"
                        }
                    )
                }
            }
            OutlinedButton(onClick = onRequestShizuku, modifier = Modifier.fillMaxWidth()) {
                Text(if (shizuku) "Shizuku 已就绪（重新检查）" else "授权 Shizuku")
            }
            if (showRoot && rootManagerPackage != null) {
                OutlinedButton(
                    onClick = {
                        context.packageManager.getLaunchIntentForPackage(rootManagerPackage)
                            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            ?.let { context.startActivity(it) }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(rootManagerLabel(rootManagerPackage))
                }
            }
            TextButton(
                onClick = onRefresh,
                modifier = Modifier.fillMaxWidth()
            ) { Text("刷新全部状态") }
        }
    }
}

private fun rootManagerLabel(packageName: String): String = when (packageName) {
    "me.weishu.kernelsu" -> "打开 KernelSU 管理器"
    "com.rifsxd.ksunext" -> "打开 KernelSU Next 管理器"
    "com.sukisu.ultra" -> "打开 SukiSU 管理器"
    "com.topjohnwu.magisk" -> "打开 Magisk 管理器"
    "me.bmax.apatch" -> "打开 APatch 管理器"
    else -> "打开 Root 管理器"
}

@Composable
private fun NotesCard(shellBackend: String?, showRoot: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "说明与注意事项",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    painter = painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                    contentDescription = if (expanded) "收起说明" else "展开说明"
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        if (showRoot) {
                            "Shell 自动选择：已授权的 Root 优先，其次 Shizuku；当前使用：${shellBackend ?: "无"}。"
                        } else {
                            "当前为无 Root 模式：使用 Android 系统权限、无障碍和本地文件 API；有 Shizuku 时可用其 Shell。当前 Shell：${shellBackend ?: "无"}。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "无障碍是界面操作的首选：开启后可读屏、点击、输入、滑动。未开启时，如有可用 Shell 会回退到 uiautomator dump + input（较慢）；没有 Shell 时请开启无障碍。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "文件工具（file_*）无 Shell 时使用本地文件 API：App 自己的文件/cache 可直接访问；共享存储需在“系统权限 → 所有文件访问”授权。ffmpeg 也复用这一本地读写。有 Shell 时其它路径仍可走 Shell，读写受文件黑白名单和权限模式约束。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        if (showRoot) {
                            "完全权限下的专用控制工具：屏幕亮度/媒体音量/旋转/屏幕超时等设置，Wi-Fi/移动数据/蓝牙/飞行模式/定位/NFC/勿扰等开关，应用强停/启用/禁用/清数据/卸载/安装 APK，以及 Android 多用户的查询、切换、创建与删除。应用控制受应用/文件黑白名单约束；修改操作在只读模式会被阻止。"
                        } else {
                            "当前无 Root 可用：无障碍 UI、音量、已授予“修改系统设置”后的亮度/旋转/超时、悬浮球、快捷磁贴、file_* 与 ffmpeg（配合所有文件访问）。Wi-Fi/移动数据/蓝牙等开关、应用强停/清数据/启用禁用等仍需 Shizuku Shell。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (showRoot) {
                        Text(
                            "LSPosed：可通过 lsposed_control 查看已安装模块、启用用户与作用域，并打开 LSPosed 管理器。官方 lspctl 的 module/scope 写命令只接受来自 ADB root shell 的调用，PhonePilot 通过 su 发起的 Root Shell 会被来源校验拒绝（开启开发者模式也不够）；因此应用内修改模块开关/作用域请用 lsposed_control 的 open_manager 在管理器手动完成。作用域修改后普通目标应用要强停重开，系统框架或系统界面作用域变化需重启手机；只读模式只能查询。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "KernelSU 3.x 没有授权弹窗：请打开 Root 管理器 →「超级用户」，给 AI控制台 打开 Root，再回到这里点“授权 / 检查 Root”（回到 App 时会自动检测）。Magisk 可直接点按钮并在弹窗中允许。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
