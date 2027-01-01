package com.phonepilot.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.phonepilot.android.R
import com.phonepilot.android.files.FileDirEntry
import java.util.Locale

private data class FmDeleteRequest(val names: Set<String>, val permanent: Boolean)

@Composable
fun FileManagerScreen(
    vm: FileManagerViewModel,
    onBack: () -> Unit,
    onEditFile: (String) -> Unit
) {
    val state by vm.state.collectAsState()
    val pane = state.panes[state.active]
    val visible = remember(pane.entries, pane.query, pane.useRegex, pane.sortMode, pane.sortAsc) {
        visibleFmEntries(pane)
    }
    var showNewDir by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var showBatchRename by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<FmDeleteRequest?>(null) }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            PilotTopBar("文件管理", onBack)
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    state.panes.forEachIndexed { index, p ->
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (index == state.active) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerLow
                            ),
                            modifier = Modifier.weight(1f).clickable { vm.setActive(index) }
                        ) {
                            Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                                Text(
                                    if (index == 0) "面板 A" else "面板 B",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (index == state.active) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    p.path,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (index == state.active) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = pane.pathInput,
                        onValueChange = { vm.setPathInput(state.active, it) },
                        label = { Text("路径") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = { vm.navigate(state.active, pane.pathInput) }) { Text("进入") }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { vm.goParent(state.active) }) { Text("上级") }
                    TextButton(onClick = { vm.refresh(state.active) }, enabled = !pane.loading) { Text("刷新") }
                    TextButton(onClick = { vm.goBack(state.active) }, enabled = pane.history.isNotEmpty()) { Text("后退") }
                    TextButton(onClick = { vm.goForward(state.active) }, enabled = pane.forward.isNotEmpty()) { Text("前进") }
                    TextButton(onClick = { showNewDir = true }) { Text("新建文件夹") }
                    FmBookmarkButton(vm, state, pane)
                    TextButton(onClick = { vm.navigate(state.active, FileManagerViewModel.TRASH_ROOT) }) { Text("回收站") }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    OutlinedTextField(
                        value = pane.query,
                        onValueChange = { vm.setQuery(state.active, it) },
                        label = { Text("当前目录筛选") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { vm.toggleRegex(state.active) }) {
                        Text(if (pane.useRegex) "正则:开" else "正则:关")
                    }
                    FmSortButton(vm, state, pane)
                }
                if (pane.selected.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("已选 ${pane.selected.size} 项", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        val other = if (state.active == 0) "B" else "A"
                        TextButton(onClick = { vm.copySelectedToOther(state.active) }, enabled = !state.busy) { Text("复制到$other") }
                        TextButton(onClick = { vm.moveSelectedToOther(state.active) }, enabled = !state.busy) { Text("移动到$other") }
                        TextButton(onClick = { pendingDelete = FmDeleteRequest(pane.selected, false) }) { Text("删除") }
                        TextButton(onClick = { pendingDelete = FmDeleteRequest(pane.selected, true) }) { Text("彻底删除") }
                        TextButton(onClick = { showBatchRename = true }) { Text("批量重命名") }
                        TextButton(onClick = { vm.clearSelection(state.active) }) { Text("取消选择") }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { vm.selectAll(state.active, visible.map { it.name }) }) { Text("全选当前显示") }
                        Text(
                            "${visible.size} / ${pane.entries.size} 项",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.message != null) {
                    Surface(
                        color = if (state.messageIsError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                state.message.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.messageIsError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f).padding(vertical = 6.dp)
                            )
                            TextButton(onClick = vm::clearMessage) { Text("关闭") }
                        }
                    }
                }
            }
            if (pane.loading) {
                BoxCenterText("正在读取目录…")
            } else if (pane.error != null) {
                BoxCenterText(pane.error.orEmpty())
            } else if (pane.loaded && visible.isEmpty()) {
                BoxCenterText(if (pane.entries.isEmpty()) "这个目录是空的。" else "没有符合筛选条件的项。")
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    items(visible, key = { it.name }) { entry ->
                        val path = fmJoin(pane.path, entry.name)
                        FmEntryRow(
                            entry = entry,
                            selected = entry.name in pane.selected,
                            onToggleSelect = { vm.toggleSelected(state.active, entry.name) },
                            onOpenDirectory = { vm.navigate(state.active, path) },
                            onEditFile = { onEditFile(path) },
                            onRename = { renameTarget = entry.name },
                            onDelete = { pendingDelete = FmDeleteRequest(setOf(entry.name), false) },
                            onDeletePermanently = { pendingDelete = FmDeleteRequest(setOf(entry.name), true) },
                            onProperties = { vm.showProperties(state.active, entry.name) },
                            onArchiveList = { vm.showArchiveList(state.active, entry.name) },
                            onArchiveExtract = { vm.extractArchive(state.active, entry.name) },
                            onApkInfo = { vm.showApkInfo(state.active, entry.name) }
                        )
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }

    if (showNewDir) {
        FmNameDialog(
            title = "新建文件夹",
            label = "文件夹名",
            initial = "",
            confirmLabel = "创建",
            onDismiss = { showNewDir = false },
            onConfirm = { vm.createDirectory(state.active, it); showNewDir = false }
        )
    }
    renameTarget?.let { oldName ->
        FmNameDialog(
            title = "重命名",
            label = "新名称",
            initial = oldName,
            confirmLabel = "重命名",
            onDismiss = { renameTarget = null },
            onConfirm = { vm.renameEntry(state.active, oldName, it); renameTarget = null }
        )
    }
    if (showBatchRename) {
        FmBatchRenameDialog(
            onDismiss = { showBatchRename = false },
            onConfirm = { find, replace, regex ->
                vm.batchRename(state.active, find, replace, regex)
                showBatchRename = false
            }
        )
    }
    pendingDelete?.let { request ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(if (request.permanent) "彻底删除？" else "移到回收站？") },
            text = {
                Text(
                    if (request.permanent) "将彻底删除 ${request.names.size} 项，无法恢复。"
                    else "将把 ${request.names.size} 项移到回收站：${FileManagerViewModel.TRASH_ROOT}"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteEntries(state.active, request.names, request.permanent)
                    pendingDelete = null
                }) { Text(if (request.permanent) "彻底删除" else "移到回收站") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消") } }
        )
    }
    if (state.infoTitle != null || state.infoText != null) {
        AlertDialog(
            onDismissRequest = vm::dismissInfo,
            title = { Text(state.infoTitle.orEmpty()) },
            text = {
                Column(Modifier.heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        state.infoText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        softWrap = true
                    )
                }
            },
            confirmButton = { TextButton(onClick = vm::dismissInfo) { Text("关闭") } }
        )
    }
}

@Composable
private fun FmBookmarkButton(vm: FileManagerViewModel, state: FileManagerUiState, pane: FmPaneState) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("书签") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(if (pane.path in state.bookmarks) "移除当前目录书签" else "添加当前目录书签") },
                onClick = { open = false; vm.toggleBookmark(pane.path) }
            )
            state.bookmarks.forEach { path ->
                DropdownMenuItem(
                    text = { Text(path, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = { open = false; vm.navigate(state.active, path) }
                )
            }
        }
    }
}

@Composable
private fun FmSortButton(vm: FileManagerViewModel, state: FileManagerUiState, pane: FmPaneState) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box {
            TextButton(onClick = { open = true }) { Text("排序:${pane.sortMode.label}") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                FmSortMode.entries.forEach { mode ->
                    DropdownMenuItem(text = { Text(mode.label) }, onClick = {
                        open = false
                        vm.setSortMode(state.active, mode)
                    })
                }
            }
        }
        TextButton(onClick = { vm.toggleSortAsc(state.active) }) { Text(if (pane.sortAsc) "↑" else "↓") }
    }
}

@Composable
private fun FmEntryRow(
    entry: FileDirEntry,
    selected: Boolean,
    onToggleSelect: () -> Unit,
    onOpenDirectory: () -> Unit,
    onEditFile: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDeletePermanently: () -> Unit,
    onProperties: () -> Unit,
    onArchiveList: () -> Unit,
    onArchiveExtract: () -> Unit,
    onApkInfo: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    val archive = !entry.isDirectory && isArchiveName(entry.name)
    val apk = !entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)
    Card(
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = selected, onCheckedChange = { onToggleSelect() })
            Row(
                modifier = Modifier.weight(1f).clickable { if (entry.isDirectory) onOpenDirectory() else onToggleSelect() }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (entry.isDirectory) "DIR" else "FILE",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    entry.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!entry.isDirectory && entry.sizeBytes != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(formatFmSize(entry.sizeBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(painterResource(R.drawable.ic_more_horiz), contentDescription = "操作：${entry.name}")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (entry.isDirectory) {
                        DropdownMenuItem(text = { Text("打开") }, onClick = { menuOpen = false; onOpenDirectory() })
                    } else {
                        DropdownMenuItem(text = { Text("编辑文本") }, onClick = { menuOpen = false; onEditFile() })
                    }
                    if (apk) {
                        DropdownMenuItem(text = { Text("APK 信息") }, onClick = { menuOpen = false; onApkInfo() })
                    }
                    if (archive) {
                        DropdownMenuItem(text = { Text("查看压缩包") }, onClick = { menuOpen = false; onArchiveList() })
                        DropdownMenuItem(text = { Text("解压到当前目录") }, onClick = { menuOpen = false; onArchiveExtract() })
                    }
                    DropdownMenuItem(text = { Text("重命名") }, onClick = { menuOpen = false; onRename() })
                    DropdownMenuItem(text = { Text("属性 / SHA-256") }, onClick = { menuOpen = false; onProperties() })
                    DropdownMenuItem(text = { Text("删除（回收站）") }, onClick = { menuOpen = false; onDelete() })
                    DropdownMenuItem(text = { Text("彻底删除") }, onClick = { menuOpen = false; onDeletePermanently() })
                }
            }
        }
    }
}

@Composable
private fun FmNameDialog(
    title: String,
    label: String,
    initial: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it.replace("\n", "") },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(value.trim()) }) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun FmBatchRenameDialog(
    onDismiss: () -> Unit,
    onConfirm: (String, String, Boolean) -> Unit
) {
    var find by remember { mutableStateOf("") }
    var replace by remember { mutableStateOf("") }
    var regex by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("批量重命名所选") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(value = find, onValueChange = { find = it }, label = { Text("查找") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = replace, onValueChange = { replace = it }, label = { Text("替换为") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { regex = !regex }) { Text(if (regex) "正则替换：开" else "正则替换：关") }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(find, replace, regex) }) { Text("重命名") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun ColumnScope.BoxCenterText(text: String) {
    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun fmJoin(directory: String, name: String): String =
    if (directory == "/") "/$name" else "${directory.trimEnd('/')}/$name"

private fun isArchiveName(name: String): Boolean {
    val lower = name.lowercase(Locale.ROOT)
    return listOf(".zip", ".apk", ".jar", ".tar", ".tar.gz", ".tgz", ".tar.bz2", ".cpio").any { lower.endsWith(it) }
}

private fun formatFmSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}
