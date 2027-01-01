package com.phonepilot.android

import com.phonepilot.android.attachments.AttachmentPayloadBuilder
import com.phonepilot.android.attachments.ChatAttachment
import com.phonepilot.android.attachments.ChatAttachmentCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AttachmentTests {

    @Test
    fun codecRoundTripAndInvalidJson() {
        val attachments = listOf(
            ChatAttachment(
                id = "a1", kind = ChatAttachment.KIND_IMAGE, name = "pic.jpg", mimeType = "image/jpeg",
                sizeBytes = 123, localPath = "/tmp/a1.jpg", previewPath = "/tmp/a1_preview.jpg", width = 10, height = 20
            ),
            ChatAttachment(
                id = "a2", kind = ChatAttachment.KIND_FILE, name = "note.txt", textContent = "hello",
                localPath = "/tmp/a2.txt"
            )
        )
        val encoded = ChatAttachmentCodec.encode(attachments)
        assertEquals(attachments, ChatAttachmentCodec.decode(encoded))
        assertTrue(ChatAttachmentCodec.decode("not json").isEmpty())
        assertTrue(ChatAttachmentCodec.decode(null).isEmpty())
    }

    @Test
    fun payloadRespectsImageBudgetAndTruncatesText() {
        val dir = Files.createTempDirectory("phonepilot-payload-test").toFile()
        try {
            val img = File(dir, "i.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val frames = (0..2).map { i ->
                File(dir, "f$i.jpg").apply { writeBytes(byteArrayOf(i.toByte(), 9)) }
            }
            val attachments = listOf(
                ChatAttachment(
                    id = "img", kind = ChatAttachment.KIND_IMAGE, name = "照片.jpg",
                    localPath = img.absolutePath, previewPath = img.absolutePath
                ),
                ChatAttachment(
                    id = "vid", kind = ChatAttachment.KIND_VIDEO, name = "clip.mp4",
                    localPath = "/missing/clip.mp4", framePaths = frames.map { it.absolutePath },
                    durationMs = 12000
                ),
                ChatAttachment(
                    id = "txt", kind = ChatAttachment.KIND_FILE, name = "long.txt",
                    localPath = "/missing/long.txt", textContent = "abcdefghij".repeat(20)
                )
            )
            val p = AttachmentPayloadBuilder.buildBlocking(attachments, imageBudget = 2, textCharLimit = 30)
            assertEquals(2, p.images.size)
            assertTrue(p.images.all { it.startsWith("data:image/jpeg;base64,") })
            assertTrue(p.contextText.contains("照片.jpg"))
            assertTrue(p.contextText.contains("clip.mp4"))
            assertTrue(p.contextText.contains("另有 2 张图片/帧未随本次上下文发送"))
            assertTrue(p.contextText.contains("abcdefghij".repeat(3)))
            assertFalse(p.contextText.contains("abcdefghij".repeat(4)))
            assertTrue(p.contextText.contains("内容已截断"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun emptyAttachmentsProduceNoPayload() {
        val p = AttachmentPayloadBuilder.buildBlocking(emptyList(), 8, 100)
        assertEquals("", p.contextText)
        assertTrue(p.images.isEmpty())
    }
}
