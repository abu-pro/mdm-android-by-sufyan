package com.sufyan.mdm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Feature Round: the Add dialog's Advanced fields → bridge headersJson (J1/J2). */
class HeadersTest {

    @Test
    fun emptyFieldsGiveEmptyJson() {
        assertEquals("", Headers.build())
        assertEquals("", Headers.build(referer = "  ", extraLines = "\n\n"))
    }

    @Test
    fun dedicatedFieldsLandUnderCanonicalNames() {
        val json = Headers.build(
            referer = "https://example.com/page",
            userAgent = "MyBrowser/1.0",
            cookie = "session=abc"
        )
        val parsed = Headers.parse(json)
        assertEquals("https://example.com/page", parsed["Referer"])
        assertEquals("MyBrowser/1.0", parsed["User-Agent"])
        assertEquals("session=abc", parsed["Cookie"])
    }

    @Test
    fun extraLinesParseAndBadLinesAreSkipped() {
        val json = Headers.build(
            extraLines = "X-Token: s3cret\nno colon here\n: orphan\nBad Name: x\nX-Empty:"
        )
        val parsed = Headers.parse(json)
        assertEquals("s3cret", parsed["X-Token"])
        assertEquals(1, parsed.size)
    }

    @Test
    fun valueLookupIsCaseInsensitive() {
        val json = Headers.build(userAgent = "UA/2.0")
        assertEquals("UA/2.0", Headers.value(json, "user-agent"))
        assertEquals("", Headers.value(json, "Referer"))
    }

    @Test
    fun withHeaderReplacesCaseInsensitively() {
        val json = Headers.withHeader("{\"user-agent\":\"old\"}", "User-Agent", "new")
        val parsed = Headers.parse(json)
        assertEquals(1, parsed.size)
        assertEquals("new", parsed.values.single())
        assertTrue(Headers.isKnown("Cookie"))
    }
}
