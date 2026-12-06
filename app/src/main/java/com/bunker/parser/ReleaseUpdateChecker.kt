package com.bunker.parser

import android.content.Context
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
    suspend fun check(context: Context): ReleaseUpdate? = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val current = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: return@withContext null
            connection = (URL("https://api.github.com/repos/ANT1VEN0M/BunkerParser/releases/latest").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "BunkerParser-Android")
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return@withContext null
            val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val latest = release.optString("tag_name").removePrefix("v")
            val currentParts = current.split(".").map { it.toIntOrNull() ?: 0 }
            val latestParts = latest.split(".").map { it.toIntOrNull() ?: 0 }
            val newer = (0 until maxOf(currentParts.size, latestParts.size)).firstNotNullOfOrNull { index ->
                val a = latestParts.getOrElse(index) { 0 }
                val b = currentParts.getOrElse(index) { 0 }
                if (a == b) null else a > b
            } ?: false
            if (!newer) return@withContext null
            ReleaseUpdate(latest, release.optString("html_url"), release.optString("body"))
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }
}
