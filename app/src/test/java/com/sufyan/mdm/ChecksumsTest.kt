package com.sufyan.mdm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Feature Round: checksum computation + pasted-hash matching (A19). */
class ChecksumsTest {

    @Test
    fun knownDigests() {
        val dir = Files.createTempDirectory("mdm-hash-test").toFile()
        val f = File(dir, "hello.txt")
        f.writeText("hello")
        assertEquals(
            "5d41402abc4b2a76b9719d911017c592",
            Checksums.hash(f, "MD5")
        )
        assertEquals(
            "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824",
            Checksums.hash(f, "SHA-256")
        )
    }

    @Test
    fun pastedFormsMatch() {
        val hex = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"
        assertTrue(Checksums.matches(hex, hex.uppercase()))
        assertTrue(Checksums.matches(hex, "sha256:$hex"))
        assertTrue(Checksums.matches(hex, "  $hex  "))
        assertFalse(Checksums.matches(hex, "0cf24dba"))
        assertFalse(Checksums.matches(hex, ""))
    }
}
