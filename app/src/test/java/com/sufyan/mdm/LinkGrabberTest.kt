package com.sufyan.mdm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Feature Round: link grabber extraction + free-text URL finding (D2/D4). */
class LinkGrabberTest {

    @Test
    fun extractsResolvesAndDedupes() {
        val html = """
            <html><body>
            <a href="files/report.pdf">Report</a>
            <a href="/abs/video.mp4">Video</a>
            <a href="https://cdn.example.com/a.zip">Zip</a>
            <a href="files/report.pdf">Same report again</a>
            <a href="#section">Anchor</a>
            <a href="mailto:a@b.c">Mail</a>
            <a href="javascript:void(0)">JS</a>
            <img src='img/pic.jpg'>
            </body></html>
        """.trimIndent()
        val links = LinkGrabber.extractLinks(html, "https://example.com/dir/page.html")
        val urls = links.map { it.url }
        assertEquals(
            listOf(
                "https://example.com/dir/files/report.pdf",
                "https://example.com/abs/video.mp4",
                "https://cdn.example.com/a.zip",
                "https://example.com/dir/img/pic.jpg"
            ),
            urls
        )
        assertEquals("report.pdf", links[0].name)
    }

    @Test
    fun extractUrlsFindsLinksInPastedText() {
        val text = """
            Get https://example.com/a.zip and
            http://mirror.example.org/b.iso.
            magnet:?xt=urn:btih:0123456789abcdef
            https://example.com/a.zip
        """.trimIndent()
        val urls = LinkGrabber.extractUrls(text)
        assertEquals(3, urls.size)
        assertTrue(urls.contains("https://example.com/a.zip"))
        assertTrue(urls.contains("http://mirror.example.org/b.iso"))
        assertTrue(urls.any { it.startsWith("magnet:?") })
    }

    @Test
    fun emptyPageGivesNoLinks() {
        assertTrue(LinkGrabber.extractLinks("<html></html>", "https://x.example/").isEmpty())
    }
}
