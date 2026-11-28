package com.sufyan.mdm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Feature Round: video format selection + yt-dlp format-list parsing (E3/E5). */
class VideoEngineTest {

    @Test
    fun selectorChoices() {
        // Quality caps unchanged from v1.0.1.
        assertEquals(
            "bv*[height<=720]+ba/b[height<=720]/bv*+ba/b",
            VideoEngine.formatSelector("720")
        )
        // An exact format id wins and asks for the best audio to merge.
        assertEquals(
            "137+ba/137/b",
            VideoEngine.selectorFor("137", audioOnly = false, quality = "720")
        )
        // Audio-only ignores the format id and the cap.
        assertEquals("ba/b", VideoEngine.selectorFor("137", audioOnly = true, quality = "best"))
        assertEquals(
            VideoEngine.formatSelector("360"),
            VideoEngine.selectorFor("", audioOnly = false, quality = "360")
        )
    }

    @Test
    fun formatListParsesAndSorts() {
        val json = """
            {"title":"Some Video","formats":[
              {"format_id":"140","ext":"m4a","vcodec":"none","acodec":"mp4a.40.2","filesize":3000000,"format_note":"medium"},
              {"format_id":"137","ext":"mp4","height":1080,"vcodec":"avc1.640028","acodec":"none","filesize":50000000,"format_note":"1080p"},
              {"format_id":"22","ext":"mp4","height":720,"vcodec":"avc1.64001F","acodec":"mp4a.40.2","filesize_approx":20000000,"format_note":"720p"}
            ]}
        """.trimIndent()
        val list = VideoEngine.parseFormats(json)
        assertTrue(list.ok)
        assertEquals("Some Video", list.title)
        assertEquals(3, list.formats.size)
        // Video first, tallest first: 137 (1080p) ahead of 22 (720p) ahead of audio.
        assertEquals("137", list.formats[0].id)
        assertEquals("22", list.formats[1].id)
        assertEquals(20000000L, list.formats[1].size)
        assertEquals("140", list.formats[2].id)
        assertTrue(list.formats[2].hasAudio && !list.formats[2].hasVideo)
    }
}
