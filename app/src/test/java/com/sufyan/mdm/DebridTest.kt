package com.sufyan.mdm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Feature Round: Real-Debrid response parsing + host matching (section I). */
class DebridTest {

    @Test
    fun userParses() {
        val account = Debrid.parseUser(
            200,
            """{"username":"sufyan","type":"premium","expiration":"2027-01-01T00:00:00.000Z"}"""
        )
        assertTrue(account.ok)
        assertEquals("sufyan", account.username)
        assertTrue(account.premium)
    }

    @Test
    fun userErrorIsReadable() {
        val account = Debrid.parseUser(403, """{"error":"bad_token"}""")
        assertFalse(account.ok)
        assertTrue(account.error.contains("token"))
    }

    @Test
    fun supportedParses() {
        assertTrue(Debrid.parseSupported("""{"supported":1}"""))
        assertFalse(Debrid.parseSupported("""{"supported":0}"""))
        assertFalse(Debrid.parseSupported("not json"))
    }

    @Test
    fun unrestrictParses() {
        val un = Debrid.parseUnrestrict(
            200,
            """{"download":"https://dl.example.com/f.zip","filename":"f.zip","filesize":12345}"""
        )
        assertTrue(un.ok)
        assertEquals("https://dl.example.com/f.zip", un.download)
        assertEquals("f.zip", un.fileName)
        assertEquals(12345L, un.size)
        val bad = Debrid.parseUnrestrict(200, """{"download":""}""")
        assertFalse(bad.ok)
    }

    @Test
    fun knownHostsMatch() {
        assertTrue(Debrid.isKnownHost("https://rapidgator.net/file/abc"))
        assertTrue(Debrid.isKnownHost("https://www.1fichier.com/?xyz"))
        assertFalse(Debrid.isKnownHost("https://example.com/f.zip"))
    }
}
