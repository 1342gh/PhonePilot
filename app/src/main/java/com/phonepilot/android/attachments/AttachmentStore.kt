package com.phonepilot.android.attachments

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.UUID

/**
 * Copies picked files into app-private storage and prepares previews/text/frames for the chat.
 * Images are resized to <=1024px JPEG; videos get a few sampled frames; PDFs get page renders;
 * text-like files are read as UTF-8 (capped).
 */
class AttachmentStore(private val context: Context) {

    companion object {
        const val MAX_ATTACHMENT_BYTES = 500L * 1024 * 1024
        const val MAX_TEXT_BYTES = 24 * 1024
        const val MAX_TEXT_CHARS = 20_000
        const val MAX_PDF_PAGES = 3
        const val MAX_VIDEO_FRAMES = 3
        private const val MAX_EDGE = 1024

        private val TEXT_EXTENSIONS = setOf(
            "txt", "md", "markdown", "json", "jsonl", "xml", "csv", "tsv", "log", "yaml", "yml",
            "ini", "conf", "cfg", "properties", "html", "htm", "css", "js", "ts", "jsx", "tsx",
            "kt", "kts", "java", "py", "sh", "bat", "sql", "toml", "gradle", "srt", "vtt"
        )
    }

    private val dir: File get() = File(context.filesDir, "chat_attachments").also { it.mkdirs() }

    /** May throw IllegalArgumentException / SecurityException; callers show the message. */
    suspend fun import(uri: Uri): ChatAttachment = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val rawName = queryDisplayName(resolver, uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "附件"
        val displayName = rawName.replace('\n', ' ').replace('\r', ' ').trim().take(200).ifBlank { "附件" }
        val mime = resolver.getType(uri) ?: mimeFromName(displayName)
        val id = UUID.randomUUID().toString()
        val ext = extensionFor(displayName, mime)
        val dest = File(dir, if (ext != null) "$id.$ext" else id)
        val knownSize = querySize(resolver, uri)
        if (knownSize != null && knownSize > MAX_ATTACHMENT_BYTES) {
            throw IllegalArgumentException("附件「$displayName」过大（超过 ${MAX_ATTACHMENT_BYTES / 1024 / 1024}MB）")
        }
        try {
            val input = resolver.openInputStream(uri)
                ?: throw IllegalArgumentException("无法读取附件：$displayName")
            input.use { copyLimited(it, dest) }
        } catch (e: Exception) {
            dest.delete()
            throw e
        }

        val kind = when {
            mime?.startsWith("image/") == true -> ChatAttachment.KIND_IMAGE
            mime?.startsWith("video/") == true -> ChatAttachment.KIND_VIDEO
            else -> ChatAttachment.KIND_FILE
        }
        val base = ChatAttachment(
            id = id,
            kind = kind,
            name = displayName,
            mimeType = mime,
            sizeBytes = dest.length(),
            localPath = dest.absolutePath
        )
        try {
            when {
                kind == ChatAttachment.KIND_IMAGE -> enrichImage(base)
                kind == ChatAttachment.KIND_VIDEO -> enrichVideo(base)
                isPdf(displayName, mime) -> enrichPdf(base)
                isText(displayName, mime) -> enrichText(base)
                else -> base
            }
        } catch (_: Exception) {
            // A preview/extraction failure must not lose the uploaded file; keep its metadata.
            base
        }
    }

    suspend fun delete(attachment: ChatAttachment) = withContext(Dispatchers.IO) {
        runCatching { File(attachment.localPath).delete() }
        attachment.previewPath?.let { runCatching { File(it).delete() } }
        attachment.framePaths.forEach { runCatching { File(it).delete() } }
        Unit
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        dir.deleteRecursively()
        dir.mkdirs()
        Unit
    }

    private fun copyLimited(input: InputStream, dest: File) {
        dest.parentFile?.mkdirs()
        var total = 0L
        val buffer = ByteArray(64 * 1024)
        FileOutputStream(dest).use { out ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > MAX_ATTACHMENT_BYTES) {
                    throw IllegalArgumentException("附件过大（超过 ${MAX_ATTACHMENT_BYTES / 1024 / 1024}MB）")
                }
                out.write(buffer, 0, n)
            }
        }
    }

    private fun enrichImage(base: ChatAttachment): ChatAttachment {
        val bitmap = decodeForVision(File(base.localPath)) ?: return base
        return try {
            val preview = File(dir, "${base.id}_preview.jpg")
            if (!saveJpeg(bitmap, preview)) return base
            base.copy(
                previewPath = preview.absolutePath,
                width = bitmap.width,
                height = bitmap.height
            )
        } finally {
            bitmap.recycle()
        }
    }

    private fun decodeForVision(file: File): Bitmap? {
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_EDGE * 2) sample *= 2
        val decoded = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample }
        ) ?: return null
        val largest = maxOf(decoded.width, decoded.height)
        if (largest <= MAX_EDGE) return decoded
        val scale = MAX_EDGE.toFloat() / largest
        val scaled = Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * scale).toInt().coerceAtLeast(1),
            (decoded.height * scale).toInt().coerceAtLeast(1),
            true
        )
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    private fun enrichVideo(base: ChatAttachment): ChatAttachment {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(base.localPath)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val fractions = listOf(0.12, 0.5, 0.88)
            val frames = ArrayList<String>()
            fractions.forEachIndexed { index, fraction ->
                val timeUs = if (durationMs != null && durationMs > 0) {
                    (durationMs * fraction * 1000.0).toLong()
                } else {
                    index * 1_000_000L
                }
                val frame = runCatching {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.getFrameAtTime(timeUs)
                }.getOrNull() ?: return@forEachIndexed
                val scaled = scaleBitmap(frame)
                val file = File(dir, "${base.id}_frame_$index.jpg")
                if (saveJpeg(scaled, file)) frames += file.absolutePath
                if (scaled !== frame) scaled.recycle()
                frame.recycle()
            }
            return base.copy(
                previewPath = frames.firstOrNull(),
                framePaths = frames,
                durationMs = durationMs,
                width = width,
                height = height
            )
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun enrichPdf(base: ChatAttachment): ChatAttachment {
        val file = File(base.localPath)
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        var renderer: PdfRenderer? = null
        try {
            renderer = PdfRenderer(pfd)
            val pages = minOf(renderer.pageCount, MAX_PDF_PAGES)
            val frames = ArrayList<String>()
            for (index in 0 until pages) {
                val page = renderer.openPage(index)
                try {
                    val width = MAX_EDGE
                    val height = (width.toLong() * page.height / page.width.coerceAtLeast(1)).toInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val frame = File(dir, "${base.id}_pdf_$index.jpg")
                    if (saveJpeg(bitmap, frame)) frames += frame.absolutePath
                    bitmap.recycle()
                } finally {
                    page.close()
                }
            }
            return base.copy(previewPath = frames.firstOrNull(), framePaths = frames)
        } finally {
            runCatching { renderer?.close() }
            runCatching { pfd.close() }
        }
    }

    private fun enrichText(base: ChatAttachment): ChatAttachment {
        val bytes = readUpTo(File(base.localPath), MAX_TEXT_BYTES)
        if (bytes.isEmpty()) return base.copy(textContent = "")
        if (bytes.any { it == 0.toByte() }) return base
        val raw = String(bytes, Charsets.UTF_8)
        val taken = raw.take(MAX_TEXT_CHARS)
        val truncated = File(base.localPath).length() > bytes.size || taken.length < raw.length
        val content = taken + if (truncated) "\n…（内容已截断）" else ""
        return base.copy(textContent = content)
    }

    private fun readUpTo(file: File, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        FileInputStream(file).use { input ->
            var remaining = limit
            while (remaining > 0) {
                val n = input.read(buffer, 0, minOf(buffer.size, remaining))
                if (n < 0) break
                out.write(buffer, 0, n)
                remaining -= n
            }
        }
        return out.toByteArray()
    }

    private fun scaleBitmap(source: Bitmap): Bitmap {
        val largest = maxOf(source.width, source.height)
        if (largest <= MAX_EDGE) return source
        val scale = MAX_EDGE.toFloat() / largest
        return Bitmap.createScaledBitmap(
            source,
            (source.width * scale).toInt().coerceAtLeast(1),
            (source.height * scale).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun saveJpeg(bitmap: Bitmap, file: File): Boolean = try {
        val ok = FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
        }
        if (!ok) file.delete()
        ok
    } catch (_: Exception) {
        file.delete()
        false
    }

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? {
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) cursor.getString(index) else null
                } else null
            }
        }.getOrNull()
    }

    private fun querySize(resolver: ContentResolver, uri: Uri): Long? {
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (index >= 0 && !cursor.isNull(index)) cursor.getLong(index) else null
                } else null
            }
        }.getOrNull()?.takeIf { it >= 0 }
    }

    private fun extensionFor(name: String, mime: String?): String? {
        val fromName = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (Regex("[a-z0-9]{1,10}").matches(fromName)) return fromName
        return when (mime) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "image/heic", "image/heif" -> "heic"
            "video/mp4" -> "mp4"
            "video/webm" -> "webm"
            "application/pdf" -> "pdf"
            "text/plain" -> "txt"
            else -> null
        }
    }

    private fun mimeFromName(name: String): String? = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "heic", "heif" -> "image/heif"
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "pdf" -> "application/pdf"
        "txt", "md", "csv", "log", "json", "xml", "yaml", "yml", "html", "css", "js", "kt", "java", "py", "sh", "sql" -> "text/plain"
        else -> null
    }

    private fun isPdf(name: String, mime: String?): Boolean =
        mime == "application/pdf" || name.substringAfterLast('.', "").equals("pdf", ignoreCase = true)

    private fun isText(name: String, mime: String?): Boolean {
        if (mime?.startsWith("text/") == true) return true
        if (mime == "application/json" || mime == "application/xml") return true
        return name.substringAfterLast('.', "").lowercase(Locale.ROOT) in TEXT_EXTENSIONS
    }
}
