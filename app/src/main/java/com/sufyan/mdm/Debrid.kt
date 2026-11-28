package com.sufyan.mdm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Real-Debrid support (comparison section I, first slice): a file-host
 * link is "unrestricted" through the user's own Real-Debrid account into
 * a direct link, which the normal multi-connection engine then downloads.
 * Implemented against the Real-Debrid REST API from Kotlin (the brief's
 * second route — no bridge change needed).
 *
 * The token lives only in the app's SharedPreferences (Settings) and in
 * the Authorization header of these calls. It is NEVER logged, never put
 * in a record, and never sent anywhere but the Real-Debrid API host.
 */
object Debrid {

    private const val BASE = "https://api.real-debrid.com/rest/1.0"

    data class Account(
        val ok: Boolean,
        val username: String = "",
        val premium: Boolean = false,
        val expires: String = "",
        val error: String = ""
    )

    data class Unrestricted(
        val ok: Boolean,
        val download: String = "",
        val fileName: String = "",
        val size: Long = -1L,
        val error: String = ""
    )

    /** Well-known file hosts Real-Debrid commonly unlocks. */
    private val KNOWN_HOST_SUFFIXES = listOf(
        "rapidgator.net", "nitroflare.com", "turbobit.net", "uploaded.net",
        "ul.to", "1fichier.com", "filefactory.com", "keep2share.cc",
        "k2s.cc", "filejoker.net", "hitfile.net", "depositfiles.com",
        "mediafire.com", "sendspace.com", "4shared.com"
    )

    fun isKnownHost(url: String): Boolean {
        val host = LinkRouting.hostOf(url) ?: return false
        return KNOWN_HOST_SUFFIXES.any { host == it || host.endsWith(".$it") }
    }

    /** GET /user — validates the token and reports the account. */
    suspend fun user(token: String): Account = withContext(Dispatchers.IO) {
        try {
            val (code, body) = request("GET", "/user", token, null)
            parseUser(code, body)
        } catch (e: Exception) {
            Account(false, error = e.message ?: "Network error")
        }
    }

    internal fun parseUser(code: Int, body: String): Account {
        if (code !in 200..299) return Account(false, error = apiError(code, body))
        return try {
            val o = JSONObject(body)
            Account(
                ok = true,
                username = o.optString("username", ""),
                premium = o.optString("type", "") == "premium",
                expires = o.optString("expiration", "")
            )
        } catch (e: Exception) {
            Account(false, error = "Unexpected answer from Real-Debrid")
        }
    }

    /** GET /unrestrict/check — does Real-Debrid support this link at all? */
    suspend fun isSupported(token: String, link: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val path = "/unrestrict/check?link=" +
                    URLEncoder.encode(link, "UTF-8")
                val (code, body) = request("GET", path, token, null)
                code in 200..299 && parseSupported(body)
            } catch (e: Exception) {
                false
            }
        }

    internal fun parseSupported(body: String): Boolean = try {
        JSONObject(body).optInt("supported", 0) == 1
    } catch (e: Exception) {
        false
    }

    /** POST /unrestrict/link — turn a host link into a direct download link. */
    suspend fun unrestrict(token: String, link: String): Unrestricted =
        withContext(Dispatchers.IO) {
            try {
                val form = "link=" + URLEncoder.encode(link, "UTF-8")
                val (code, body) = request("POST", "/unrestrict/link", token, form)
                parseUnrestrict(code, body)
            } catch (e: Exception) {
                Unrestricted(false, error = e.message ?: "Network error")
            }
        }

    internal fun parseUnrestrict(code: Int, body: String): Unrestricted {
        if (code !in 200..299) return Unrestricted(false, error = apiError(code, body))
        return try {
            val o = JSONObject(body)
            val download = o.optString("download", "")
            if (download.isBlank()) {
                Unrestricted(false, error = "Real-Debrid returned no download link")
            } else {
                Unrestricted(
                    ok = true,
                    download = download,
                    fileName = o.optString("filename", ""),
                    size = if (o.isNull("filesize")) -1L else o.optLong("filesize", -1L)
                )
            }
        } catch (e: Exception) {
            Unrestricted(false, error = "Unexpected answer from Real-Debrid")
        }
    }

    private fun apiError(code: Int, body: String): String {
        val parsed = try {
            JSONObject(body).optString("error", "").ifBlank { null }
        } catch (e: Exception) {
            null
        }
        return when {
            code == 401 || code == 403 -> "Real-Debrid rejected the token (HTTP $code)"
            parsed != null -> "Real-Debrid: $parsed (HTTP $code)"
            else -> "Real-Debrid answered HTTP $code"
        }
    }

    /** One HTTPS call; returns (status, body). The token goes only in the header. */
    private fun request(
        method: String,
        path: String,
        token: String,
        formBody: String?
    ): Pair<Int, String> {
        val conn = (URL(BASE + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("User-Agent", "MDM-by-Sufyan")
        }
        if (formBody != null) {
            conn.doOutput = true
            conn.setRequestProperty(
                "Content-Type", "application/x-www-form-urlencoded"
            )
            conn.outputStream.use { it.write(formBody.toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.let {
            BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
        } ?: ""
        conn.disconnect()
        return code to body
    }
}
