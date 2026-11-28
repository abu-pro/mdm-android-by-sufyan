package com.sufyan.mdm

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/**
 * Archive extraction for completed downloads (comparison items G1/G2):
 * ZIP via the JDK, TAR and TAR.GZ via a small built-in ustar reader.
 * 7z is NOT supported — no 7z library is bundled with the app, and adding
 * one (e.g. a JNI 7-Zip build) is out of this round's reach; the UI says
 * so instead of failing silently.
 *
 * Every entry path is checked against the destination directory: an entry
 * that would escape it (`../`, absolute paths) is skipped and counted.
 */
object ArchiveExtractor {

    data class Result(
        val ok: Boolean,
        val message: String,
        val outDir: File? = null,
        val files: Int = 0,
        val skipped: Int = 0
    )

    private val TAR_NAMES = Regex(""".*\.tar$""")
    private val TGZ_NAMES = Regex(""".*\.(tar\.gz|tgz)$""")

    fun kindOf(fileName: String): String? {
        val n = fileName.lowercase()
        return when {
            n.endsWith(".zip") -> "zip"
            TGZ_NAMES.matches(n) -> "tar.gz"
            TAR_NAMES.matches(n) -> "tar"
            n.endsWith(".7z") -> "7z"
            else -> null
        }
    }

    fun isSupportedArchive(fileName: String): Boolean =
        kindOf(fileName) in setOf("zip", "tar", "tar.gz")

    /**
     * Extract [file] into a sibling folder named after the archive
     * (without its archive extension). Blocking — call off the main thread.
     */
    fun extract(file: File): Result {
        if (!file.isFile) return Result(false, "File no longer exists")
        val kind = kindOf(file.name)
            ?: return Result(false, "Not an archive MDM can extract (zip, tar, tar.gz)")
        if (kind == "7z") {
            return Result(false, "7z extraction isn't supported in the app yet — the file itself downloaded fine.")
        }
        val base = when (kind) {
            "tar.gz" -> file.name.dropLast(if (file.name.lowercase().endsWith(".tgz")) 4 else 7)
            "tar" -> file.name.dropLast(4)
            else -> file.name.dropLast(4) // .zip
        }.ifBlank { "archive" }
        val outDir = File(file.parentFile, base)
        return try {
            outDir.mkdirs()
            val counts = when (kind) {
                "zip" -> extractZip(file, outDir)
                "tar.gz" -> extractTar(GZIPInputStream(BufferedInputStream(FileInputStream(file))), outDir)
                else -> extractTar(BufferedInputStream(FileInputStream(file)), outDir)
            }
            if (counts.first == 0 && counts.second == 0) {
                Result(false, "The archive appears to be empty", outDir)
            } else {
                Result(
                    true,
                    "Extracted ${counts.first} file(s) to ${outDir.name}/" +
                        if (counts.second > 0) " (${counts.second} unsafe entries skipped)" else "",
                    outDir, counts.first, counts.second
                )
            }
        } catch (e: Exception) {
            Result(false, "Extraction failed: ${e.message ?: "corrupt archive"}", outDir)
        }
    }

    /** (files written, entries skipped as unsafe) */
    private fun extractZip(file: File, outDir: File): Pair<Int, Int> {
        var written = 0
        var skipped = 0
        ZipInputStream(BufferedInputStream(FileInputStream(file))).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val target = safeTarget(outDir, entry.name)
                if (target == null) {
                    skipped++
                } else if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { zip.copyTo(it) }
                    written++
                }
                zip.closeEntry()
            }
        }
        return written to skipped
    }

    /**
     * Minimal ustar reader: 512-byte header blocks, octal sizes, regular
     * files and directories; GNU long names ('L') and pax path headers
     * ('x' with a `path=` record) are honoured, other entry types skipped.
     */
    internal fun extractTar(input: InputStream, outDir: File): Pair<Int, Int> {
        var written = 0
        var skipped = 0
        val header = ByteArray(512)
        var longName: String? = null
        while (true) {
            if (!readFully(input, header)) break
            if (header.all { it == 0.toByte() }) break // end-of-archive marker
            var name = cString(header, 0, 100)
            val prefix = cString(header, 345, 155)
            if (prefix.isNotEmpty()) name = "$prefix/$name"
            val size = parseOctal(header, 124, 12)
            val type = header[156].toInt().toChar()
            when (type) {
                'L' -> { // GNU long name: the data block is the next entry's name
                    val data = ByteArray(size.toInt())
                    readFully(input, data)
                    longName = String(data, Charsets.UTF_8).trimEnd('\u0000')
                    skipBlocks(input, size)
                }
                'x', 'g' -> { // pax extended header: may carry path=
                    val data = ByteArray(size.toInt())
                    readFully(input, data)
                    if (type == 'x') {
                        parsePaxPath(String(data, Charsets.UTF_8))?.let { longName = it }
                    }
                    skipBlocks(input, size)
                }
                '0', '\u0000' -> {
                    val entryName = longName ?: name
                    longName = null
                    val target = safeTarget(outDir, entryName)
                    if (target == null) {
                        skipped++
                        skipBytes(input, size)
                        skipBlocks(input, size)
                    } else {
                        target.parentFile?.mkdirs()
                        target.outputStream().use { out ->
                            copyBytes(input, out, size)
                        }
                        skipBlocks(input, size)
                        written++
                    }
                }
                '5' -> {
                    val entryName = longName ?: name
                    longName = null
                    safeTarget(outDir, entryName)?.mkdirs() ?: skipped++
                    skipBytes(input, size)
                    skipBlocks(input, size)
                }
                else -> { // links, devices, …: not extracted on a phone
                    longName = null
                    skipped++
                    skipBytes(input, size)
                    skipBlocks(input, size)
                }
            }
        }
        return written to skipped
    }

    /** The file [entryName] would land in, or null if it escapes [outDir]. */
    internal fun safeTarget(outDir: File, entryName: String): File? {
        val clean = entryName.replace('\\', '/').trim()
        if (clean.isEmpty() || clean.startsWith("/") || clean.contains(':')) return null
        val target = File(outDir, clean)
        val canonicalOut = outDir.canonicalPath
        val canonicalTarget = target.canonicalPath
        return if (canonicalTarget == canonicalOut ||
            canonicalTarget.startsWith(canonicalOut + File.separator)
        ) {
            target
        } else {
            null
        }
    }

    private fun cString(block: ByteArray, offset: Int, length: Int): String {
        var end = offset
        val limit = offset + length
        while (end < limit && block[end] != 0.toByte()) end++
        return String(block, offset, end - offset, Charsets.UTF_8).trim()
    }

    private fun parseOctal(block: ByteArray, offset: Int, length: Int): Long {
        val text = cString(block, offset, length).trim()
        if (text.isEmpty()) return 0L
        // GNU base-256 size encoding (high bit of the first byte set).
        if (block[offset].toInt() and 0x80 != 0) {
            var value = (block[offset].toInt() and 0x7F).toLong()
            for (i in offset + 1 until offset + length) {
                value = (value shl 8) or (block[i].toInt() and 0xFF).toLong()
            }
            return value
        }
        return text.toLongOrNull(8) ?: 0L
    }

    private fun parsePaxPath(data: String): String? {
        // Records look like "30 path=some/name\n".
        for (record in data.split('\n')) {
            val eq = record.indexOf(" path=")
            if (eq > 0) return record.substring(eq + 6)
        }
        return null
    }

    /** Read exactly [buf].size bytes; false on EOF before the buffer filled. */
    private fun readFully(input: InputStream, buf: ByteArray): Boolean {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n < 0) return false
            off += n
        }
        return true
    }

    /** Skip the padding that rounds [size] up to a whole 512-byte block. */
    private fun skipBlocks(input: InputStream, size: Long) {
        val pad = (512 - (size % 512)) % 512
        if (pad > 0) skipBytes(input, pad)
    }

    private fun skipBytes(input: InputStream, count: Long) {
        var left = count
        val buf = ByteArray(8192)
        while (left > 0) {
            val n = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
            if (n < 0) break
            left -= n
        }
    }

    private fun copyBytes(input: InputStream, out: java.io.OutputStream, count: Long) {
        var left = count
        val buf = ByteArray(8192)
        while (left > 0) {
            val n = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
            if (n < 0) break
            out.write(buf, 0, n)
            left -= n
        }
    }
}
