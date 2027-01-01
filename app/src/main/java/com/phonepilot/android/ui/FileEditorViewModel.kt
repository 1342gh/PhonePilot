package com.phonepilot.android.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.phonepilot.android.PhonePilotApp
import com.phonepilot.android.files.FileDirEntry
import com.phonepilot.android.files.FileDirListing
import com.phonepilot.android.files.FileManager
import com.phonepilot.android.files.FileOutcome
import com.phonepilot.android.files.FilePathPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DEFAULT_EDITOR_DIR = "/sdcard/Download"

internal data class EditorParsedRead(val text: String? = null, val error: String? = null)

internal fun parseEditorReadOutcome(outcome: FileOutcome): EditorParsedRead {
    if (!outcome.ok) return EditorParsedRead(error = outcome.message)
    val message = outcome.message
    if (message.contains("编码：base64")) {
        return EditorParsedRead(error = "这是二进制或非 UTF-8 文本文件，编辑器不支持直接编辑。")
    }
    if (message.contains("已达到本次读取上限")) {
        return EditorParsedRead(error = "文件超过 512 KB，当前编辑器不会打开它。")
    }
    if (message.contains("读取到 0 字节")) return EditorParsedRead(text = "")
    val startMarker = "----- 内容开始 -----\n"
    val endMarker = "\n----- 内容结束 -----"
    val start = message.indexOf(startMarker)
    val end = message.lastIndexOf(endMarker)
    if (start < 0 || end < start + startMarker.length) {
        return EditorParsedRead(error = "读取结果格式异常，无法载入编辑器。")
    }
    return EditorParsedRead(text = message.substring(start + startMarker.length, end))
}

internal data class EditorParsedHex(val bytes: ByteArray? = null, val error: String? = null)

internal fun parseEditorHexOutcome(outcome: FileOutcome): EditorParsedHex {
    if (!outcome.ok) return EditorParsedHex(error = outcome.message)
    val message = outcome.message
    if (message.contains("已达到本次读取上限")) {
        return EditorParsedHex(error = "文件超过 512 KB，当前十六进制查看器不会打开它。")
    }
    if (message.contains("读取到 0 字节")) return EditorParsedHex(bytes = ByteArray(0))
    val startMarker = "----- base64 内容开始 -----\n"
    val endMarker = "\n----- base64 内容结束 -----"
    val start = message.indexOf(startMarker)
    val end = message.lastIndexOf(endMarker)
    if (start < 0 || end < start + startMarker.length) {
        return EditorParsedHex(error = "读取结果格式异常，无法载入十六进制查看器。")
    }
    return try {
        EditorParsedHex(bytes = java.util.Base64.getMimeDecoder()
            .decode(message.substring(start + startMarker.length, end)))
    } catch (e: IllegalArgumentException) {
        EditorParsedHex(error = "读取结果不是有效的 base64：${e.message}")
    }
}

data class FileEditorUiState(
    val pathInput: String = DEFAULT_EDITOR_DIR,
    val entries: List<FileDirEntry> = emptyList(),
    val entriesLoading: Boolean = false,
    val listingLoaded: Boolean = false,
    val docPath: String? = null,
    val text: String = "",
    val savedText: String = "",
    val docLoading: Boolean = false,
    val saving: Boolean = false,
    val message: String? = null,
    val messageIsError: Boolean = false,
    val hexPath: String? = null,
    val hexBytes: ByteArray = ByteArray(0),
    val hexOriginal: ByteArray = ByteArray(0),
    val hexOffset: Int = 0,
    val hexLoading: Boolean = false
) {
    val editing: Boolean get() = docPath != null
    val dirty: Boolean get() = editing && text != savedText
    val hexDirty: Boolean get() = hexPath != null && !hexBytes.contentEquals(hexOriginal)
}

/**
 * Plain-text file editor state. It uses the same FileManager backend as the agent (local file API
 * first, then Root/Shizuku), but is a manual user action and is not subject to AI permission mode.
 */
class FileEditorViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as PhonePilotApp).container
    private val _state = MutableStateFlow(FileEditorUiState())
    val state: StateFlow<FileEditorUiState> = _state.asStateFlow()

    init {
        browse(DEFAULT_EDITOR_DIR)
    }

    fun updatePathInput(value: String) {
        _state.update { it.copy(pathInput = value) }
    }

    fun browse(rawPath: String, announcement: String? = null) {
        val path = FilePathPolicy.normalize(rawPath.trim()) ?: run {
            _state.update { it.copy(message = "路径必须是以 / 开头的绝对路径。", messageIsError = true) }
            return
        }
        if (_state.value.entriesLoading) return
        _state.update {
            it.copy(
                pathInput = path,
                entriesLoading = true,
                listingLoaded = false,
                message = announcement,
                messageIsError = false
            )
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { container.fileManager.listEntries(path, EDITOR_TIMEOUT_SECONDS) }
                    .getOrElse { FileDirListing(false, path, emptyList(), "列目录失败：${it.message}") }
            }
            _state.update {
                if (result.ok) {
                    it.copy(
                        pathInput = result.path,
                        entries = result.entries,
                        entriesLoading = false,
                        listingLoaded = true,
                        message = announcement ?: it.message
                    )
                } else {
                    it.copy(
                        entries = emptyList(),
                        entriesLoading = false,
                        listingLoaded = true,
                        message = result.message,
                        messageIsError = true
                    )
                }
            }
        }
    }

    fun refreshDirectory() = browse(_state.value.pathInput)

    fun browseParent() {
        val parent = FilePathPolicy.parent(_state.value.pathInput) ?: return
        browse(parent)
    }

    fun createDirectory(rawPath: String) {
        val path = FilePathPolicy.normalize(rawPath.trim()) ?: return
        val currentDir = _state.value.pathInput
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { container.fileManager.mkdir(path, EDITOR_TIMEOUT_SECONDS) }
                    .getOrElse { FileOutcome(false, "创建目录失败：${it.message}") }
            }
            if (result.ok) browse(currentDir, "已创建目录：$path")
            else _state.update { it.copy(message = result.message, messageIsError = true) }
        }
    }

    fun renameEntry(oldPath: String, newPath: String) {
        val currentDir = _state.value.pathInput
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    container.fileManager.move(
                        oldPath, newPath, overwrite = false, createParents = false,
                        timeoutSeconds = EDITOR_TIMEOUT_SECONDS
                    )
                }.getOrElse { FileOutcome(false, "重命名失败：${it.message}") }
            }
            if (result.ok) browse(currentDir, "已重命名：$newPath")
            else _state.update { it.copy(message = result.message, messageIsError = true) }
        }
    }

    fun deleteEntry(path: String, isDirectory: Boolean) {
        val currentDir = _state.value.pathInput
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    container.fileManager.delete(path, isDirectory, EDITOR_TIMEOUT_SECONDS)
                }.getOrElse { FileOutcome(false, "删除失败：${it.message}") }
            }
            if (result.ok) browse(currentDir, "已删除：$path")
            else _state.update { it.copy(message = result.message, messageIsError = true) }
        }
    }

    fun openHex(rawPath: String) {
        val path = FilePathPolicy.normalize(rawPath.trim()) ?: run {
            _state.update { it.copy(message = "路径必须是以 / 开头的绝对路径。", messageIsError = true) }
            return
        }
        if (_state.value.hexLoading) return
        _state.update { it.copy(hexLoading = true, message = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    container.fileManager.read(
                        path, 0, MAX_EDITOR_BYTES + 1, "base64", EDITOR_TIMEOUT_SECONDS
                    )
                }.getOrElse { FileOutcome(false, "读取失败：${it.message}") }
            }
            val parsed = parseEditorHexOutcome(outcome)
            if (parsed.bytes != null) {
                _state.update {
                    it.copy(
                        hexPath = path,
                        hexBytes = parsed.bytes,
                        hexOriginal = parsed.bytes.copyOf(),
                        hexOffset = 0,
                        hexLoading = false,
                        message = null,
                        messageIsError = false
                    )
                }
            } else {
                _state.update {
                    it.copy(
                        hexLoading = false,
                        message = parsed.error ?: "无法打开十六进制查看器",
                        messageIsError = true
                    )
                }
            }
        }
    }

    fun hexPage(delta: Int) {
        val current = _state.value
        if (current.hexPath == null) return
        val maxStart = if (current.hexBytes.isEmpty()) 0 else ((current.hexBytes.size - 1) / HEX_PAGE_BYTES) * HEX_PAGE_BYTES
        _state.update {
            it.copy(hexOffset = (it.hexOffset + delta * HEX_PAGE_BYTES).coerceIn(0, maxStart))
        }
    }

    fun hexGoto(offset: Int) {
        val current = _state.value
        if (current.hexPath == null) return
        if (offset < 0 || (current.hexBytes.isNotEmpty() && offset >= current.hexBytes.size)) {
            _state.update { it.copy(message = "偏移超出文件范围。", messageIsError = true) }
            return
        }
        _state.update { it.copy(hexOffset = (offset / HEX_ROW_BYTES) * HEX_ROW_BYTES, message = null) }
    }

    fun hexPatch(offset: Int, replacement: ByteArray) {
        val current = _state.value
        if (current.hexPath == null) return
        if (replacement.isEmpty()) {
            _state.update { it.copy(message = "请输入至少一个字节。", messageIsError = true) }
            return
        }
        if (offset < 0 || offset + replacement.size > current.hexBytes.size) {
            _state.update { it.copy(message = "偏移超出文件范围。", messageIsError = true) }
            return
        }
        val copy = current.hexBytes.copyOf()
        replacement.copyInto(copy, offset)
        _state.update {
            it.copy(hexBytes = copy, message = "已修改 ${replacement.size} 字节，点“保存”写入磁盘。", messageIsError = false)
        }
    }

    fun hexSave() {
        val current = _state.value
        val path = current.hexPath ?: return
        if (current.saving) return
        val bytes = current.hexBytes.copyOf()
        _state.update { it.copy(saving = true, message = null) }
        viewModelScope.launch {
            var written = 0
            var error: FileOutcome? = null
            withContext(Dispatchers.IO) {
                if (bytes.isEmpty()) {
                    val result = runCatching {
                        container.fileManager.write(
                            path, bytes, append = false, createParents = true,
                            timeoutSeconds = EDITOR_TIMEOUT_SECONDS
                        )
                    }.getOrElse { FileOutcome(false, "写入失败：${it.message}") }
                    if (!result.ok) error = result
                } else {
                    while (written < bytes.size) {
                        val end = minOf(written + FileManager.MAX_WRITE_BYTES, bytes.size)
                        val result = runCatching {
                            container.fileManager.write(
                                path, bytes.copyOfRange(written, end), append = written > 0,
                                createParents = true, timeoutSeconds = EDITOR_TIMEOUT_SECONDS
                            )
                        }.getOrElse { FileOutcome(false, "写入失败：${it.message}") }
                        if (!result.ok) {
                            error = result
                            break
                        }
                        written = end
                    }
                }
            }
            val failure = error
            if (failure == null) {
                _state.update {
                    it.copy(
                        saving = false,
                        hexOriginal = bytes,
                        message = "已保存 ${bytes.size} 字节：$path",
                        messageIsError = false
                    )
                }
            } else {
                _state.update {
                    it.copy(
                        saving = false,
                        message = failure.message + if (written > 0) "（已写入 $written 字节，文件可能不完整）" else "",
                        messageIsError = true
                    )
                }
            }
        }
    }

    fun closeHex() {
        val returnPath = _state.value.docPath
        _state.update {
            it.copy(
                hexPath = null,
                hexBytes = ByteArray(0),
                hexOriginal = ByteArray(0),
                hexOffset = 0,
                message = null,
                messageIsError = false
            )
        }
        if (returnPath != null) openFile(returnPath)
    }

    fun reloadHex() {
        val path = _state.value.hexPath ?: return
        _state.update { it.copy(hexBytes = it.hexOriginal, message = null) }
        openHex(path)
    }

    fun openFile(rawPath: String) {
        val path = FilePathPolicy.normalize(rawPath.trim()) ?: run {
            _state.update { it.copy(message = "路径必须是以 / 开头的绝对路径。", messageIsError = true) }
            return
        }
        if (_state.value.docLoading) return
        _state.update { it.copy(docLoading = true, message = null) }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    container.fileManager.read(
                        path, 0, MAX_EDITOR_BYTES + 1, "text", EDITOR_TIMEOUT_SECONDS
                    )
                }.getOrElse { FileOutcome(false, "读取失败：${it.message}") }
            }
            val opened = parseEditorReadOutcome(outcome)
            if (opened.text != null) {
                _state.update {
                    it.copy(
                        docPath = path,
                        text = opened.text,
                        savedText = opened.text,
                        docLoading = false,
                        message = null,
                        messageIsError = false
                    )
                }
            } else {
                _state.update {
                    it.copy(
                        docLoading = false,
                        message = opened.error ?: "无法打开文件",
                        messageIsError = true
                    )
                }
            }
        }
    }

    fun newFile(rawPath: String) {
        val path = FilePathPolicy.normalize(rawPath.trim())
        if (path == null || path == "/" || rawPath.trim().endsWith("/")) {
            _state.update { it.copy(message = "请输入包含文件名的完整绝对路径。", messageIsError = true) }
            return
        }
        _state.update {
            it.copy(
                docPath = path,
                text = "",
                savedText = "",
                message = "新文档尚未写入磁盘，点“保存”后创建。",
                messageIsError = false
            )
        }
    }

    fun updateText(value: String) {
        _state.update { it.copy(text = value) }
    }

    fun save() {
        val current = _state.value
        val path = current.docPath ?: return
        if (current.saving) return
        val textSnapshot = current.text
        val bytes = textSnapshot.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_EDITOR_BYTES) {
            _state.update {
                it.copy(message = "文件内容超过 512 KB，当前编辑器不保存。", messageIsError = true)
            }
            return
        }
        _state.update { it.copy(saving = true, message = null) }
        viewModelScope.launch {
            var written = 0
            var error: FileOutcome? = null
            withContext(Dispatchers.IO) {
                if (bytes.isEmpty()) {
                    val result = runCatching {
                        container.fileManager.write(
                            path, bytes, append = false, createParents = true,
                            timeoutSeconds = EDITOR_TIMEOUT_SECONDS
                        )
                    }.getOrElse { FileOutcome(false, "写入失败：${it.message}") }
                    if (!result.ok) error = result
                } else {
                    while (written < bytes.size) {
                        val end = minOf(written + FileManager.MAX_WRITE_BYTES, bytes.size)
                        val result = runCatching {
                            container.fileManager.write(
                                path, bytes.copyOfRange(written, end), append = written > 0,
                                createParents = true, timeoutSeconds = EDITOR_TIMEOUT_SECONDS
                            )
                        }.getOrElse { FileOutcome(false, "写入失败：${it.message}") }
                        if (!result.ok) {
                            error = result
                            break
                        }
                        written = end
                    }
                }
            }
            val failure = error
            if (failure == null) {
                _state.update {
                    it.copy(
                        saving = false,
                        savedText = textSnapshot,
                        message = "已保存 ${bytes.size} 字节：$path",
                        messageIsError = false
                    )
                }
            } else {
                _state.update {
                    it.copy(
                        saving = false,
                        message = failure.message + if (written > 0) "（已写入 $written 字节，文件可能不完整）" else "",
                        messageIsError = true
                    )
                }
            }
        }
    }

    fun discardChanges() {
        _state.update { it.copy(text = it.savedText, message = null) }
    }

    fun reloadDocument() {
        val path = _state.value.docPath ?: return
        _state.update { it.copy(text = it.savedText, message = null) }
        openFile(path)
    }

    fun closeDocument() {
        _state.update {
            it.copy(
                docPath = null,
                text = "",
                savedText = "",
                message = null,
                messageIsError = false
            )
        }
    }

    companion object {
        const val MAX_EDITOR_BYTES = 512 * 1024
        private const val EDITOR_TIMEOUT_SECONDS = 30
        const val HEX_PAGE_BYTES = 4096
        const val HEX_ROW_BYTES = 8
    }
}
