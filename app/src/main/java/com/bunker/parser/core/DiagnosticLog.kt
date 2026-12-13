package com.bunker.parser.core

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Small persistent diagnostic journal. Never records full proxy links or credentials. */
object DiagnosticLog {
    private const val TAG = "BunkerParser/Diagnostics"
    private const val MAX_BYTES = 512 * 1024
    private val lock = Any()
    @Volatile private var logFile: File? = null

    fun initialize(context: Context) {
        synchronized(lock) {
            logFile = File(context.applicationContext.filesDir, "diagnostics.log")
            appendLocked("APP start | Android=${Build.VERSION.RELEASE} API=${Build.VERSION.SDK_INT} | ABI=${Build.SUPPORTED_ABIS.joinToString()}")
        }
    }

    fun event(message: String) {
        val clean = message.replace('\n', ' ').replace('\r', ' ').take(900)
        synchronized(lock) { appendLocked(clean) }
    }

    fun report(context: Context): String = synchronized(lock) {
        val file = logFile ?: File(context.applicationContext.filesDir, "diagnostics.log")
        val header = buildString {
            appendLine("=== BUNKER PARSER DIAGNOSTICS ===")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
            appendLine("App: ${context.packageName}")
            appendLine("Generated: ${timestamp()}")
            appendLine("--------------------------------")
        }
        header + if (file.exists()) file.readText().takeLast(450_000) else "Лог пока пуст."
    }

    private fun appendLocked(message: String) {
        val line = "${timestamp()} | $message"
        Log.i(TAG, message)
        val file = logFile ?: return
        try {
            if (file.exists() && file.length() > MAX_BYTES) {
                val tail = file.readText().takeLast(MAX_BYTES / 2)
                file.writeText(tail)
            }
            file.appendText(line + "\n")
        } catch (e: Exception) {
            Log.e(TAG, "Cannot write diagnostic log", e)
        }
    }

    private fun timestamp(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
}
