package com.sufyan.mdm

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Persists the download list as JSON in internal storage (filesDir/downloads.json). */
class DownloadStore(context: Context) {

    private val file = File(context.filesDir, "downloads.json")

    fun load(): List<DownloadRecord> {
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                DownloadRecord(
                    localId = o.getString("localId"),
                    url = o.getString("url"),
                    headersJson = o.optString("headersJson", ""),
                    destPath = o.getString("destPath"),
                    fileName = o.getString("fileName"),
                    status = o.optString("status", DlStatus.PAUSED),
                    size = o.optLong("size", -1L),
                    downloaded = o.optLong("downloaded", 0L),
                    speedLimit = o.optLong("speedLimit", 0L),
                    kind = o.optString("kind", DlKind.HTTP),
                    connections = o.optInt("connections", 0),
                    quality = o.optString("quality", ""),
                    completedAt = o.optLong("completedAt", 0L),
                    autoExtract = o.optBoolean("autoExtract", false),
                    extractedTo = o.optString("extractedTo", ""),
                    retryCount = o.optInt("retryCount", 0),
                    formatId = o.optString("formatId", ""),
                    audioOnly = o.optBoolean("audioOnly", false),
                    audioFormat = o.optString("audioFormat", ""),
                    sourceUrl = o.optString("sourceUrl", ""),
                    error = o.optString("error", "").ifEmpty { null },
                    addedAt = o.optLong("addedAt", System.currentTimeMillis())
                    // nativeId intentionally not persisted: ids are per-process.
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(records: List<DownloadRecord>) {
        val arr = JSONArray()
        for (r in records) {
            arr.put(
                JSONObject()
                    .put("localId", r.localId)
                    .put("url", r.url)
                    .put("headersJson", r.headersJson)
                    .put("destPath", r.destPath)
                    .put("fileName", r.fileName)
                    .put("status", r.status)
                    .put("size", r.size)
                    .put("downloaded", r.downloaded)
                    .put("speedLimit", r.speedLimit)
                    .put("kind", r.kind)
                    .put("connections", r.connections)
                    .put("quality", r.quality)
                    .put("completedAt", r.completedAt)
                    .put("autoExtract", r.autoExtract)
                    .put("extractedTo", r.extractedTo)
                    .put("retryCount", r.retryCount)
                    .put("formatId", r.formatId)
                    .put("audioOnly", r.audioOnly)
                    .put("audioFormat", r.audioFormat)
                    .put("sourceUrl", r.sourceUrl)
                    .put("error", r.error ?: "")
                    .put("addedAt", r.addedAt)
            )
        }
        try {
            file.writeText(arr.toString())
        } catch (e: Exception) {
            // Persistence is best-effort; the in-memory list stays authoritative.
        }
    }
}
