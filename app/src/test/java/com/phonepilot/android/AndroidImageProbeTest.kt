package com.phonepilot.android

import com.phonepilot.android.shell.withToolboxPath
import com.phonepilot.android.tools.KERNEL_COMPRESS_FORMATS
import com.phonepilot.android.tools.describeImage
import com.phonepilot.android.tools.ext4AutoSizeMb
import com.phonepilot.android.tools.extractKernelConfig
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidImageProbeTest {

    private fun le16(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xff).toByte()
        b[off + 1] = ((v ushr 8) and 0xff).toByte()
    }

    private fun le32(b: ByteArray, off: Int, v: Long) {
        for (i in 0..3) b[off + i] = ((v ushr (i * 8)) and 0xff).toByte()
    }

    private fun be32(b: ByteArray, off: Int, v: Long) {
        for (i in 0..3) b[off + i] = ((v ushr ((3 - i) * 8)) and 0xff).toByte()
    }

    private fun be64(b: ByteArray, off: Int, v: Long) {
        for (i in 0..7) b[off + i] = ((v ushr ((7 - i) * 8)) and 0xff).toByte()
    }

    @Test
    fun identifiesBootAndVendorBootHeaders() {
        val boot = ByteArray(64)
        "ANDROID!".toByteArray().copyInto(boot)
        le32(boot, 8, 123)
        le32(boot, 12, 456)
        le32(boot, 36, 4096)
        le32(boot, 40, 4)
        val info = describeImage(boot)
        assertEquals("boot", info.id)
        assertTrue(info.label.contains("v4"))
        assertTrue(info.detail.contains("kernel_size=123"))
        assertTrue(info.detail.contains("ramdisk_size=456"))
        assertTrue(info.hint.contains("boot_unpack"))

        val vendor = ByteArray(2084)
        "VNDRBOOT".toByteArray().copyInto(vendor)
        le32(vendor, 8, 4)
        le32(vendor, 24, 987)
        le32(vendor, 2080, 4321)
        val vb = describeImage(vendor)
        assertEquals("vendor_boot", vb.id)
        assertTrue(vb.detail.contains("vendor_ramdisk_size=987"))
        assertTrue(vb.detail.contains("dtb_size=4321"))
    }

    @Test
    fun identifiesSparseAndPayloadHeaders() {
        val sparse = ByteArray(32)
        le32(sparse, 0, 0xed26ff3a)
        le16(sparse, 4, 1)
        le16(sparse, 8, 28)
        le16(sparse, 10, 12)
        le32(sparse, 12, 4096)
        le32(sparse, 16, 3)
        le32(sparse, 20, 1)
        val sp = describeImage(sparse)
        assertEquals("sparse", sp.id)
        assertTrue(sp.detail.contains("raw_size=12288"))
        assertTrue(sp.hint.contains("sparse_to_raw"))

        val payload = ByteArray(24)
        "CrAU".toByteArray().copyInto(payload)
        be64(payload, 4, 2)
        be64(payload, 12, 4096)
        be32(payload, 20, 32)
        val p = describeImage(payload)
        assertEquals("payload", p.id)
        assertTrue(p.detail.contains("version=2"))
        assertTrue(p.detail.contains("manifest_size=4096"))
    }

    @Test
    fun identifiesSuperMetadataExt4ErofsAndF2fs() {
        val superImage = ByteArray(12296)
        le32(superImage, 4096, 0x616c4467)
        le32(superImage, 4136, 65536)
        le32(superImage, 4140, 3)
        le32(superImage, 4144, 4096)
        le32(superImage, 12288, 0x414c5030)
        le16(superImage, 12292, 10)
        le16(superImage, 12294, 2)
        val si = describeImage(superImage)
        assertEquals("super", si.id)
        assertTrue(si.detail.contains("metadata_version=10.2"))
        assertTrue(si.detail.contains("slots=3"))

        val ext4 = ByteArray(1082)
        le16(ext4, 1080, 0xef53)
        assertEquals("ext4", describeImage(ext4).id)

        val erofs = ByteArray(1028)
        le32(erofs, 1024, 0xe0f5e1e2)
        assertEquals("erofs", describeImage(erofs).id)
        assertTrue(describeImage(erofs).hint.contains("erofs_extract"))

        val f2fs = ByteArray(1028)
        le32(f2fs, 1024, 0xf2f52010)
        assertEquals("f2fs", describeImage(f2fs).id)
    }

    @Test
    fun identifiesKernelDtboAndGenericFormatsWithoutCrashing() {
        val kernel = ByteArray(64)
        "MZ".toByteArray().copyInto(kernel)
        "ARMd".toByteArray().copyInto(kernel, 56)
        assertEquals("arm64_kernel", describeImage(kernel).id)

        val dtbo = ByteArray(32)
        be32(dtbo, 0, 0xd7b7ab1e)
        be32(dtbo, 16, 5)
        assertTrue(describeImage(dtbo).detail.contains("entry_count=5"))

        val gzip = byteArrayOf(0x1f, 0x8b.toByte())
        assertEquals("gzip", describeImage(gzip).id)
        assertEquals("unknown", describeImage(ByteArray(0)).id)
        assertEquals("unknown", describeImage(ByteArray(3)).id)
    }

    @Test
    fun toolboxPathIsAppendedAfterSystemPath() {
        assertEquals("ls", withToolboxPath("ls", null))
        assertEquals("export PATH=\"\$PATH:/data/x y\"; ls", withToolboxPath("ls", "/data/x y"))
    }

    @Test
    fun kernelFormatsAreWhitelistedAndExt4AutoSizeIsConservative() {
        assertTrue("gzip" in KERNEL_COMPRESS_FORMATS)
        assertTrue("lz4_legacy" in KERNEL_COMPRESS_FORMATS)
        assertFalse("raw" in KERNEL_COMPRESS_FORMATS)
        assertEquals(16L, ext4AutoSizeMb(0))
        assertEquals(18L, ext4AutoSizeMb(1024))
        assertTrue(ext4AutoSizeMb(1024 * 1024) > 1024)
    }

    @Test
    fun kernelConfigExtractsItsGzipBlockAndRejectsGarbage() {
        val config = "# Linux/arm64 4.9.337 Kernel Configuration\nCONFIG_ARM64=y\nCONFIG_FOO=1\n".toByteArray()
        val gz = ByteArrayOutputStream()
        GZIPOutputStream(gz).use { it.write(config) }
        val compressed = gz.toByteArray()
        val data = ByteArray(32) + "IKCFG_ST".toByteArray() + compressed + "IKCFG_ED".toByteArray() + ByteArray(8)
        val extracted = extractKernelConfig(data)
        assertTrue(extracted != null)
        assertEquals(String(config), extracted!!.text)
        assertEquals(32, extracted.startOffset)
        assertEquals(compressed.size, extracted.compressedBytes)
        assertTrue(extractKernelConfig(ByteArray(64)) == null)
        assertTrue(extractKernelConfig("IKCFG_STnot-gzipIKCFG_ED".toByteArray()) == null)
    }
}
