package com.sufyan.mdm

import org.json.JSONObject

/**
 * Builds and reads the bridge's headersJson: a flat JSON object of
 * `"Name": "value"` pairs (see bridge `parse_headers_json`). Backs the Add
 * dialog's Advanced section (comparison items J1/J2: Referer / User-Agent /
 * Cookie / custom headers per download) and the details screen's header list.
 */
object Headers {

    /** Header names the Advanced section has dedicated fields for. */
    private val KNOWN = setOf("referer", "user-agent", "cookie")

    private val NAME_RE = Regex("^[!#$%&'*+\\-.^_`|~0-9A-Za-z]+$")

    /**
     * Assemble headersJson from the Advanced fields. [extraLines] is free
     * text, one `Name: value` per line; lines that don't parse (no colon,
     * illegal name, CR/LF in the value) are skipped rather than failing the
     * whole download — the bridge validates again and fails loudly there.
     * Returns "" when nothing was entered.
     */
    fun build(
        referer: String = "",
        userAgent: String = "",
        cookie: String = "",
        extraLines: String = ""
    ): String {
        val map = LinkedHashMap<String, String>()
        fun put(name: String, value: String) {
            val v = value.trim()
            if (v.isEmpty() || v.contains('\r') || v.contains('\n')) return
            if (!NAME_RE.matches(name)) return
            map[name] = v
        }
        if (referer.isNotBlank()) put("Referer", referer)
        if (userAgent.isNotBlank()) put("User-Agent", userAgent)
        if (cookie.isNotBlank()) put("Cookie", cookie)
        for (line in extraLines.lines()) {
            val t = line.trim()
            if (t.isEmpty()) continue
            val colon = t.indexOf(':')
            if (colon <= 0) continue
            put(t.substring(0, colon).trim(), t.substring(colon + 1))
        }
        if (map.isEmpty()) return ""
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        return obj.toString()
    }

    /** Parse stored headersJson back into an ordered map (empty on any problem). */
    fun parse(headersJson: String): Map<String, String> {
        if (headersJson.isBlank()) return emptyMap()
        return try {
            val obj = JSONObject(headersJson)
            val out = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                out[k] = obj.optString(k, "")
            }
            out
        } catch (e: Exception) {
            emptyMap()
        }
    }

    /** The value of one header (case-insensitive), or "" when absent. */
    fun value(headersJson: String, name: String): String =
        parse(headersJson).entries
            .firstOrNull { it.key.equals(name, ignoreCase = true) }?.value ?: ""

    /** headersJson with one header set/replaced (used for the default User-Agent). */
    fun withHeader(headersJson: String, name: String, value: String): String {
        if (value.isBlank()) return headersJson
        val map = LinkedHashMap(parse(headersJson))
        val existing = map.keys.firstOrNull { it.equals(name, ignoreCase = true) }
        if (existing != null) map.remove(existing)
        map[name] = value
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        return obj.toString()
    }

    /** True when [name] is one of the dedicated Advanced fields. */
    fun isKnown(name: String): Boolean = name.lowercase() in KNOWN
}
