package com.phonepilot.android.ui

import android.app.Application
import android.content.pm.PackageManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.phonepilot.android.PhonePilotApp
import com.phonepilot.android.files.FileDirEntry
import com.phonepilot.android.files.FileDirListing
import com.phonepilot.android.files.FileOutcome
import com.phonepilot.android.files.FilePathPolicy
import com.phonepilot.android.tools.FileArchiveTool
import com.phonepilot.android.tools.ToolContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile

enum class FmSortMode(val label: String) {
    NAME("名称"),
    SIZE("大小")
}

data class FmPaneState(
    val path: String = "/storage/emulated/0/Download",
    val pathInput: String = path,
    val entries: List<FileDirEntry> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    val selected: Set<String> = emptySet(),
    val query: String = "",
    val useRegex: Boolean = false,
    val sortMode: FmSortMode = FmSortMode.NAME,
    val sortAsc: Boolean = true,
    val history: List<String> = emptyList(),
    val forward: List<String> = emptyList()
)

data class FileManagerUiState(
    val panes: List<FmPaneState> = listOf(
        FmPaneState(path = "/storage/emulated/0/Download"),
        FmPaneState(path = "/data/local/tmp")
    ),
    val active: Int = 0,
    val bookmarks: List<String> = emptyList(),
    val message: String? = null,
    val messageIsError: Boolean = false,
    val busy: Boolean = false,
    val infoTitle: String? = null,
    val infoText: String? = null
)

class FileManagerViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val container = (application as PhonePilotApp).container
    private val _state = MutableStateFlow(FileManagerUiState())
    val state: StateFlow<FileManagerUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            container.settingsRepository.flow.collect { settings ->
                _state.update { it.copy(bookmarks = settings.fileBookmarks.sorted()) }
            }
        }
        loadPane(0, "/storage/emulated/0/Download", emptyList(), emptyList())
        loadPane(1, "/data/local/tmp", emptyList(), emptyList())
    }

    fun setActive(index: Int) {
        if (index in 0..1) _state.update { it.copy(active = index) }
    }

    fun setPathInput(index: Int, value: String) {
        updatePane(index) { it.copy(pathInput = value) }
    }

    fun navigate(index: Int, rawPath: String, recordHistory: Boolean = true) {
        val path = FilePathPolicy.normalize(rawPath.trim()) ?: run {
            message("路径必须是以 / 开头的绝对路径。", true)
            return
        }
        val pane = _state.value.panes[index]
        if (pane.loading) return
        val history = if (recordHistory && pane.path != path) (pane.history + pane.path).takeLast(50) else pane.history
        val forward = if (recordHistory) emptyList() else pane.forward
        _state.update { it.copy(message = null) }
        loadPane(index, path, history, forward)
    }

    fun goBack(index: Int) {
        val pane = _state.value.panes[index]
        if (pane.loading) return
        val prev = pane.history.lastOrNull() ?: return
        loadPane(index, prev, pane.history.dropLast(1), (pane.forward + pane.path).takeLast(50))
    }

    fun goForward(index: Int) {
        val pane = _state.value.panes[index]
        if (pane.loading) return
        val next = pane.forward.lastOrNull() ?: return
        loadPane(index, next, (pane.history + pane.path).takeLast(50), pane.forward.dropLast(1))
    }

    fun goParent(index: Int) {
        val pane = _state.value.panes[index]
        val parent = FilePathPolicy.parent(pane.path) ?: return
        navigate(index, parent)
    }

    fun refresh(index: Int) {
        val pane = _state.value.panes[index]
        if (pane.loading) return
        loadPane(index, pane.path, pane.history, pane.forward)
    }

    private fun loadPane(index: Int, path: String, history: List<String>, forward: List<String>) {
        _state.update { state ->
            state.copy(
                panes = state.panes.mapIndexed { i, p ->
                    if (i == index) p.copy(
                        path = path, pathInput = path, loading = true, loaded = false,
                        error = null, selected = emptySet(), history = history, forward = forward
                    ) else p
                }
            )
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { container.fileManager.listEntries(path, TIMEOUT_SECONDS) }
                    .getOrElse { FileDirListing(false, path, emptyList(), "列目录失败：${it.message}") }
            }
            _state.update { state ->
                state.copy(panes = state.panes.mapIndexed { i, p ->
                    if (i != index) p else if (result.ok) p.copy(
                        path = result.path, pathInput = result.path, entries = result.entries,
                        loading = false, loaded = true, error = null
                    ) else p.copy(
                        entries = emptyList(), loading = false, loaded = true, error = result.message
                    )
                })
            }
        }
    }

    fun setQuery(index: Int, value: String) = updatePane(index) { it.copy(query = value) }

    fun toggleRegex(index: Int) = updatePane(index) { it.copy(useRegex = !it.useRegex) }

    fun setSortMode(index: Int, mode: FmSortMode) = updatePane(index) { it.copy(sortMode = mode) }

    fun toggleSortAsc(index: Int) = updatePane(index) { it.copy(sortAsc = !it.sortAsc) }

    fun toggleSelected(index: Int, name: String) = updatePane(index) {
        it.copy(selected = if (name in it.selected) it.selected - name else it.selected + name)
    }

    fun selectAll(index: Int, names: List<String>) = updatePane(index) { it.copy(selected = it.selected + names) }

    fun clearSelection(index: Int) = updatePane(index) { it.copy(selected = emptySet()) }

    fun clearMessage() {
        _state.update { it.copy(message = null) }
    }

    fun dismissInfo() {
        _state.update { it.copy(infoTitle = null, infoText = null) }
    }

    fun toggleBookmark(path: String) {
        val current = _state.value.bookmarks.toSet()
        val next = if (path in current) current - path else current + path
        viewModelScope.launch {
            container.settingsRepository.update(fileBookmarks = next)
            _state.update { it.copy(bookmarks = next.sorted()) }
            message(if (path in next) "已添加书签：$path" else "已移除书签：$path", false)
        }
    }

    fun createDirectory(index: Int, name: String) {
        val clean = name.trim()
        if (clean.isBlank() || clean.contains('/')) {
            message("文件夹名不能为空或包含 /", true); return
        }
        val pane = _state.value.panes[index]
        val path = joinPath(pane.path, clean)
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { container.fileManager.mkdir(path, TIMEOUT_SECONDS) }
                    .getOrElse { FileOutcome(false, "创建目录失败：${it.message}") }
            }
            if (result.ok) {
                message("已创建目录：$path", false)
                refresh(index)
            } else message(result.message, true)
        }
    }

    fun renameEntry(index: Int, oldName: String, newName: String) {
        val clean = newName.trim()
        if (clean.isBlank() || clean.contains('/')) {
            message("名称不能为空或包含 /", true); return
        }
        if (clean == oldName) return
        val pane = _state.value.panes[index]
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    container.fileManager.move(
                        joinPath(pane.path, oldName), joinPath(pane.path, clean),
                        overwrite = false, createParents = false, timeoutSeconds = TIMEOUT_SECONDS
                    )
                }.getOrElse { FileOutcome(false, "重命名失败：${it.message}") }
            }
            if (result.ok) {
                message("已重命名为：$clean", false)
                refresh(index)
            } else message(result.message, true)
        }
    }

    fun batchRename(index: Int, find: String, replace: String, useRegex: Boolean) {
        if (find.isEmpty()) {
            message("查找内容不能为空", true); return
        }
        val pane = _state.value.panes[index]
        val items = pane.entries.filter { it.name in pane.selected }
        if (items.isEmpty()) return
        viewModelScope.launch {
            var ok = 0
            val errors = mutableListOf<String>()
            for (entry in items) {
                val newName = try {
                    if (useRegex) Regex(find).replace(entry.name, replace) else entry.name.replace(find, replace)
                } catch (e: Exception) {
                    message("正则无效：${e.message}", true); return@launch
                }
                if (newName == entry.name) continue
                if (newName.isBlank() || newName.contains('/')) {
                    errors += "${entry.name} → 非法新名称"; continue
                }
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        container.fileManager.move(
                            joinPath(pane.path, entry.name), joinPath(pane.path, newName),
                            overwrite = false, createParents = false, timeoutSeconds = TIMEOUT_SECONDS
                        )
                    }.getOrElse { FileOutcome(false, "重命名失败：${it.message}") }
                }
                if (result.ok) ok++ else errors += result.message
            }
            updatePane(index) { it.copy(selected = emptySet()) }
            message(
                "批量重命名完成：成功 $ok 项" + if (errors.isEmpty()) "" else "，失败 ${errors.size} 项：${errors.first()}",
                errors.isNotEmpty()
            )
            refresh(index)
        }
    }

    fun copySelectedToOther(index: Int) = transferSelected(index, isMove = false)

    fun moveSelectedToOther(index: Int) = transferSelected(index, isMove = true)

    private fun transferSelected(index: Int, isMove: Boolean) {
        val source = _state.value.panes[index]
        val target = _state.value.panes[1 - index]
        val items = source.entries.filter { it.name in source.selected }
        if (items.isEmpty()) return
        if (source.path == target.path) {
            message("目标面板就在当前目录，请切换另一个面板的目录。", true); return
        }
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            var ok = 0
            val errors = mutableListOf<String>()
            for (entry in items) {
                val src = joinPath(source.path, entry.name)
                val dst = joinPath(target.path, entry.name)
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (isMove) container.fileManager.move(
                            src, dst, overwrite = false, createParents = true, timeoutSeconds = TIMEOUT_SECONDS
                        ) else container.fileManager.copy(
                            src, dst, recursive = entry.isDirectory, overwrite = false,
                            createParents = true, timeoutSeconds = TIMEOUT_SECONDS
                        )
                    }.getOrElse { FileOutcome(false, "操作失败：${it.message}") }
                }
                if (result.ok) ok++ else errors += result.message
            }
            _state.update { it.copy(busy = false) }
            updatePane(index) { it.copy(selected = emptySet()) }
            message(
                (if (isMove) "移动" else "复制") + "完成：成功 $ok 项" +
                    if (errors.isEmpty()) "" else "，失败 ${errors.size} 项：${errors.first()}",
                errors.isNotEmpty()
            )
            refresh(index)
            refresh(1 - index)
        }
    }

    fun deleteSelected(index: Int, permanent: Boolean) =
        deleteEntries(index, _state.value.panes[index].selected, permanent)

    fun deleteEntries(index: Int, names: Set<String>, permanent: Boolean) {
        val pane = _state.value.panes[index]
        val items = pane.entries.filter { it.name in names }
        if (items.isEmpty()) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            var ok = 0
            val errors = mutableListOf<String>()
            val stamp = System.currentTimeMillis()
            items.forEachIndexed { itemIndex, entry ->
                val src = joinPath(pane.path, entry.name)
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (permanent) {
                            container.fileManager.delete(src, entry.isDirectory, TIMEOUT_SECONDS)
                        } else {
                            container.fileManager.move(
                                src, joinPath(TRASH_ROOT, "${stamp}_${itemIndex}_${entry.name}"),
                                overwrite = false, createParents = true, timeoutSeconds = TIMEOUT_SECONDS
                            )
                        }
                    }.getOrElse { FileOutcome(false, "删除失败：${it.message}") }
                }
                if (result.ok) ok++ else errors += result.message
            }
            _state.update { it.copy(busy = false) }
            updatePane(index) { it.copy(selected = emptySet()) }
            val summary = if (permanent) {
                "彻底删除 $ok 项" + (if (errors.isEmpty()) "" else "，失败 ${errors.size} 项：${errors.first()}")
            } else {
                "已移到回收站 $ok 项" + (if (errors.isEmpty()) "" else "，失败 ${errors.size} 项：${errors.first()}")
            }
            message(summary, errors.isNotEmpty())
            refresh(index)
        }
    }

    fun showProperties(index: Int, name: String) {
        val pane = _state.value.panes[index]
        val entry = pane.entries.firstOrNull { it.name == name } ?: return
        val path = joinPath(pane.path, name)
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                buildString {
                    append(container.fileManager.stat(path, TIMEOUT_SECONDS).message)
                    if (!entry.isDirectory) {
                        val sha = container.fileManager.sha256(path, TIMEOUT_SECONDS)
                        append("\n\nSHA-256：").append(sha ?: "计算失败")
                    }
                }
            }
            _state.update { it.copy(infoTitle = "属性：$name", infoText = text) }
        }
    }

    fun showArchiveList(index: Int, name: String) {
        val path = joinPath(_state.value.panes[index].path, name)
        viewModelScope.launch {
            val message = runArchiveTool("list", path, null)
            _state.update { it.copy(infoTitle = "压缩包：$name", infoText = message.take(20000)) }
        }
    }

    fun extractArchive(index: Int, name: String) {
        val pane = _state.value.panes[index]
        val path = joinPath(pane.path, name)
        val base = archiveBaseName(name)
        val output = joinPath(pane.path, if (base.isBlank()) "${name}_extracted" else base)
        viewModelScope.launch {
            val result = runArchiveTool("extract", path, output, overwrite = false)
            message(result, result.startsWith("失败"))
            refresh(index)
        }
    }

    private suspend fun runArchiveTool(
        action: String,
        input: String,
        output: String?,
        overwrite: Boolean = false
    ): String {
        val settings = container.settingsRepository.current()
        val ctx = ToolContext(container.services, settings, container.runtime)
        val obj = buildJsonObject {
            put("action", action)
            put("input", input)
            if (output != null) put("output", output)
            put("overwrite", overwrite)
        }
        val result = runCatching { FileArchiveTool().execute(obj, ctx) }
            .getOrElse { return "失败：${it.message}" }
        return if (result.ok) result.message else "失败：${result.message}"
    }

    fun showApkInfo(index: Int, name: String) {
        val path = joinPath(_state.value.panes[index].path, name)
        viewModelScope.launch {
            val work = File(app.cacheDir, "apk-inspect").apply { mkdirs() }
            val staged = File(work, "inspect-${UUID.randomUUID()}.apk")
            val text = withContext(Dispatchers.IO) {
                try {
                    val error = container.fileManager.stageFileToCache(path, staged, TIMEOUT_SECONDS)
                    if (error != null) "失败：$error" else inspectApkFile(staged)
                } finally {
                    staged.delete()
                }
            }
            _state.update { it.copy(infoTitle = "APK 信息：$name", infoText = text) }
        }
    }

    private fun inspectApkFile(file: File): String {
        val pm = app.packageManager
        val info = pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_META_DATA)
            ?: return "无法解析 APK：不是有效的 Android 安装包，或文件已损坏。"
        val ai = info.applicationInfo
        ai?.sourceDir = file.absolutePath
        ai?.publicSourceDir = file.absolutePath
        val label = runCatching { ai?.let { pm.getApplicationLabel(it).toString() } }.getOrNull().orEmpty()
        val versionCode = info.longVersionCode
        val perms = info.requestedPermissions?.toList().orEmpty()
        val abis = runCatching {
            ZipFile(file).use { zip ->
                zip.entries().asSequence().mapNotNull { e ->
                    val parts = e.name.split('/')
                    if (parts.size >= 3 && parts[0] == "lib") parts[1] else null
                }.toSortedSet().toList()
            }
        }.getOrDefault(emptyList())
        val sig = apkSignatureSha256(info)
        return buildString {
            append("名称：").append(label.ifBlank { "未知" }).append('\n')
            append("包名：").append(info.packageName).append('\n')
            append("版本：").append(info.versionName ?: "未知").append("（").append(versionCode).append("）\n")
            append("minSdk：").append(ai?.minSdkVersion).append(" · targetSdk：").append(ai?.targetSdkVersion).append('\n')
            append("APK 大小：").append(file.length()).append(" 字节\n")
            append("ABI：").append(abis.joinToString().ifBlank { "未发现" }).append('\n')
            append("权限：").append(perms.size).append(" 项")
            if (perms.isNotEmpty()) append('\n').append(perms.take(20).joinToString("\n") { "  - $it" })
            if (perms.size > 20) append("\n  …")
            append("\n签名 SHA-256：").append(sig ?: "无法读取签名")
        }
    }

    private fun apkSignatureSha256(info: android.content.pm.PackageInfo): String? {
        val signing = info.signingInfo ?: return null
        val signatures = if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
        val first = signatures?.firstOrNull() ?: return null
        return MessageDigest.getInstance("SHA-256").digest(first.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    private fun updatePane(index: Int, block: (FmPaneState) -> FmPaneState) {
        _state.update { state ->
            state.copy(panes = state.panes.mapIndexed { i, p -> if (i == index) block(p) else p })
        }
    }

    private fun message(text: String, isError: Boolean) {
        _state.update { it.copy(message = text, messageIsError = isError) }
    }

    private fun joinPath(directory: String, name: String): String =
        if (directory == "/") "/$name" else "${directory.trimEnd('/')}/$name"

    private fun archiveBaseName(name: String): String {
        val lower = name.lowercase(Locale.ROOT)
        val suffixes = listOf(".tar.gz", ".tar.bz2", ".tgz", ".zip", ".apk", ".tar", ".cpio", ".gz", ".xz", ".bz2")
        val suffix = suffixes.firstOrNull { lower.endsWith(it) } ?: return name
        return name.dropLast(suffix.length)
    }

    companion object {
        const val TRASH_ROOT = "/storage/emulated/0/.PhonePilotTrash"
        private const val TIMEOUT_SECONDS = 30
    }
}

fun visibleFmEntries(pane: FmPaneState): List<FileDirEntry> {
    val query = pane.query.trim()
    val filtered = if (query.isEmpty()) pane.entries else pane.entries.filter { entry ->
        if (pane.useRegex) runCatching { Regex(query, RegexOption.IGNORE_CASE).containsMatchIn(entry.name) }.getOrDefault(false)
        else entry.name.contains(query, ignoreCase = true)
    }
    val comparator = Comparator<FileDirEntry> { a, b ->
        if (a.isDirectory != b.isDirectory) return@Comparator if (a.isDirectory) -1 else 1
        val cmp = when (pane.sortMode) {
            FmSortMode.NAME -> a.name.lowercase(Locale.ROOT).compareTo(b.name.lowercase(Locale.ROOT))
            FmSortMode.SIZE -> (a.sizeBytes ?: -1L).compareTo(b.sizeBytes ?: -1L)
        }
        if (pane.sortAsc) cmp else -cmp
    }
    return filtered.sortedWith(comparator)
}
