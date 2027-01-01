package com.phonepilot.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phonepilot.android.files.FileDirEntry
import com.phonepilot.android.files.FilePathPolicy
import com.phonepilot.android.R
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast

private enum class EditorPendingAction { LEAVE, CLOSE, RELOAD, HEX_CLOSE, HEX_RELOAD }

private enum class FileOperationKind { NEW_DIR, RENAME, DELETE }

private data class FileOperationDialog(
    val kind: FileOperationKind,
    val path: String,
    val name: String = "",
    val isDirectory: Boolean = false
)

private fun editorJoin(directory: String, name: String): String =
    if (directory == "/") "/$name" else "${directory.trimEnd('/')}/$name"

@Composable
fun FileEditorScreen(vm: FileEditorViewModel, onBack: () -> Unit) {
    val state by vm.state.collectAsState()
    var pendingAction by remember { mutableStateOf<EditorPendingAction?>(null) }

    fun requestHexClose() {
        if (state.hexDirty) pendingAction = EditorPendingAction.HEX_CLOSE else vm.closeHex()
    }
    fun requestHexReload() {
        if (state.hexDirty) pendingAction = EditorPendingAction.HEX_RELOAD else vm.reloadHex()
    }
    fun requestBack() {
        when {
            state.hexPath != null -> requestHexClose()
            state.editing -> if (state.dirty) pendingAction = EditorPendingAction.LEAVE else onBack()
            else -> onBack()
        }
    }
    fun requestClose() {
        if (state.dirty) pendingAction = EditorPendingAction.CLOSE else vm.closeDocument()
    }
    fun requestReload() {
        if (state.dirty) pendingAction = EditorPendingAction.RELOAD else vm.reloadDocument()
    }

    BackHandler { requestBack() }

    pendingAction?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            title = { Text("有未保存的修改") },
            text = {
                Text(
                    when (action) {
                        EditorPendingAction.LEAVE -> "放弃修改并返回？磁盘上的文件不会改变。"
                        EditorPendingAction.CLOSE -> "放弃修改并回到文件列表？"
                        EditorPendingAction.RELOAD -> "放弃修改并从磁盘重新载入？"
                        EditorPendingAction.HEX_CLOSE -> "放弃字节修改并关闭十六进制查看器？磁盘上的文件不会改变。"
                        EditorPendingAction.HEX_RELOAD -> "放弃字节修改并从磁盘重新载入？"
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingAction = null
                    when (action) {
                        EditorPendingAction.LEAVE -> {
                            vm.discardChanges()
                            onBack()
                        }
                        EditorPendingAction.CLOSE -> vm.closeDocument()
                        EditorPendingAction.RELOAD -> vm.reloadDocument()
                        EditorPendingAction.HEX_CLOSE -> vm.closeHex()
                        EditorPendingAction.HEX_RELOAD -> vm.reloadHex()
                    }
                }) { Text("放弃修改") }
            },
            dismissButton = { TextButton(onClick = { pendingAction = null }) { Text("继续编辑") } }
        )
    }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            PilotTopBar("文件编辑器", ::requestBack)
            if (state.hexPath != null) {
                HexPane(
                    state = state,
                    onClose = ::requestHexClose,
                    onReload = ::requestHexReload,
                    onPrev = { vm.hexPage(-1) },
                    onNext = { vm.hexPage(1) },
                    onGoto = vm::hexGoto,
                    onPatch = vm::hexPatch,
                    onSave = vm::hexSave,
                    modifier = Modifier.weight(1f)
                )
            } else if (state.editing) {
                EditorPane(
                    state = state,
                    onTextChange = vm::updateText,
                    onSave = vm::save,
                    onReload = ::requestReload,
                    onClose = ::requestClose,
                    onOpenHex = { state.docPath?.let(vm::openHex) },
                    modifier = Modifier.weight(1f)
                )
            } else {
                FileBrowserPane(
                    state = state,
                    onPathChange = vm::updatePathInput,
                    onBrowse = vm::browse,
                    onBrowseParent = vm::browseParent,
                    onRefresh = vm::refreshDirectory,
                    onOpenFile = vm::openFile,
                    onNewFile = vm::newFile,
                    onOpenHex = vm::openHex,
                    onCreateDirectory = vm::createDirectory,
                    onRenameEntry = vm::renameEntry,
                    onDeleteEntry = vm::deleteEntry,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun FileBrowserPane(
    state: FileEditorUiState,
    onPathChange: (String) -> Unit,
    onBrowse: (String) -> Unit,
    onBrowseParent: () -> Unit,
    onRefresh: () -> Unit,
    onOpenFile: (String) -> Unit,
    onNewFile: (String) -> Unit,
    onOpenHex: (String) -> Unit,
    onCreateDirectory: (String) -> Unit,
    onRenameEntry: (String, String) -> Unit,
    onDeleteEntry: (String, Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var showNewDialog by remember { mutableStateOf(false) }
    var operationDialog by remember { mutableStateOf<FileOperationDialog?>(null) }
    val context = LocalContext.current
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        OutlinedTextField(
            value = state.pathInput,
            onValueChange = onPathChange,
            label = { Text("目录或文件路径") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(onClick = { onBrowse(state.pathInput) }, enabled = !state.entriesLoading) {
                Text("进入目录")
            }
            OutlinedButton(onClick = { onOpenFile(state.pathInput) }, enabled = !state.docLoading) {
                Text("打开文件")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { showNewDialog = true }, enabled = !state.entriesLoading) {
                Text("新建文件")
            }
            TextButton(
                onClick = { operationDialog = FileOperationDialog(FileOperationKind.NEW_DIR, state.pathInput) },
                enabled = !state.entriesLoading
            ) { Text("新建文件夹") }
        }
        if (state.docLoading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("正在读取文件…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state.message != null) {
            MessageBanner(state.message, state.messageIsError)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBrowseParent, enabled = !state.entriesLoading) { Text("上一级") }
            TextButton(onClick = onRefresh, enabled = !state.entriesLoading) { Text("刷新") }
            Spacer(Modifier.weight(1f))
            if (state.listingLoaded) {
                Text(
                    "${state.entries.size} 项",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (state.entriesLoading) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("正在读取目录…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (state.listingLoaded && state.entries.isEmpty() && !state.messageIsError) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("这个目录是空的。", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(state.entries, key = { it.name }) { entry ->
                    val path = editorJoin(state.pathInput, entry.name)
                    FileEntryRow(
                        entry = entry,
                        path = path,
                        onClick = {
                            if (entry.isDirectory) onBrowse(path) else onOpenFile(path)
                        },
                        onOpenHex = { onOpenHex(path) },
                        onRename = { operationDialog = FileOperationDialog(FileOperationKind.RENAME, path, entry.name, entry.isDirectory) },
                        onDelete = { operationDialog = FileOperationDialog(FileOperationKind.DELETE, path, entry.name, entry.isDirectory) },
                        onCopyPath = {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            clipboard?.setPrimaryClip(ClipData.newPlainText("路径", path))
                            Toast.makeText(context, "路径已复制", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }

    if (showNewDialog) {
        NewFileDialog(
            directory = state.pathInput,
            existingNames = state.entries.map { it.name }.toSet(),
            onDismiss = { showNewDialog = false },
            onCreate = { path ->
                showNewDialog = false
                onNewFile(path)
            }
        )
    }

    val dialog = operationDialog
    if (dialog != null) {
        when (dialog.kind) {
            FileOperationKind.DELETE -> AlertDialog(
                onDismissRequest = { operationDialog = null },
                title = { Text("删除${if (dialog.isDirectory) "目录" else "文件"}？") },
                text = {
                    Text(
                        if (dialog.isDirectory) {
                            "将递归删除整个目录及其内容，不能撤销：\n${dialog.path}"
                        } else {
                            "将删除文件，不能撤销：\n${dialog.path}"
                        }
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        operationDialog = null
                        onDeleteEntry(dialog.path, dialog.isDirectory)
                    }) { Text("删除") }
                },
                dismissButton = { TextButton(onClick = { operationDialog = null }) { Text("取消") } }
            )
            else -> FileNameDialog(
                title = if (dialog.kind == FileOperationKind.NEW_DIR) "新建文件夹" else "重命名",
                initial = dialog.name,
                confirmLabel = if (dialog.kind == FileOperationKind.NEW_DIR) "创建" else "重命名",
                existingNames = state.entries.map { it.name }.toSet().let { names ->
                    if (dialog.kind == FileOperationKind.RENAME && dialog.name in names) names - dialog.name else names
                },
                onDismiss = { operationDialog = null },
                onConfirm = { newName ->
                    when (dialog.kind) {
                        FileOperationKind.NEW_DIR -> onCreateDirectory(editorJoin(state.pathInput, newName))
                        FileOperationKind.RENAME -> {
                            val parent = FilePathPolicy.parent(dialog.path) ?: state.pathInput
                            onRenameEntry(dialog.path, editorJoin(parent, newName))
                        }
                        else -> Unit
                    }
                    operationDialog = null
                }
            )
        }
    }
}

@Composable
private fun FileEntryRow(
    entry: FileDirEntry,
    path: String,
    onClick: () -> Unit,
    onOpenHex: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onCopyPath: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f).clickable(onClick = onClick)
                    .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(if (entry.isDirectory) "DIR" else "FILE", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(
                    entry.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (entry.isDirectory) "目录" else if (entry.sizeBytes != null) formatEditorSize(entry.sizeBytes) else "文件",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(painterResource(R.drawable.ic_more_horiz), contentDescription = "文件操作：${entry.name}")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (!entry.isDirectory) {
                        DropdownMenuItem(
                            text = { Text("十六进制") },
                            onClick = { menuOpen = false; onOpenHex() }
                        )
                    }
                    DropdownMenuItem(text = { Text("重命名") }, onClick = { menuOpen = false; onRename() })
                    DropdownMenuItem(text = { Text("删除") }, onClick = { menuOpen = false; onDelete() })
                    DropdownMenuItem(text = { Text("复制路径") }, onClick = { menuOpen = false; onCopyPath() })
                }
            }
        }
    }
}

@Composable
private fun FileNameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    existingNames: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.replace("\n", ""); error = null },
                    label = { Text("名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val clean = name.trim()
                error = when {
                    clean.isBlank() -> "请输入名称"
                    clean.contains('/') -> "名称不能包含 /"
                    clean == "." || clean == ".." -> "名称无效"
                    existingNames.contains(clean) -> "这个目录里已经有同名项"
                    else -> null
                }
                if (error == null) onConfirm(clean)
            }) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun NewFileDialog(
    directory: String,
    existingNames: Set<String>,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建文件") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("目录：$directory", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.replace("\n", ""); error = null },
                    label = { Text("文件名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val clean = name.trim()
                error = when {
                    clean.isBlank() -> "请输入文件名"
                    clean.contains('/') -> "文件名不能包含 /"
                    clean == "." || clean == ".." -> "文件名无效"
                    existingNames.contains(clean) -> "这个目录里已经有同名项"
                    else -> null
                }
                if (error == null) onCreate(editorJoin(directory, clean))
            }) { Text("创建并编辑") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun EditorPane(
    state: FileEditorUiState,
    onTextChange: (String) -> Unit,
    onSave: () -> Unit,
    onReload: () -> Unit,
    onClose: () -> Unit,
    onOpenHex: () -> Unit,
    modifier: Modifier = Modifier
) {
    val text = state.text
    val lineCount = remember(text) { if (text.isEmpty()) 0 else text.count { it == '\n' } + 1 }
    val byteCount = remember(text) { text.toByteArray(Charsets.UTF_8).size }
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(
            state.docPath.orEmpty(),
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (state.dirty) "● 未保存" else "已保存",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (state.dirty) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            Text(
                "$lineCount 行 · ${text.length} 字符 · ${byteCount} 字节",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(4.dp))
        if (state.docLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.message != null) MessageBanner(state.message, state.messageIsError)
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            enabled = !state.saving,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            placeholder = { Text("空文件") },
            modifier = Modifier.fillMaxWidth().weight(1f)
        )
        if (state.saving) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Button(onClick = onSave, enabled = !state.saving && !state.docLoading) { Text("保存") }
            OutlinedButton(onClick = onReload, enabled = !state.saving && !state.docLoading) { Text("重新载入") }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = onOpenHex,
                enabled = !state.dirty && !state.saving && !state.docLoading
            ) { Text("十六进制") }
            TextButton(onClick = onClose, enabled = !state.saving && !state.docLoading) { Text("文件列表") }
        }
        Text(
            "最多打开/保存 512 KB 的 UTF-8 文本；保存会直接写入目标路径。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private data class HexRowData(val offset: Int, val bytes: ByteArray)

private fun parseOffsetInput(text: String): Int? {
    val value = text.trim()
    val parsed = if (value.startsWith("0x", ignoreCase = true)) {
        value.substring(2).toLongOrNull(16)
    } else {
        value.toLongOrNull()
    }
    return parsed?.takeIf { it in 0..Int.MAX_VALUE }?.toInt()
}

private fun parseHexBytes(text: String): ByteArray? {
    val compact = text.trim()
        .replace("0x", "", ignoreCase = true)
        .replace(Regex("[\\s,:_-]"), "")
    if (compact.isEmpty() || compact.length % 2 != 0) return null
    if (!compact.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    return ByteArray(compact.length / 2) { i ->
        compact.substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
}

@Composable
private fun HexPane(
    state: FileEditorUiState,
    onClose: () -> Unit,
    onReload: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onGoto: (Int) -> Unit,
    onPatch: (Int, ByteArray) -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showGoto by remember { mutableStateOf(false) }
    var showPatch by remember { mutableStateOf(false) }
    val bytes = state.hexBytes
    val rows = remember(bytes, state.hexOffset) {
        if (bytes.isEmpty()) emptyList()
        else {
            val start = state.hexOffset.coerceIn(0, bytes.size - 1)
            val end = minOf(bytes.size, start + FileEditorViewModel.HEX_PAGE_BYTES)
            (start until end step FileEditorViewModel.HEX_ROW_BYTES).map { offset ->
                HexRowData(offset, bytes.copyOfRange(offset, minOf(offset + FileEditorViewModel.HEX_ROW_BYTES, end)))
            }
        }
    }

    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(
            state.hexPath.orEmpty(),
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (state.hexDirty) "● 未保存" else "只读查看",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (state.hexDirty) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.weight(1f))
            Text(
                if (bytes.isEmpty()) "0 字节"
                else "0x%08X - 0x%08X · %d 字节".format(
                    java.util.Locale.US, state.hexOffset, minOf(bytes.size, state.hexOffset + FileEditorViewModel.HEX_PAGE_BYTES) - 1, bytes.size
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (state.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.message != null) MessageBanner(state.message, state.messageIsError)
        if (bytes.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("空文件，没有可显示的字节。", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(rows, key = { it.offset }) { row ->
                    Text(
                        buildHexLine(row),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            lineHeight = 14.sp
                        ),
                        maxLines = 1,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                item { Spacer(Modifier.height(10.dp)) }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onPrev, enabled = state.hexOffset > 0) { Text("上一页") }
            TextButton(
                onClick = onNext,
                enabled = state.hexOffset + FileEditorViewModel.HEX_PAGE_BYTES < bytes.size
            ) { Text("下一页") }
            TextButton(onClick = { showGoto = true }) { Text("跳到偏移") }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            TextButton(
                onClick = { showPatch = true },
                enabled = bytes.isNotEmpty() && !state.saving
            ) { Text("写入字节") }
            Button(onClick = onSave, enabled = state.hexDirty && !state.saving) { Text("保存") }
            TextButton(onClick = onReload, enabled = !state.saving) { Text("重新载入") }
            TextButton(onClick = onClose, enabled = !state.saving) { Text("关闭") }
        }
        Text(
            "每行 8 字节；写入会覆盖原文件的对应位置。保存前只在内存中修改。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    if (showGoto) {
        GotoOffsetDialog(
            initial = state.hexOffset,
            maxOffset = (bytes.size - 1).coerceAtLeast(0),
            onDismiss = { showGoto = false },
            onConfirm = { offset ->
                showGoto = false
                onGoto(offset)
            }
        )
    }
    if (showPatch) {
        HexPatchDialog(
            defaultOffset = state.hexOffset,
            fileSize = bytes.size,
            onDismiss = { showPatch = false },
            onConfirm = { offset, data ->
                showPatch = false
                onPatch(offset, data)
            }
        )
    }
}

private fun buildHexLine(row: HexRowData): String {
    val hex = row.bytes.joinToString(" ") { "%02X".format(java.util.Locale.US, it.toInt() and 0xFF) }
        .padEnd(23, ' ')
    val ascii = row.bytes.joinToString("") { b ->
        val code = b.toInt() and 0xFF
        if (code in 32..126) code.toChar().toString() else "."
    }
    return "%08X  %s  %s".format(java.util.Locale.US, row.offset, hex, ascii)
}

@Composable
private fun GotoOffsetDialog(
    initial: Int,
    maxOffset: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    var text by remember { mutableStateOf(initial.toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("跳到偏移") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; error = null },
                    label = { Text("字节偏移（十进制或 0x 十六进制）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("有效范围：0 – $maxOffset", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val value = parseOffsetInput(text)
                if (value == null || value > maxOffset) error = "偏移无效或超出文件范围"
                else onConfirm(value)
            }) { Text("跳转") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun HexPatchDialog(
    defaultOffset: Int,
    fileSize: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int, ByteArray) -> Unit
) {
    var offsetText by remember { mutableStateOf(defaultOffset.toString()) }
    var dataText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("写入字节") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = offsetText,
                    onValueChange = { offsetText = it; error = null },
                    label = { Text("起始偏移（十进制或 0x 十六进制）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = dataText,
                    onValueChange = { dataText = it; error = null },
                    label = { Text("新的字节（如 90 90 00）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("文件大小：$fileSize 字节", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val offset = parseOffsetInput(offsetText)
                val data = parseHexBytes(dataText)
                error = when {
                    offset == null -> "偏移无效"
                    data == null -> "请输入偶数个十六进制字节，例如 90 90 00"
                    offset + data.size > fileSize -> "写入范围超出文件末尾"
                    data.size > 64 -> "一次最多写入 64 字节"
                    else -> null
                }
                if (error == null) onConfirm(offset!!, data!!)
            }) { Text("写入") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun MessageBanner(message: String, isError: Boolean) {
    Surface(
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
        )
    }
}

private fun formatEditorSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}
