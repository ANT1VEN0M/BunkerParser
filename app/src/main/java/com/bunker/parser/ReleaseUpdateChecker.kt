package com.bunker.parser

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseUpdate(
    val version: String,
    val releaseUrl: String,
    val notes: String
)

object ReleaseUpdateChecker {
    private val releaseUrls = listOf(
        "https://api.github.com/repos/ANT1VEN0M/BunkerParser/releases/latest",
        "https://ghfast.top/https://api.github.com/repos/ANT1VEN0M/BunkerParser/releases/latest",
        "https://ghproxy.net/https://api.github.com/repos/ANT1VEN0M/BunkerParser/releases/latest"
    )

    suspend fun check(context: Context): ReleaseUpdate? = withContext(Dispatchers.IO) {
        val current = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        } catch (_: Exception) {
            null
        } ?: return@withContext null

        for (releaseEndpoint in releaseUrls) {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(releaseEndpoint).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    instanceFollowRedirects = true
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "BunkerParser-Android")
                }

                if (connection.responseCode != HttpURLConnection.HTTP_OK) continue

                val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                val latest = release.optString("tag_name").removePrefix("v").trim()
                if (latest.isBlank()) continue

                val currentParts = current.split(".").map { it.toIntOrNull() ?: 0 }
                val latestParts = latest.split(".").map { it.toIntOrNull() ?: 0 }
                val newer = (0 until maxOf(currentParts.size, latestParts.size)).firstNotNullOfOrNull { index ->
                    val a = latestParts.getOrElse(index) { 0 }
                    val b = currentParts.getOrElse(index) { 0 }
                    if (a == b) null else a > b
                } ?: false

                if (!newer) return@withContext null

                val assets = release.optJSONArray("assets")
                val apkAssets = mutableListOf<Pair<String, String>>()
                if (assets != null) {
                    for (index in 0 until assets.length()) {
                        val asset = assets.optJSONObject(index) ?: continue
                        val name = asset.optString("name")
                        val url = asset.optString("browser_download_url")
                        if (name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                            apkAssets += name to url
                        }
                    }
                }
                val apkUrl = Build.SUPPORTED_ABIS.firstNotNullOfOrNull { abi ->
                    apkAssets.firstOrNull { (name, _) -> name.contains("-$abi.apk", ignoreCase = true) }?.second
                } ?: apkAssets.firstOrNull { (name, _) -> name.contains("universal", ignoreCase = true) }?.second.orEmpty()
                val downloadUrl = when {
                    apkUrl.startsWith("https://github.com/") -> "https://ghfast.top/$apkUrl"
                    apkUrl.isNotBlank() -> apkUrl
                    else -> release.optString("html_url").ifBlank {
                        "https://github.com/ANT1VEN0M/BunkerParser/releases/latest"
                    }
                }

                return@withContext ReleaseUpdate(latest, downloadUrl, release.optString("body"))
            } catch (_: Exception) {
                // Try the next mirror when GitHub is blocked or temporarily unavailable.
            } finally {
                connection?.disconnect()
            }
        }

        null
    }
}
