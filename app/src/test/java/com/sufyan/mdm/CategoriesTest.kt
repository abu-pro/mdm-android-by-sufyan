package com.sufyan.mdm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Feature Round: category assignment by kind + file type (B1 mobile form). */
class CategoriesTest {

    private fun record(kind: String, name: String) = DownloadRecord(
        localId = "x",
        url = "https://example.com/f",
        destPath = "/tmp/$name",
        fileName = name,
        kind = kind
    )

    @Test
    fun kindsWinOverExtensions() {
        assertEquals(Categories.TORRENTS, Categories.of(record(DlKind.TORRENT, "linux.iso")))
        assertEquals(Categories.VIDEO, Categories.of(record(DlKind.VIDEO, "page")))
    }

    @Test
    fun extensionsMapToDesktopCategories() {
        assertEquals(Categories.COMPRESSED, Categories.of(record(DlKind.HTTP, "a.ZIP")))
        assertEquals(Categories.COMPRESSED, Categories.of(record(DlKind.HTTP, "a.tar.gz")))
        assertEquals(Categories.MUSIC, Categories.of(record(DlKind.HTTP, "song.flac")))
        assertEquals(Categories.DOCUMENTS, Categories.of(record(DlKind.HTTP, "paper.pdf")))
        assertEquals(Categories.PROGRAMS, Categories.of(record(DlKind.HTTP, "app.apk")))
        assertEquals(Categories.PROGRAMS, Categories.of(record(DlKind.HTTP, "model.gguf")))
        assertEquals(Categories.VIDEO, Categories.of(record(DlKind.HTTP, "clip.mkv")))
        assertEquals(Categories.IMAGES, Categories.of(record(DlKind.HTTP, "photo.webp")))
        assertEquals(Categories.GENERAL, Categories.of(record(DlKind.HTTP, "data.weird")))
        assertTrue(Categories.ALL.contains(Categories.of(record(DlKind.HTTP, "x.bin"))))
    }
}
