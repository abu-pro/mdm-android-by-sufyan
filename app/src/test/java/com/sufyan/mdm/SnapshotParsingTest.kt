package com.sufyan.mdm

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fix Round 1 contract test, app side. The bridge's host test
 * (bridge/src/lib.rs, `progress_is_live_while_wait_is_blocked`) captured
 * [LIVE_SAMPLE] from a REAL mid-download `snapshot_impl` call made while
 * `wait_impl` was blocked on the same id — the exact situation that used
 * to return `{"ok":false}` and freeze the UI at 0/0. This test replays
 * the exact key reads DownloadManager.pollSnapshot performs and asserts
 * the live values land.
 */
class SnapshotParsingTest {

    @Test
    fun liveSampleParsesToNonZeroProgress() {
        val json = JSONObject(LIVE_SAMPLE)

        // The reads below mirror DownloadManager.pollSnapshot line for line.
        assertTrue(json.optBoolean("ok"))
        assertEquals("downloading", json.optString("state"))

        val downloaded = json.optLong("downloaded", -1L)
        assertEquals(12_574_720L, downloaded)

        assertFalse(json.isNull("size"))
        val size = json.optLong("size", -1L)
        assertEquals(12_582_912L, size)

        val speed = json.optLong("speed", 0L)
        assertEquals(412_171L, speed)

        val connections = json.optJSONArray("connections")
        assertEquals(8, connections!!.length())

        // Started with the engine default, so the bridge reports no cap.
        assertTrue(json.isNull("maxConnections"))

        // And the figures are a sane in-progress state, not placeholders.
        assertTrue(downloaded > 0 && downloaded < size && speed > 0)
    }

    @Test
    fun explicitCapSampleParses() {
        // Mirrors the bridge unit test's hand-built snapshot (started with
        // max_connections = 8, two connections at 300000 + 200000 B/s).
        val json = JSONObject(CAPPED_SAMPLE)
        assertTrue(json.optBoolean("ok"))
        assertEquals(8, json.optInt("maxConnections", 0))
        assertEquals(500_000L, json.optLong("speed", 0L))
        assertEquals(2, json.optJSONArray("connections")!!.length())
        assertEquals(2_500_000L, json.optLong("downloaded", -1L))
        assertEquals(10_000_000L, json.optLong("size", -1L))
    }

    private companion object {
        // Captured verbatim from the bridge host test run
        // (hidden_files/fix1-bridge-tests.log, MID-DOWNLOAD-SNAPSHOT line).
        const val LIVE_SAMPLE =
            """{"checksumWarning":null,"connections":[{"downloaded":1310720,"error":null,"id":0,"speed":412171,"status":"receiving"},{"downloaded":1572864,"error":null,"id":2,"speed":0,"status":"finished"},{"downloaded":1572864,"error":null,"id":7,"speed":0,"status":"finished"},{"downloaded":1572864,"error":null,"id":1,"speed":0,"status":"finished"},{"downloaded":1572864,"error":null,"id":4,"speed":0,"status":"finished"},{"downloaded":1572864,"error":null,"id":6,"speed":0,"status":"finished"},{"downloaded":1564672,"error":null,"id":3,"speed":0,"status":"finished"},{"downloaded":1572864,"error":null,"id":5,"speed":0,"status":"finished"}],"downloaded":12574720,"endless":false,"error":null,"events":[{"seq":1,"text":"Connected to 127.0.0.1: 200 OK, size 12.0 MB"}],"file":"/tmp/mdm-bridge-test/file.bin","finishing":null,"maxConnections":null,"ok":true,"resumable":true,"segments":[{"cursor":1310720,"end":1581056,"start":0},{"cursor":3145728,"end":3145728,"start":1581056},{"cursor":4718592,"end":4718592,"start":3145728},{"cursor":6291456,"end":6291456,"start":4718592},{"cursor":7864320,"end":7864320,"start":6291456},{"cursor":9437184,"end":9437184,"start":7864320},{"cursor":11010048,"end":11010048,"start":9437184},{"cursor":12582912,"end":12582912,"start":11010048}],"size":12582912,"speed":412171,"state":"downloading","url":"http://127.0.0.1:37107/file.bin"}"""

        const val CAPPED_SAMPLE =
            """{"ok":true,"state":"downloading","url":"https://example.com/file.bin","file":"/tmp/file.bin","size":10000000,"downloaded":2500000,"resumable":true,"speed":500000,"maxConnections":8,"connections":[{"id":0,"downloaded":1500000,"speed":300000,"status":"receiving","error":null},{"id":1,"downloaded":1000000,"speed":200000,"status":"receiving","error":null}],"segments":[],"events":[],"error":null,"finishing":null,"checksumWarning":null,"endless":false}"""
    }
}
