package com.sufyan.mdm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Feature Round: archive extraction — zip, tar, and the traversal guard (G1/G2). */
class ArchiveExtractorTest {

    @Test
    fun zipRoundTrip() {
        val dir = Files.createTempDirectory("mdm-zip-test").toFile()
        val zipFile = File(dir, "sample.zip")
        ZipOutputStream(zipFile.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("hello.txt"))
            zip.write("hello zip".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("sub/inner.bin"))
            zip.write(byteArrayOf(1, 2, 3))
            zip.closeEntry()
        }
        val result = ArchiveExtractor.extract(zipFile)
        assertTrue(result.message, result.ok)
        assertEquals(2, result.files)
        assertEquals("hello zip", File(result.outDir, "hello.txt").readText())
        assertEquals(3, File(result.outDir, "sub/inner.bin").length())
    }

    @Test
    fun zipTraversalEntryIsSkipped() {
        val dir = Files.createTempDirectory("mdm-zip-evil").toFile()
        val zipFile = File(dir, "evil.zip")
        ZipOutputStream(zipFile.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("../escape.txt"))
            zip.write("nope".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("ok.txt"))
            zip.write("fine".toByteArray())
            zip.closeEntry()
        }
        val result = ArchiveExtractor.extract(zipFile)
        assertTrue(result.message, result.ok)
        assertEquals(1, result.files)
        assertEquals(1, result.skipped)
        assertFalse(File(dir, "escape.txt").exists())
    }

    @Test
    fun tarRoundTrip() {
        val dir = Files.createTempDirectory("mdm-tar-test").toFile()
        val tarFile = File(dir, "sample.tar")
        val content = "hello tar".toByteArray()
        tarFile.outputStream().use { out ->
            out.write(tarHeader("docs/readme.txt", content.size.toLong(), '0'))
            out.write(content)
            out.write(ByteArray((512 - content.size % 512) % 512))
            out.write(ByteArray(1024)) // end-of-archive
        }
        val result = ArchiveExtractor.extract(tarFile)
        assertTrue(result.message, result.ok)
        assertEquals(1, result.files)
        assertEquals("hello tar", File(result.outDir, "docs/readme.txt").readText())
    }

    @Test
    fun kindsAreRecognised() {
        assertEquals("zip", ArchiveExtractor.kindOf("a.ZIP"))
        assertEquals("tar", ArchiveExtractor.kindOf("a.tar"))
        assertEquals("tar.gz", ArchiveExtractor.kindOf("a.tar.gz"))
        assertEquals("tar.gz", ArchiveExtractor.kindOf("a.tgz"))
        assertEquals("7z", ArchiveExtractor.kindOf("a.7z"))
        assertEquals(null, ArchiveExtractor.kindOf("a.pdf"))
        assertTrue(ArchiveExtractor.isSupportedArchive("a.tar.gz"))
        assertFalse(ArchiveExtractor.isSupportedArchive("a.7z"))
    }

    /** One minimal ustar header block (checksum field left blank-spaced). */
    private fun tarHeader(name: String, size: Long, type: Char): ByteArray {
        val block = ByteArray(512) { ' '.code.toByte() }
        fun put(offset: Int, text: String) {
            text.toByteArray(Charsets.UTF_8).copyInto(block, offset)
        }
        put(0, name)
        put(100, "0000644\u0000")
        put(108, "0000000\u0000")
        put(116, "0000000\u0000")
        put(124, size.toString(8).padStart(11, '0') + "\u0000")
        put(136, "00000000000\u0000")
        block[156] = type.code.toByte()
        put(257, "ustar\u0000")
        put(263, "00")
        // Checksum: sum of all bytes with the checksum field as spaces.
        block.fill(' '.code.toByte(), 148, 156)
        var sum = 0
        for (b in block) sum += b.toInt() and 0xFF
        put(148, sum.toString(8).padStart(6, '0') + "\u0000 ")
        return block
    }
}
