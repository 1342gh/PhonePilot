package com.phonepilot.android.attachments

import com.phonepilot.android.util.Json
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Serializable
data class ChatAttachment(
    val id: String,
    /** image, video, or file. PDFs are kind=file with framePaths containing page previews. */
    val kind: String,
    val name: String,
    val mimeType: String? = null,
    val sizeBytes: Long = 0,
    /** App-private copy of the selected file. */
    val localPath: String,
    /** JPEG preview for images / first frame for videos / first page for PDFs. */
    val previewPath: String? = null,
    /** JPEG frames for videos (sampled) or PDF page previews. */
    val framePaths: List<String> = emptyList(),
    /** Text content for plain-text-like files, capped by AttachmentStore. */
    val textContent: String? = null,
    val durationMs: Long? = null,
    val width: Int? = null,
    val height: Int? = null
) {
    companion object {
        const val KIND_IMAGE = "image"
        const val KIND_VIDEO = "video"
        const val KIND_FILE = "file"
    }
}

object ChatAttachmentCodec {
    private val listSerializer = ListSerializer(ChatAttachment.serializer())

    fun encode(attachments: List<ChatAttachment>): String =
        Json.instance.encodeToString(listSerializer, attachments)

    fun decode(json: String?): List<ChatAttachment> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching { Json.instance.decodeFromString(listSerializer, json) }.getOrDefault(emptyList())
    }
}
