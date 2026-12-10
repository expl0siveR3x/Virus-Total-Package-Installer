package com.vtinstaller.app.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

class VtException(
    message: String,
    val httpCode: Int = 0,
    val retryAfterSeconds: Int = 0,
) : Exception(message)

/**
 * Thin client for the public VirusTotal v3 API.
 *
 * Free-tier reality check: 4 requests/minute, 500/day, uploads capped at 32 MB,
 * and uploaded files become available to VirusTotal's partners. That is why the
 * default flow is hash lookup first and upload only with the user's consent.
 */
class VtClient(private val apiKey: String) {

    companion object {
        const val FREE_UPLOAD_LIMIT = 32L * 1024 * 1024
        private const val BASE = "https://www.virustotal.com/api/v3"
    }

    suspend fun lookup(sha256: String): VtReport? = withContext(Dispatchers.IO) {
        val result = exec(open("/files/$sha256", "GET"))
        when (result.code) {
            200 -> parseReport(JSONObject(result.body))
            404 -> null
            401, 403 -> throw VtException("VirusTotal rejected the API key.", result.code)
            429 -> throw VtException("Rate limit reached.", 429, result.retryAfter)
            else -> throw VtException(errorMessage(result, "Lookup failed"), result.code, result.retryAfter)
        }
    }

    /** Uploads the APK and returns the analysis id to poll. */
    suspend fun upload(file: File, onProgress: (Float) -> Unit = {}): String = withContext(Dispatchers.IO) {
        if (file.length() > FREE_UPLOAD_LIMIT) {
            throw VtException(
                "This APK is ${formatMb(file.length())}. The free VirusTotal API only accepts uploads up to 32 MB, " +
                    "so only the hash can be checked.",
            )
        }
        val boundary = "----vtInstaller${UUID.randomUUID().toString().replace("-", "")}"
        val prefix = (
            "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"upload.apk\"\r\n" +
                "Content-Type: application/octet-stream\r\n\r\n"
            ).toByteArray()
        val suffix = "\r\n--$boundary--\r\n".toByteArray()

        val conn = open("/files", "POST")
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        conn.setFixedLengthStreamingMode(prefix.size + file.length() + suffix.size)

        val result = try {
            conn.outputStream.use { out ->
                out.write(prefix)
                file.inputStream().use { input ->
                    val buffer = ByteArray(128 * 1024)
                    var sent = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        sent += n
                        onProgress((sent.toFloat() / file.length()).coerceIn(0f, 1f))
                    }
                }
                out.write(suffix)
                out.flush()
            }
            exec(conn)
        } finally {
            conn.disconnect()
        }

        when (result.code) {
            200, 201 -> JSONObject(result.body).getJSONObject("data").getString("id")
            401, 403 -> throw VtException("Upload rejected — check that the API key has file-scan permission.", result.code)
            429 -> throw VtException("Rate limit reached.", 429, result.retryAfter)
            else -> throw VtException(errorMessage(result, "Upload failed"), result.code, result.retryAfter)
        }
    }

    suspend fun analysis(id: String): VtAnalysis = withContext(Dispatchers.IO) {
        val result = exec(open("/analyses/$id", "GET"))
        if (result.code == 429) throw VtException("Rate limit reached.", 429, result.retryAfter)
        if (result.code != 200) throw VtException(errorMessage(result, "Could not read analysis"), result.code, result.retryAfter)
        val attrs = JSONObject(result.body).getJSONObject("data").getJSONObject("attributes")
        VtAnalysis(
            status = attrs.optString("status", "unknown"),
            stats = attrs.optJSONObject("stats")?.let { parseStats(it) },
        )
    }

    /** Asks VirusTotal to re-analyse a file it already knows. */
    suspend fun rescan(sha256: String): String = withContext(Dispatchers.IO) {
        val result = exec(open("/files/$sha256/analyse", "POST"))
        when (result.code) {
            200, 201 -> JSONObject(result.body).getJSONObject("data").getString("id")
            401, 403 -> throw VtException("Rescan not allowed for this key.", result.code)
            429 -> throw VtException("Rate limit reached.", 429, result.retryAfter)
            else -> throw VtException(errorMessage(result, "Rescan failed"), result.code, result.retryAfter)
        }
    }

    /** Cheap sanity check: a lookup of the well-known EICAR test file. */
    suspend fun testKey() = withContext(Dispatchers.IO) {
        val result = exec(open("/files/44d88612fea8a8f36de82e1278abb02f", "GET"))
        when (result.code) {
            200, 404 -> Unit
            401, 403 -> throw VtException("VirusTotal says this API key is not valid.", result.code)
            429 -> throw VtException("Key is valid, but the rate limit is exhausted.", 429, result.retryAfter)
            else -> throw VtException(errorMessage(result, "Unexpected reply"), result.code)
        }
    }

    private data class HttpResult(val code: Int, val body: String, val retryAfter: Int)

    private fun open(path: String, method: String): HttpURLConnection {
        val conn = URL(BASE + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 20_000
        conn.readTimeout = 120_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("x-apikey", apiKey)
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("User-Agent", "VTInstaller/1.0 (Android)")
        return conn
    }

    private fun exec(conn: HttpURLConnection): HttpResult {
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val retry = conn.getHeaderField("Retry-After")?.trim()?.toIntOrNull() ?: 0
            return HttpResult(code, body, retry)
        } finally {
            conn.disconnect()
        }
    }

    private fun errorMessage(result: HttpResult, fallback: String): String {
        val detail = runCatching {
            JSONObject(result.body).getJSONObject("error").optString("message")
        }.getOrNull()
        return if (detail.isNullOrBlank()) "$fallback (HTTP ${result.code})" else detail
    }

    private fun parseStats(json: JSONObject) = VtStats(
        malicious = json.optInt("malicious"),
        suspicious = json.optInt("suspicious"),
        undetected = json.optInt("undetected"),
        harmless = json.optInt("harmless"),
        timeout = json.optInt("timeout"),
        failure = json.optInt("failure"),
    )

    private fun parseReport(root: JSONObject): VtReport {
        val attrs = root.getJSONObject("data").getJSONObject("attributes")
        val stats = attrs.optJSONObject("last_analysis_stats")?.let { parseStats(it) } ?: VtStats()

        val detections = mutableListOf<VtDetection>()
        attrs.optJSONObject("last_analysis_results")?.let { results ->
            for (engineId in results.keys()) {
                val entry = results.optJSONObject(engineId) ?: continue
                val category = entry.optString("category")
                if (category != "malicious" && category != "suspicious") continue
                detections += VtDetection(
                    engine = entry.optString("engine_name").ifBlank { engineId },
                    category = category,
                    result = entry.opt("result")?.toString()?.takeIf { it.isNotBlank() && it != "null" },
                )
            }
        }
        detections.sortWith(compareBy({ if (it.category == "malicious") 0 else 1 }, { it.engine }))

        val analysed = attrs.optLong("last_analysis_date", 0L)
        return VtReport(
            stats = stats,
            detections = detections,
            lastAnalysisDate = if (analysed > 0) analysed * 1000 else null,
            reputation = attrs.optInt("reputation", 0),
            submittedName = attrs.opt("meaningful_name")?.toString()?.takeIf { it != "null" && it.isNotBlank() },
            timesSubmitted = attrs.optInt("times_submitted", 0),
            typeDescription = attrs.opt("type_description")?.toString()?.takeIf { it != "null" && it.isNotBlank() },
        )
    }

    private fun formatMb(bytes: Long) = "%.1f MB".format(bytes / (1024.0 * 1024.0))
}

data class VtAnalysis(val status: String, val stats: VtStats?) {
    val completed: Boolean get() = status == "completed"
}
