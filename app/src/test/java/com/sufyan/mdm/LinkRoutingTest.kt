package com.sufyan.mdm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Fix Round 1 (FIX 6) routing rules: video pages and other page URLs go
 * to the yt-dlp engine; direct file links stay on the HTTP engine; an
 * HTML payload behind a page-like URL is recognised by the guard.
 */
class LinkRoutingTest {

    @Test
    fun videoHostsRouteToVideo() {
        for (u in listOf(
            "https://www.youtube.com/watch?v=JOqclt8F7WQ",
            "https://youtu.be/JOqclt8F7WQ",
            "https://vimeo.com/123456789",
            "https://www.tiktok.com/@user/video/7300000000000000000",
            "https://www.dailymotion.com/video/x8abcd",
            "https://www.instagram.com/reel/C1234567890/",
            "https://fb.watch/abcdef/",
            "https://www.twitch.tv/videos/1234567890",
            "https://soundcloud.com/artist/track"
        )) {
            assertEquals("expected VIDEO for $u", LinkRoute.VIDEO, LinkRouting.route(u))
            assertTrue("expected video host for $u", LinkRouting.isVideoHost(u))
        }
    }

    @Test
    fun directFileLinksStayOnHttp() {
        for (u in listOf(
            "https://example.com/files/archive.zip",
            "https://cdn.example.com/movie.mp4?token=abc",
            "https://github.com/owner/repo/releases/download/v1/app-release.apk",
            "https://example.com/docs/report.pdf",
            "https://example.com/song.flac",
            "https://example.com/photo.JPEG",
            "https://youtube.com/download/file.zip" // a file is a file, any host
        )) {
            assertEquals("expected HTTP for $u", LinkRoute.HTTP, LinkRouting.route(u))
        }
    }

    @Test
    fun genericPagesRouteToVideo() {
        // No file extension and not a known host: yt-dlp is the authority.
        for (u in listOf(
            "https://example.com/watch/12345",
            "https://some-site.example/videos/episode-9",
            "https://example.com/",
            "https://news.example/article-about-a-video"
        )) {
            assertEquals("expected VIDEO for $u", LinkRoute.VIDEO, LinkRouting.route(u))
        }
    }

    @Test
    fun webPageSniffing() {
        val html = File.createTempFile("page", ".bin").apply {
            writeText("<!DOCTYPE html>\n<html><head><title>x</title></head></html>")
            deleteOnExit()
        }
        assertTrue(LinkRouting.isWebPageFile(html))

        val htmlNoDoctype = File.createTempFile("page2", ".bin").apply {
            writeText("  \n<html lang=\"en\"><body>hi</body></html>")
            deleteOnExit()
        }
        assertTrue(LinkRouting.isWebPageFile(htmlNoDoctype))

        val binary = File.createTempFile("data", ".bin").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3, 4)) // ZIP magic
            deleteOnExit()
        }
        assertFalse(LinkRouting.isWebPageFile(binary))
    }

    @Test
    fun extensionChecks() {
        assertTrue(LinkRouting.hasDirectFileExtension("https://a.b/c/file.MP4"))
        assertFalse(LinkRouting.hasDirectFileExtension("https://a.b/watch?v=1"))
        assertFalse(LinkRouting.hasDirectFileExtension("https://a.b/page.html"))
        assertFalse(LinkRouting.hasDirectFileExtension("https://a.b/get.php?id=3"))
        assertEquals("mp4", LinkRouting.extensionOf("movie.MP4"))
        assertEquals("", LinkRouting.extensionOf("noext"))
    }
}
