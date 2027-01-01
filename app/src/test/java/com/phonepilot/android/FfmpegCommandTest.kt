package com.phonepilot.android

import com.phonepilot.android.tools.FfmpegOptions
import com.phonepilot.android.tools.buildFfmpegArgs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FfmpegCommandTest {

    @Test
    fun extractAudioUsesCopyOrTranscodesWithLame() {
        val copy = buildFfmpegArgs(
            "extract_audio", "/cache/input.mp4", "/cache/output.m4a",
            FfmpegOptions(audioCodec = "copy")
        )
        assertTrue(copy.containsAll(listOf("-y", "-i", "/cache/input.mp4", "-map", "0:a:0?", "-c:a", "copy")))
        assertFalse(copy.contains("-c:v"))

        val mp3 = buildFfmpegArgs(
            "extract_audio", "/cache/input.mp4", "/cache/output.mp3",
            FfmpegOptions(audioCodec = "mp3", bitrateKbps = 128)
        )
        assertTrue(mp3.containsAll(listOf("-c:a", "libmp3lame", "-b:a", "128k")))
        assertTrue(mp3.contains("-vn"))
    }

    @Test
    fun compressVideoBuildsH264BitrateScaleAndFaststart() {
        val args = buildFfmpegArgs(
            "compress_video", "/cache/input.mp4", "/cache/output.mp4",
            FfmpegOptions(videoBitrateKbps = 1000, maxWidth = 1280, bitrateKbps = 128)
        )
        assertTrue(args.containsAll(listOf("-c:v", "libopenh264", "-b:v", "1000k", "-pix_fmt", "yuv420p")))
        assertFalse(args.contains("preset"))
        assertTrue(args.containsAll(listOf("-c:a", "aac", "-b:a", "128k")))
        assertTrue(args.containsAll(listOf("-vf", "scale=min(iw\\,1280):-2")))
        assertTrue(args.containsAll(listOf("-movflags", "+faststart")))
        assertTrue(args.containsAll(listOf("-map", "0:v:0?", "-map", "0:a:0?")))
    }

    @Test
    fun thumbnailUsesTimeFrameAndTargetWidth() {
        val args = buildFfmpegArgs(
            "thumbnail", "/cache/input.mp4", "/cache/thumb.jpg",
            FfmpegOptions(timeSeconds = 1.5, width = 480)
        )
        assertTrue(args.containsAll(listOf("-ss", "1.500", "-frames:v", "1", "-vf", "scale=480:-2")))
        assertTrue(args.containsAll(listOf("-q:v", "2", "/cache/thumb.jpg")))
    }

    @Test
    fun copyCodecCannotBeScaled() {
        val thrown = runCatching {
            buildFfmpegArgs(
                "transcode", "/cache/in.mp4", "/cache/out.mp4",
                FfmpegOptions(videoCodec = "copy", audioCodec = "aac", maxWidth = 720)
            )
        }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
    }
}
