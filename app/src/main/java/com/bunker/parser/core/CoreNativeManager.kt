package com.bunker.parser.core

import android.content.Context
import android.provider.Settings
import android.util.Base64
import com.bunker.parser.core.DiagnosticLog
import android.util.Log
import go.Seq
import libv2ray.Libv2ray
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean

object CoreNativeManager {
    private val initialized = AtomicBoolean(false)
    private val initLock = Any()

    fun isReady(): Boolean = initialized.get()

    fun initCoreEnv(context: Context): Boolean {
        if (initialized.get()) return true
        return synchronized(initLock) {
            if (initialized.get()) {
                true
            } else {
                val initStarted = System.currentTimeMillis()
                DiagnosticLog.event("XRAY init begin")
                try {
                    Seq.setContext(context.applicationContext)
                    val assetDir = File(context.filesDir, "xray_assets")
                    if (!assetDir.exists()) assetDir.mkdirs()

                    copyAssetSafely(context, "geoip.dat", File(assetDir, "geoip.dat"))
                    copyAssetSafely(context, "geosite.dat", File(assetDir, "geosite.dat"))
                    copyAssetSafely(context, "geoip-only-cn-private.dat", File(assetDir, "geoip-only-cn-private.dat"))

                    val deviceId = getDeviceIdForXUDP(context)
                    DiagnosticLog.event("XRAY assets | " + assetDir.listFiles()?.joinToString { "${it.name}=${it.length()}B" }.orEmpty())
                    Libv2ray.initCoreEnv(assetDir.absolutePath, deviceId)
                    initialized.set(true)
                    DiagnosticLog.event("XRAY init ready | elapsed=${System.currentTimeMillis() - initStarted}ms")
                    true
                } catch (e: Throwable) {
                    initialized.set(false)
                    DiagnosticLog.event("XRAY init FAILED | ${e.javaClass.simpleName}: ${e.message}")
                    Log.e("BunkerParser", "Xray Core initialization failed", e)
                    false
                }
            }
        }
    }

    private fun getDeviceIdForXUDP(context: Context): String {
        return try {
            val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
                ?.toByteArray(Charsets.UTF_8) ?: "bunker_parser_unique_seed".toByteArray()
            Base64.encodeToString(androidId.copyOf(32), Base64.NO_PADDING or Base64.URL_SAFE).trim()
        } catch (_: Exception) {
            "YnVua2VyX3BhcnNlcl94dWRwX2tleV9kZWZhdWx0XzMyeA"
        }
    }

    private fun copyAssetSafely(context: Context, assetName: String, destFile: File) {
        val tmpFile = File(destFile.parentFile, "${destFile.name}.tmp")
        try {
            val assetFd = context.assets.openFd(assetName)
            val expectedLen = assetFd.length
            assetFd.close()
            if (destFile.exists() && destFile.length() == expectedLen) {
                return
            }
        } catch (_: Exception) {
            if (destFile.exists() && destFile.length() > 50000L) {
                return
            }
        }

        try {
            context.assets.open(assetName).use { input ->
                FileOutputStream(tmpFile).use { output ->
                    input.copyTo(output)
                }
            }
            if (tmpFile.exists() && tmpFile.length() > 0L) {
                if (destFile.exists()) destFile.delete()
                tmpFile.renameTo(destFile)
            }
        } catch (_: Exception) {
            tmpFile.delete()
        }
    }

    fun measureOutboundDelays(
        config: String,
        checks: List<Pair<String, String>>,
        requiredSuccesses: Int
    ): Map<String, Long> {
        if (!initialized.get() || checks.isEmpty()) return emptyMap()
        val started = System.currentTimeMillis()
        return try {
            // One native Xray instance handles all URLs for this node. This avoids
            // rebuilding and restarting the full core once per service.
            val response = Libv2ray.measureOutboundDelayMulti(
                config,
                checks.joinToString("\n") { it.second },
                requiredSuccesses.coerceIn(1, checks.size)
            )
            val values = response.split(",")
            val passed = linkedMapOf<String, Long>()
            checks.forEachIndexed { index, check ->
                val ping = values.getOrNull(index)?.toLongOrNull() ?: 0L
                if (ping > 0L) passed[check.first] = ping
            }
            val elapsed = System.currentTimeMillis() - started
            if (elapsed >= 2500L || passed.isEmpty()) {
                DiagnosticLog.event("XRAY batch probe | services=${passed.keys.joinToString(",").ifBlank { "-" }} | elapsed=${elapsed}ms")
            }
            passed
        } catch (e: Throwable) {
            DiagnosticLog.event("XRAY batch probe FAILED | ${e.javaClass.simpleName}: ${e.message}")
            emptyMap()
        }
    }

    fun measureOutboundDelay(config: String, testUrl: String): Long {
        if (!initialized.get()) {
            return -1L
        }
        val started = System.currentTimeMillis()
        return try {
            // Each call creates and closes its own Xray core instance. Allow the bounded
            // checker worker pool to run independent probes concurrently.
            val result = Libv2ray.measureOutboundDelay(config, testUrl)
            val elapsed = System.currentTimeMillis() - started
            if (elapsed >= 2500L || result <= 0L) {
                DiagnosticLog.event("XRAY probe | ${testUrl.substringAfter("://").substringBefore("/")} | result=$result | elapsed=${elapsed}ms")
            }
            result
        } catch (e: Throwable) {
            DiagnosticLog.event("XRAY probe FAILED | ${testUrl.substringAfter("://").substringBefore("/")} | ${e.javaClass.simpleName}: ${e.message}")
            -1L
        }
    }
}
