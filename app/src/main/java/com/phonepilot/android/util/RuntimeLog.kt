package com.phonepilot.android.util

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Serializable
data class RuntimeLogEntry(
    val timestamp: Long,
    val level: String,
    val tag: String,
    val message: String
) {
    fun displayTime(): String =
        SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()).format(Date(timestamp))
}

/**
 * Small persistent in-app log for model/automation diagnostics. It intentionally does not record
 * prompts, command arguments that may contain secrets, or API keys. The latest entries are kept
 * both in memory (for the log screen) and in filesDir/logs/runtime.log across restarts.
 */
object RuntimeLog {
    private const val MAX_ENTRIES = 500
    private const val MAX_FILE_BYTES = 512L * 1024L
    private const val LOGCAT_TAG = "AI控制台日志"
    private val lock = Any()
    private val buffer = ArrayDeque<RuntimeLogEntry>()
    private val _entries = MutableStateFlow<List<RuntimeLogEntry>>(emptyList())
    val entries: StateFlow<List<RuntimeLogEntry>> = _entries.asStateFlow()
    private var file: File? = null

    fun initialize(context: Context) {
        synchronized(lock) {
            if (file != null) return
            val target = File(context.filesDir, "logs/runtime.log")
            target.parentFile?.mkdirs()
            file = target
            buffer.clear()
            if (target.isFile) {
                target.readLines().takeLast(MAX_ENTRIES).forEach { line ->
                    runCatching {
                        Json.instance.decodeFromString(RuntimeLogEntry.serializer(), line)
                    }.getOrNull()?.let { buffer.addLast(it) }
                }
            }
            _entries.value = buffer.toList()
        }
        info("APP", "日志系统启动")
    }

    fun info(tag: String, message: String) = write("INFO", tag, message)
    fun warn(tag: String, message: String) = write("WARN", tag, message)

    fun error(tag: String, message: String, throwable: Throwable? = null) {
        write("ERROR", tag, message, throwable)
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _entries.value = emptyList()
            runCatching { file?.writeText("") }
        }
    }

    private fun write(level: String, tag: String, message: String, throwable: Throwable? = null) {
        val body = buildString {
            append(message.trim().take(8000))
            if (throwable != null) {
                append('\n').append(throwable.javaClass.name).append(": ")
                    .append(throwable.message.orEmpty().take(1500))
                throwable.stackTrace.take(8).forEach { append("\n  at ").append(it) }
                var cause = throwable.cause
                var depth = 0
                while (cause != null && cause !== throwable && depth < 4) {
                    append("\nCaused by: ").append(cause.javaClass.name).append(": ")
                        .append(cause.message.orEmpty().take(1000))
                    cause = cause.cause
                    depth++
                }
            }
        }.take(12000)
        val entry = RuntimeLogEntry(
            timestamp = System.currentTimeMillis(),
            level = level,
            tag = tag.take(40),
            message = body
        )
        synchronized(lock) {
            buffer.addLast(entry)
            while (buffer.size > MAX_ENTRIES) buffer.removeFirst()
            _entries.value = buffer.toList()
            runCatching {
                file?.let { logFile ->
                    logFile.appendText(
                        Json.instance.encodeToString(RuntimeLogEntry.serializer(), entry) + "\n"
                    )
                    if (logFile.length() > MAX_FILE_BYTES) {
                        val kept = logFile.readLines().takeLast(MAX_ENTRIES / 2)
                        logFile.writeText(kept.joinToString("\n", postfix = "\n"))
                    }
                }
            }
        }
        val text = "$level/$tag: ${message.replace('\n', ' ').take(600)}"
        if (level == "ERROR") Log.e(LOGCAT_TAG, text) else Log.i(LOGCAT_TAG, text)
    }
}
