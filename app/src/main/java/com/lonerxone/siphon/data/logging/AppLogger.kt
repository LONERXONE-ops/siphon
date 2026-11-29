package com.lonerxone.siphon.data.logging

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight persistent app & crash logger stored in app-private filesDir
 * so the user can view, copy, or share diagnostics directly from Settings.
 */
object AppLogger {
    private const val LOG_FILE_NAME = "siphon_diagnostics.log"
    private const val MAX_BYTES = 120 * 1024
    private val lock = Any()
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun log(tag: String, message: String) {
        val ctx = appContext ?: return
        val line = "${timeFormat.format(Date())} [$tag] $message\n"
        synchronized(lock) {
            try {
                val file = File(ctx.filesDir, LOG_FILE_NAME)
                if (file.exists() && file.length() > MAX_BYTES) {
                    val tail = file.readText().takeLast(MAX_BYTES / 2)
                    file.writeText(tail)
                }
                file.appendText(line)
            } catch (_: Exception) {
            }
        }
    }

    fun logCrash(threadName: String, stackTrace: String) {
        log("CRASH", "Uncaught exception on thread $threadName\n$stackTrace")
    }

    fun readLogs(context: Context): String {
        synchronized(lock) {
            return try {
                val file = File(context.applicationContext.filesDir, LOG_FILE_NAME)
                if (file.exists()) file.readText().ifBlank { "No log entries recorded yet." }
                else "No log entries recorded yet."
            } catch (_: Exception) {
                "Could not read diagnostic logs."
            }
        }
    }

    fun clearLogs(context: Context) {
        synchronized(lock) {
            try {
                File(context.applicationContext.filesDir, LOG_FILE_NAME).delete()
            } catch (_: Exception) {
            }
        }
    }
}
