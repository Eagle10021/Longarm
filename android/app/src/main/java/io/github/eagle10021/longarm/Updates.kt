package io.github.eagle10021.longarm

import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A Longarm release on GitHub: its version, its page and the APK to download (when the release has one). */
data class Release(val version: String, val page: String, val apk: String?)

private const val LATEST = "https://api.github.com/repos/Eagle10021/Longarm/releases/latest"

/** The newest published release, or null when GitHub can't be reached or answers oddly. */
suspend fun latestRelease(): Release? = withContext(Dispatchers.IO) {
    try {
        val connection = URL(LATEST).openConnection() as HttpsURLConnection
        connection.connectTimeout = 8000
        connection.readTimeout = 8000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "Longarm")
        try {
            if (connection.responseCode != 200) return@withContext null
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val assets = json.optJSONArray("assets")
            val apk = assets?.let { list ->
                (0 until list.length()).map { list.getJSONObject(it) }
                    .firstOrNull { it.optString("name").endsWith(".apk") }?.optString("browser_download_url")
            }
            Release(json.getString("tag_name").removePrefix("v"), json.getString("html_url"), apk)
        } finally {
            connection.disconnect()
        }
    } catch (e: Exception) {
        null
    }
}

/** True when version a is newer than b, comparing dotted numbers (0.10.0 is newer than 0.9.2). */
fun isNewer(a: String, b: String): Boolean {
    val x = a.split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val y = b.split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(x.size, y.size)) {
        val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
        if (d != 0) return d > 0
    }
    return false
}
