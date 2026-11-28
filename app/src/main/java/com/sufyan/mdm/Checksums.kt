package com.sufyan.mdm

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * File checksums for the details screen (comparison items A19/A20):
 * compute a finished file's MD5 / SHA-1 / SHA-256 / SHA-512 on demand and
 * compare against a hash the user pastes. Blocking I/O — call off the
 * main thread.
 */
object Checksums {

    val ALGORITHMS = listOf("MD5", "SHA-1", "SHA-256", "SHA-512")

    /** Lowercase hex digest of [file] under [algorithm] ("MD5", "SHA-256", …). */
    fun hash(file: File, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm)
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Normalise a pasted hash for comparison: lowercase hex only, tolerating
     * an `algo:` prefix ("sha256:ab12…"), spaces and colons between bytes.
     */
    fun normalize(pasted: String): String {
        var s = pasted.trim().lowercase()
        val colon = s.indexOf(':')
        if (colon in 1..10 && s.substring(0, colon).all { it.isLetterOrDigit() || it == '-' }) {
            // "sha256:…" style prefix — but a byte list "ab:cd:…" has 2-char groups.
            val head = s.substring(0, colon)
            if (head.length > 2) s = s.substring(colon + 1)
        }
        return s.filter { it in '0'..'9' || it in 'a'..'f' }
    }

    /** True when [pasted] names the same digest as [computedHex]. */
    fun matches(computedHex: String, pasted: String): Boolean {
        val n = normalize(pasted)
        return n.isNotEmpty() && n == computedHex.lowercase()
    }
}
