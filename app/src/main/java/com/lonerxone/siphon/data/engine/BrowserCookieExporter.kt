package com.lonerxone.siphon.data.engine

import android.content.Context
import android.webkit.CookieManager
import java.io.File

/**
 * Exports cookies from the user's in-app WebView session ONLY for X / Twitter
 * to a private on-device Netscape cookie file for local yt-dlp execution.
 *
 * SECURITY: These cookies stay strictly on-device in app cache and are NEVER
 * sent to fxtwitter, vxtwitter, syndication, or any third-party endpoint.
 */
object BrowserCookieExporter {

    private const val COOKIE_FILE_NAME = "x_local_cookies.txt"

    /**
     * Returns a temporary Netscape-format cookie file if the user has an active X/Twitter
     * session in the in-app browser, or null if no cookies are present.
     */
    fun exportXCookies(context: Context): File? {
        return try {
            val cm = CookieManager.getInstance() ?: return null
            val lines = LinkedHashSet<String>()
            val domains = listOf(
                ".x.com" to "https://x.com",
                ".twitter.com" to "https://twitter.com"
            )
            var hasAuthOrGuest = false
            for ((domain, url) in domains) {
                val raw = cm.getCookie(url) ?: continue
                if (raw.isBlank()) continue
                for (pair in raw.split(";")) {
                    val idx = pair.indexOf('=')
                    if (idx <= 0) continue
                    val name = pair.substring(0, idx).trim()
                    val value = pair.substring(idx + 1).trim()
                    if (name.isBlank()) continue
                    if (name == "auth_token" || name == "ct0" || name == "guest_id") {
                        hasAuthOrGuest = true
                    }
                    // Netscape format: domain \t include_subdomains \t path \t secure \t expires \t name \t value
                    lines.add("$domain\tTRUE\t/\tTRUE\t2147483647\t$name\t$value")
                }
            }
            if (lines.isEmpty() || !hasAuthOrGuest) return null
            val dir = File(context.cacheDir, "cookies").apply { mkdirs() }
            val file = File(dir, COOKIE_FILE_NAME)
            file.writeText("# Netscape HTTP Cookie File\n" + lines.joinToString("\n") + "\n")
            file.setReadable(false, false)
            file.setReadable(true, true)
            file
        } catch (_: Throwable) {
            null
        }
    }

    fun hasXLoginCookies(): Boolean {
        return try {
            val cm = CookieManager.getInstance() ?: return false
            val x = cm.getCookie("https://x.com").orEmpty()
            val tw = cm.getCookie("https://twitter.com").orEmpty()
            x.contains("auth_token=") || tw.contains("auth_token=")
        } catch (_: Throwable) {
            false
        }
    }
}
