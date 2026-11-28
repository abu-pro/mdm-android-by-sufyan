package com.sufyan.mdm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder

/** One link found on a web page by the link grabber. */
data class GrabbedLink(val url: String, val name: String)

/**
 * Link grabber (comparison item D4, mobile form): fetch a web page, list
 * the links it points at, let the user tick which ones to download.
 * Extraction itself is pure (and unit-tested); only the fetch touches the
 * network. Sizes are probed afterwards through the bridge (nativeProbe),
 * reusing the same probe as the Add dialog.
 */
object LinkGrabber {

    private const val MAX_PAGE_BYTES = 3 * 1024 * 1024
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 MDM-by-Sufyan"

    private val ATTR_RE = Regex(
        """(?:href|src)\s*=\s*(?:"([^"]+)"|'([^']+)')""",
        RegexOption.IGNORE_CASE
    )
    private val URL_RE = Regex("""https?://[^\s"'<>\]\)]+""")

    /** Fetch [pageUrl] and extract its links. Blocking network I/O inside. */
    suspend fun fetchLinks(pageUrl: String): Result<List<GrabbedLink>> =
        withContext(Dispatchers.IO) {
            try {
                val conn = (URL(pageUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", USER_AGENT)
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    conn.disconnect()
                    return@withContext Result.failure(
                        IllegalStateException("The page answered HTTP $code")
                    )
                }
                val finalUrl = conn.url?.toString() ?: pageUrl
                val text = StringBuilder()
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                    val buf = CharArray(8192)
                    var total = 0
                    while (total < MAX_PAGE_BYTES) {
                        val n = reader.read(buf)
                        if (n < 0) break
                        text.append(buf, 0, n)
                        total += n
                    }
                }
                conn.disconnect()
                Result.success(extractLinks(text.toString(), finalUrl))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    /**
     * Pull every http(s) link out of [html], resolved against [baseUrl],
     * de-duplicated, in page order. Non-navigable references (anchors,
     * mailto:, javascript:, data:) are dropped.
     */
    fun extractLinks(html: String, baseUrl: String): List<GrabbedLink> {
        val base = try {
            URI(baseUrl)
        } catch (e: Exception) {
            return emptyList()
        }
        val seen = LinkedHashSet<String>()
        val out = ArrayList<GrabbedLink>()
        fun consider(raw: String) {
            val ref = raw.trim()
            if (ref.isEmpty() || ref.startsWith("#")) return
            val lower = ref.lowercase()
            if (lower.startsWith("mailto:") || lower.startsWith("javascript:") ||
                lower.startsWith("data:") || lower.startsWith("tel:")
            ) {
                return
            }
            val resolved = try {
                base.resolve(ref).toString()
            } catch (e: Exception) {
                return
            }
            if (!resolved.startsWith("http://", ignoreCase = true) &&
                !resolved.startsWith("https://", ignoreCase = true)
            ) {
                return
            }
            if (seen.add(resolved)) {
                out.add(GrabbedLink(resolved, displayName(resolved)))
            }
        }
        for (m in ATTR_RE.findAll(html)) {
            consider(m.groupValues[1].ifEmpty { m.groupValues[2] })
        }
        return out
    }

    /** Every bare http(s) URL in free text (batch add / clipboard / share). */
    fun extractUrls(text: String): List<String> {
        val seen = LinkedHashSet<String>()
        for (m in URL_RE.findAll(text)) {
            // A trailing sentence dot isn't part of the address.
            seen.add(m.value.trimEnd('.', ',', ';'))
        }
        // Magnet links travel in the same pasted text.
        for (line in text.lineSequence()) {
            val t = line.trim()
            if (t.startsWith("magnet:?", ignoreCase = true)) seen.add(t)
        }
        return seen.toList()
    }

    private fun displayName(url: String): String {
        val path = try {
            URI(url).path ?: ""
        } catch (e: Exception) {
            ""
        }
        val last = path.trimEnd('/').substringAfterLast('/')
        if (last.isNotBlank()) {
            try {
                return URLDecoder.decode(last, "UTF-8")
            } catch (e: Exception) {
                return last
            }
        }
        return LinkRouting.hostOf(url) ?: url
    }
}
