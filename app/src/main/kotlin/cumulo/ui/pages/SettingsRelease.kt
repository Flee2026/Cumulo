package cumulo.ui.pages

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal const val REPOSITORY_URL = "https://github.com/Flee2026/Cumulo"
private const val LATEST_RELEASE_API = "https://api.github.com/repos/Flee2026/Cumulo/releases/latest"

internal data class PublicRelease(val tag: String, val name: String, val url: String)

internal fun fetchLatestPublicRelease(): Result<PublicRelease?> = runCatching {
    val connection = URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 5_000
        connection.readTimeout = 5_000
        connection.requestMethod = "GET"
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "Cumulo-Android")
        when (connection.responseCode) {
            HttpURLConnection.HTTP_NOT_FOUND -> null
            HttpURLConnection.HTTP_OK -> {
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                PublicRelease(
                    tag = json.getString("tag_name"),
                    name = json.optString("name", ""),
                    url = json.getString("html_url"),
                )
            }
            else -> throw IOException("GitHub returned HTTP ${connection.responseCode}")
        }
    } finally {
        connection.disconnect()
    }
}

internal fun isReleaseNewer(currentVersion: String, releaseTag: String): Boolean {
    val current = versionParts(currentVersion) ?: return false
    val release = versionParts(releaseTag) ?: return false
    for (index in 0 until maxOf(current.size, release.size)) {
        val currentPart = current.getOrElse(index) { 0 }
        val releasePart = release.getOrElse(index) { 0 }
        if (releasePart != currentPart) return releasePart > currentPart
    }
    return false
}

private fun versionParts(value: String): List<Int>? {
    val parts = Regex("\\d+").findAll(value).take(3).mapNotNull { it.value.toIntOrNull() }.toList()
    return parts.takeIf { it.isNotEmpty() }
}
