package com.phonepilot.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.phonepilot.android.BuildConfig
import com.phonepilot.android.R
import com.phonepilot.android.data.AppSettings
import com.phonepilot.android.data.CapabilityAccess
import com.phonepilot.android.data.CapabilityCategory
import com.phonepilot.android.data.CapabilityPolicies
import com.phonepilot.android.data.PermissionMode
import com.phonepilot.android.mcp.decodeMcpServers
import com.phonepilot.android.shell.RootManager

/**
 * Settings is a compact hub: each heavy section is collapsed until needed. All permission
 * switching lives in the chat composer; all capability/authorization detail lives on the
 * dedicated [CapabilityScreen] reached through [CapabilityEntry].
 */
@Composable
fun SettingsScreen(
    vm: MainViewModel,
    onBack: () -> Unit,
    onOpenCapabilities: () -> Unit
) {
    val settings by vm.settings.collectAsState()
    val accessibility by vm.accessibility.collectAsState()
    val shizuku by vm.shizukuState.collectAsState()
    val rootGranted by RootManager.granted.collectAsState()
    val shellBackend by vm.shellBackend.collectAsState()
    val showRoot = shouldShowRootUi(rootGranted, settings.showRootFeatures)

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
        ) {
            PilotTopBar("设置", onBack)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ModelSection(settings, vm)
                CapabilityEntry(
                    accessibility = accessibility,
                    shizuku = shizuku,
                    rootGranted = rootGranted,
                    showRoot = showRoot,
                    shellBackend = shellBackend,
                    onClick = onOpenCapabilities
                )
                AppPolicySection(settings, vm)
                FilePolicySection(settings, vm)
                CapabilityApprovalSection(settings, vm)
                AdvancedSection(settings, vm)
                McpSection(settings, vm)
                Text(
                    "设置只保存在本机 · AI控制台 ${BuildConfig.VERSION_NAME}",
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ModelSection(settings: AppSettings, vm: MainViewModel) {
    var expanded by rememberSaveable { mutableStateOf(!settings.isModelConfigured) }
    var baseUrl by remember(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var model by remember(settings.model) { mutableStateOf(settings.model) }
    var apiKey by rememberSaveable { mutableStateOf("") }

    val summary = if (settings.isModelConfigured) {
        "已配置 · ${settings.model}"
    } else {
        "未配置 · 点开填写接口、模型名和 API Key"
    }

    SectionCard(
        expanded = expanded,
        onToggle = { expanded = !expanded },
        glyph = "AI",
        title = "AI 模型",
        subtitle = summary
    ) {
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("接口地址") },
            placeholder = { Text("https://api.deepseek.com/v1") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
        )
        OutlinedTextField(
            value = model,
            onValueChange = { model = it },
            label = { Text("模型名") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            label = { Text("API Key") },
            placeholder = {
                Text(if (settings.apiKeyEncrypted.isNotBlank()) "已保存，留空则不修改" else "sk-…")
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { vm.saveModel(baseUrl, model) },
                enabled = baseUrl.isNotBlank() && model.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) { Text("保存模型") }
            OutlinedButton(
                onClick = { vm.saveApiKey(apiKey); apiKey = "" },
                enabled = apiKey.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) { Text("保存密钥") }
        }
        if (settings.apiKeyEncrypted.isNotBlank()) {
            Text(
                "API Key 已保存（Keystore 加密，不回显）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Text(
            "图片、视频抽样帧和 PDF 页面会以 image_url 发送给当前模型，请使用支持视觉输入的模型。文本文件按文本发送。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun CapabilityEntry(
    accessibility: Boolean,
    shizuku: Boolean,
    rootGranted: Boolean,
    showRoot: Boolean,
    shellBackend: String?,
    onClick: () -> Unit
) {
    val method = when {
        accessibility -> "无障碍"
        shellBackend != null -> "$shellBackend 回退"
        else -> "未就绪"
    }
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SectionGlyph("权")
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("能力与授权", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "无障碍${if (accessibility) "已开" else "未开"} · " +
                        (if (showRoot) "Root ${if (rootGranted) "已授权" else "未授权"} · " else "无 Root 模式 · ") +
                        method +
                        if (shizuku) " · Shizuku 已就绪" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = "进入能力与授权")
        }
    }
}

@Composable
private fun AppPolicySection(settings: AppSettings, vm: MainViewModel) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var whitelist by remember(settings.appWhitelist) {
        mutableStateOf(settings.appWhitelist.sorted().joinToString("\n"))
    }
    var blacklist by remember(settings.appBlacklist) {
        mutableStateOf(settings.appBlacklist.sorted().joinToString("\n"))
    }
    SectionCard(
        expanded = expanded,
        onToggle = { expanded = !expanded },
        glyph = "应",
        title = "应用黑白名单",
        subtitle = countSummary(settings.appWhitelist.size, settings.appBlacklist.size)
    ) {
        Text(
            "每行一个包名。黑名单始终禁止；白名单非空时只允许名单内的应用。作用于应用列表、启动和界面操作；完全权限的 shell_exec 不受名单限制。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = whitelist,
            onValueChange = { whitelist = it },
            label = { Text("应用白名单（每行一个包名）") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5
        )
        OutlinedTextField(
            value = blacklist,
            onValueChange = { blacklist = it },
            label = { Text("应用黑名单（每行一个包名）") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5
        )
        Button(
            onClick = { vm.setAppLists(whitelist, blacklist) },
            modifier = Modifier.fillMaxWidth()
        ) { Text("保存应用名单") }
    }
}

@Composable
private fun FilePolicySection(settings: AppSettings, vm: MainViewModel) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var whitelist by remember(settings.fileWhitelist) {
        mutableStateOf(settings.fileWhitelist.sorted().joinToString("\n"))
    }
    var blacklist by remember(settings.fileBlacklist) {
        mutableStateOf(settings.fileBlacklist.sorted().joinToString("\n"))
    }
    SectionCard(
        expanded = expanded,
        onToggle = { expanded = !expanded },
        glyph = "文",
        title = "文件黑白名单",
        subtitle = countSummary(settings.fileWhitelist.size, settings.fileBlacklist.size)
    ) {
        Text(
            "每行一个绝对路径或目录前缀，例如 /sdcard/Download。只作用于 file_* 工具；黑名单始终禁止，白名单非空时只允许覆盖的路径。完全权限的 shell_exec 不受名单限制。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = whitelist,
            onValueChange = { whitelist = it },
            label = { Text("文件白名单（绝对路径，每行一个）") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5
        )
        OutlinedTextField(
            value = blacklist,
            onValueChange = { blacklist = it },
            label = { Text("文件黑名单（绝对路径，每行一个）") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5
        )
        Button(
            onClick = { vm.setFileLists(whitelist, blacklist) },
            modifier = Modifier.fillMaxWidth()
        ) { Text("保存文件名单") }
    }
}

@Composable
private fun CapabilityApprovalSection(settings: AppSettings, vm: MainViewModel) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val policy = remember(settings.permissionMode, settings.capabilityPolicyJson) {
        CapabilityPolicies.effective(settings)
    }
    val denied = policy.values.count { it == CapabilityAccess.DENY }
    val asked = policy.values.count { it == CapabilityAccess.ASK }
    val allowed = policy.values.count { it == CapabilityAccess.ALLOW }
    val summary = if (settings.permissionMode == PermissionMode.CUSTOM) {
        "自定义 · 禁止 $denied / 询问 $asked / 允许 $allowed"
    } else {
        "跟随当前档位：${permissionLabel(settings.permissionMode)} · 禁止 $denied / 询问 $asked / 允许 $allowed"
    }
    SectionCard(
        expanded = expanded,
        onToggle = { expanded = !expanded },
        glyph = "权",
        title = "能力级审批",
        subtitle = summary
    ) {
        Text(
            "把 LOW/HIGH 工具按能力类别分别设为 禁止 / 询问 / 允许。输入栏的只读、确认、完全三个模式是预设：" +
                "在下面改任一项后会变成“自定义”，也可以一键设“全部禁止 / 全部询问 / 全部允许”。" +
                "读取类工具始终归入“读取与观察”；finish、request_takeover、update_task_board、ask_user 不受此表限制。" +
                "确认等待期间选“本任务允许”只临时豁免当前任务里的这个工具，不写回这张表。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedButton(
                onClick = { vm.setAllCapabilityAccess(CapabilityAccess.DENY) },
                modifier = Modifier.weight(1f)
            ) { Text("全部禁止", maxLines = 1) }
            OutlinedButton(
                onClick = { vm.setAllCapabilityAccess(CapabilityAccess.ASK) },
                modifier = Modifier.weight(1f)
            ) { Text("全部询问", maxLines = 1) }
            OutlinedButton(
                onClick = { vm.setAllCapabilityAccess(CapabilityAccess.ALLOW) },
                modifier = Modifier.weight(1f)
            ) { Text("全部允许", maxLines = 1) }
        }
        CapabilityCategory.entries.forEach { category ->
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    category.label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    category.hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CapabilityAccess.entries.forEach { access ->
                        FilterChip(
                            selected = policy[category] == access,
                            onClick = { vm.setCapabilityAccess(category, access) },
                            label = { Text(access.label) }
                        )
                    }
                }
            }
        }
        Text(
                "只读：读取允许（有 Root 时可 Root 只读），其余禁止。确认：读取允许，其余逐次询问。完全：全部允许。" +
                "自定义模式下，确认等待期间会重新读取最新策略；若已被改为禁止或名单变化，会阻止本次执行。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun AdvancedSection(settings: AppSettings, vm: MainViewModel) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var maxSteps by remember(settings.maxSteps) { mutableStateOf(settings.maxSteps.toString()) }
    var timeout by remember(settings.shellTimeoutSeconds) { mutableStateOf(settings.shellTimeoutSeconds.toString()) }
    var readLimitKb by remember(settings.fileReadMaxBytes) {
        mutableStateOf((settings.fileReadMaxBytes / 1024).toString())
    }
    val summary = "截图${if (settings.enableImages) "开" else "关"} · 步数 ${if (settings.maxSteps == 0) "不限" else settings.maxSteps.toString()} · Shell ${settings.shellTimeoutSeconds}s · 读取 ${settings.fileReadMaxBytes / 1024}KB"
    SectionCard(
        expanded = expanded,
        onToggle = { expanded = !expanded },
        glyph = "高",
        title = "高级设置",
        subtitle = summary
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("允许屏幕截图", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "只保存在本地预览，不发送给模型；手动上传的图片/视频会发送给模型。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.enableImages,
                onCheckedChange = { vm.setEnableImages(it) }
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("显示 Root 功能（无 Root 时默认隐藏）", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "开启后才会在无 Root 时显示 Root 授权、LSPosed、系统镜像等仅 Root/Shell 可用的界面和工具；实际能否使用仍取决于授权。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.showRootFeatures,
                onCheckedChange = { vm.setShowRootFeatures(it) }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = maxSteps,
                onValueChange = { maxSteps = it },
                label = { Text("最大步数") },
                supportingText = { Text("0=不限，1-40") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = timeout,
                onValueChange = { timeout = it },
                label = { Text("Shell 超时") },
                supportingText = { Text("1-120 秒") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
        }
        OutlinedTextField(
            value = readLimitKb,
            onValueChange = { readLimitKb = it },
            label = { Text("单次文件读取上限（KB）") },
            supportingText = { Text("1-4096KB（4MB），默认 128KB；file_read 的 length 不会超过它") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            "最大步数填 0 表示取消步数限制；任务仍可随时点“停止”。同一条回复最多可批量执行 8 个独立工具调用（只读查询和不依赖屏幕的修改），每个调用仍计一步。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedButton(
            onClick = {
                maxSteps.toIntOrNull()?.let(vm::setMaxSteps)
                timeout.toIntOrNull()?.let(vm::setShellTimeout)
                readLimitKb.toIntOrNull()?.let(vm::setFileReadLimit)
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("保存高级数值") }
    }
}

@Composable
private fun McpSection(settings: AppSettings, vm: MainViewModel) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val servers = remember(settings.mcpServersJson) { decodeMcpServers(settings.mcpServersJson) }
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    var token by rememberSaveable { mutableStateOf("") }
    val enabledCount = servers.count { it.enabled }
    val summary = if (servers.isEmpty()) {
        "未配置 · 可接入 Streamable HTTP MCP 工具"
    } else {
        "${servers.size} 个服务器 · 已启用 $enabledCount 个"
    }
    SectionCard(
        expanded = expanded,
        onToggle = { expanded = !expanded },
        glyph = "MC",
        title = "MCP 工具",
        subtitle = summary
    ) {
        Text(
            "实验性扩展：仅支持远程 Streamable HTTP MCP 服务器（JSON-RPC，POST 后返回 JSON 或 SSE）。" +
                "不支持 stdio 本地服务器。每次任务开始时连接并发现工具；服务器不可达不会阻止普通任务，但该服务器工具不可用。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (servers.isEmpty()) {
            Text(
                "还没有添加 MCP 服务器。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        servers.forEach { server ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(server.name, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        server.url,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (server.tokenEncrypted.isNotBlank()) {
                        Text(
                            "已保存访问令牌",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = server.enabled,
                    onCheckedChange = { vm.setMcpServerEnabled(server.id, it) }
                )
                TextButton(onClick = { vm.removeMcpServer(server.id) }) { Text("移除") }
            }
        }
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("名称（例如 home-pc）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text("Streamable HTTP 地址") },
            placeholder = { Text("https://example.com/mcp") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text("Bearer Token（可选）") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = {
                vm.addMcpServer(name, url, token)
                name = ""
                url = ""
                token = ""
            },
            enabled = servers.size < 8 && name.isNotBlank() &&
                (url.startsWith("https://") || url.startsWith("http://")),
            modifier = Modifier.fillMaxWidth()
        ) { Text("添加 MCP 服务器") }
        Text(
            "外部 MCP 工具统一按高风险工具处理：完全模式直接执行，确认模式逐次审批（可在本任务允许该工具），只读/计划模式阻止。" +
                "服务器地址、工具描述和返回内容都是不可信数据，请只添加你信任的服务器。令牌使用 Android Keystore 加密保存。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SectionCard(
    expanded: Boolean,
    onToggle: () -> Unit,
    glyph: String,
    title: String,
    subtitle: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionGlyph(glyph)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    painter = painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
                    contentDescription = if (expanded) "收起" else "展开"
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content
                )
            }
        }
    }
}

private fun countSummary(white: Int, black: Int): String =
    if (white == 0 && black == 0) "未设置 · 点开配置白名单/黑名单"
    else "白名单 $white 条 · 黑名单 $black 条"
