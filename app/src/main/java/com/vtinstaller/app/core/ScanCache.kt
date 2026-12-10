package com.vtinstaller.app.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Tiny JSON file cache of scan reports, keyed by SHA-256. Keeps repeat installs
 * instant and saves the free-tier request budget. Reports older than a day are
 * fetched again so we never show a stale verdict as if it were fresh.
 */
object ScanCache {
    private const val MAX_AGE_MS = 24L * 60 * 60 * 1000
    private const val MAX_ENTRIES = 250

    data class Entry(val report: VtReport, val fetchedAt: Long) {
        val ageMs: Long get() = System.currentTimeMillis() - fetchedAt
        val fresh: Boolean get() = ageMs in 0 until MAX_AGE_MS
    }

    private fun cacheFile(ctx: Context) = File(ctx.filesDir, "scan_cache.json")

    @Synchronized
    fun get(ctx: Context, sha256: String): Entry? {
        val root = read(ctx) ?: return null
        val entry = root.optJSONObject(sha256) ?: return null
        return runCatching {
            Entry(
                report = reportFromJson(entry.getJSONObject("report")),
                fetchedAt = entry.getLong("fetchedAt"),
            )
        }.getOrNull()?.takeIf { it.fresh }
    }

    @Synchronized
    fun put(ctx: Context, sha256: String, report: VtReport) {
        val root = read(ctx) ?: JSONObject()
        root.put(
            sha256,
            JSONObject()
                .put("fetchedAt", System.currentTimeMillis())
                .put("report", reportToJson(report)),
        )
        if (root.length() > MAX_ENTRIES) {
            val keys = root.keys().asSequence().toList()
                .sortedBy { root.optJSONObject(it)?.optLong("fetchedAt") ?: 0L }
            keys.take(root.length() - MAX_ENTRIES).forEach { root.remove(it) }
        }
        runCatching { cacheFile(ctx).writeText(root.toString()) }
    }

    @Synchronized
    fun clear(ctx: Context) {
        cacheFile(ctx).delete()
    }

    @Synchronized
    fun sizeBytes(ctx: Context): Long = cacheFile(ctx).let { if (it.exists()) it.length() else 0L }

    private fun read(ctx: Context): JSONObject? = runCatching {
        val file = cacheFile(ctx)
        if (!file.exists()) null else JSONObject(file.readText())
    }.getOrNull()

    private fun reportToJson(report: VtReport): JSONObject {
        val stats = report.stats
        val detections = JSONArray()
        report.detections.forEach {
            detections.put(
                JSONObject()
                    .put("engine", it.engine)
                    .put("category", it.category)
                    .put("result", it.result ?: JSONObject.NULL),
            )
        }
        return JSONObject()
            .put("malicious", stats.malicious)
            .put("suspicious", stats.suspicious)
            .put("undetected", stats.undetected)
            .put("harmless", stats.harmless)
            .put("timeout", stats.timeout)
            .put("failure", stats.failure)
            .put("detections", detections)
            .put("lastAnalysisDate", report.lastAnalysisDate ?: JSONObject.NULL)
            .put("reputation", report.reputation)
            .put("submittedName", report.submittedName ?: JSONObject.NULL)
            .put("timesSubmitted", report.timesSubmitted)
            .put("typeDescription", report.typeDescription ?: JSONObject.NULL)
    }

    private fun reportFromJson(json: JSONObject): VtReport {
        val stats = VtStats(
            malicious = json.optInt("malicious"),
            suspicious = json.optInt("suspicious"),
            undetected = json.optInt("undetected"),
            harmless = json.optInt("harmless"),
            timeout = json.optInt("timeout"),
            failure = json.optInt("failure"),
        )
        val detections = mutableListOf<VtDetection>()
        json.optJSONArray("detections")?.let { array ->
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                detections += VtDetection(
                    engine = item.optString("engine"),
                    category = item.optString("category"),
                    result = if (item.isNull("result")) null else item.optString("result"),
                )
            }
        }
        fun nullableLong(key: String): Long? =
            if (json.isNull(key)) null else json.optLong(key).takeIf { it > 0 }

        return VtReport(
            stats = stats,
            detections = detections,
            lastAnalysisDate = nullableLong("lastAnalysisDate"),
            reputation = json.optInt("reputation"),
            submittedName = if (json.isNull("submittedName")) null else json.optString("submittedName"),
            timesSubmitted = json.optInt("timesSubmitted"),
            typeDescription = if (json.isNull("typeDescription")) null else json.optString("typeDescription"),
        )
    }
}
