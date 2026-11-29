package com.lonerxone.siphon.ui.browser

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import org.json.JSONArray
import org.json.JSONObject

data class BrowserBookmark(
    val url: String,
    val title: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class BrowserHistoryEntry(
    val url: String,
    val title: String,
    val visitedAt: Long = System.currentTimeMillis()
)

/**
 * Lightweight persistent storage for browser bookmarks, history, ad-block setting,
 * and per-site popup allowlist.
 */
object BrowserStorage {
    private const val PREFS_NAME = "siphon_browser_data"
    private const val KEY_BOOKMARKS = "bookmarks_json"
    private const val KEY_HISTORY = "history_json"
    private const val KEY_AD_BLOCK = "ad_block_enabled"
    private const val KEY_POPUP_ALLOW = "popup_allow_hosts"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isAdBlockEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AD_BLOCK, true)

    fun setAdBlockEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AD_BLOCK, enabled).apply()
    }

    fun getPopupAllowedHosts(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_POPUP_ALLOW, emptySet())?.toSet() ?: emptySet()

    fun setPopupAllowedForHost(context: Context, host: String, allowed: Boolean) {
        val current = getPopupAllowedHosts(context).toMutableSet()
        val key = host.lowercase().trim()
        if (key.isBlank()) return
        if (allowed) current.add(key) else current.remove(key)
        prefs(context).edit().putStringSet(KEY_POPUP_ALLOW, current).apply()
    }

    fun loadBookmarks(context: Context): List<BrowserBookmark> {
        val raw = prefs(context).getString(KEY_BOOKMARKS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = obj.optString("url")
                if (url.isBlank()) null else BrowserBookmark(
                    url = url,
                    title = obj.optString("title", url),
                    createdAt = obj.optLong("createdAt", 0L)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveBookmarks(context: Context, list: List<BrowserBookmark>) {
        val arr = JSONArray()
        list.take(200).forEach { b ->
            arr.put(
                JSONObject().apply {
                    put("url", b.url)
                    put("title", b.title)
                    put("createdAt", b.createdAt)
                }
            )
        }
        prefs(context).edit().putString(KEY_BOOKMARKS, arr.toString()).apply()
    }

    fun toggleBookmark(context: Context, url: String, title: String): List<BrowserBookmark> {
        val current = loadBookmarks(context).toMutableList()
        val existingIdx = current.indexOfFirst { it.url == url }
        if (existingIdx >= 0) {
            current.removeAt(existingIdx)
        } else {
            current.add(0, BrowserBookmark(url = url, title = title.ifBlank { url }))
        }
        saveBookmarks(context, current)
        return current
    }

    fun loadHistory(context: Context): List<BrowserHistoryEntry> {
        val raw = prefs(context).getString(KEY_HISTORY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = obj.optString("url")
                if (url.isBlank()) null else BrowserHistoryEntry(
                    url = url,
                    title = obj.optString("title", url),
                    visitedAt = obj.optLong("visitedAt", 0L)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun recordHistory(context: Context, url: String, title: String): List<BrowserHistoryEntry> {
        if (url.isBlank() || url == "about:blank") return loadHistory(context)
        val current = loadHistory(context).toMutableList()
        current.removeAll { it.url == url }
        current.add(0, BrowserHistoryEntry(url = url, title = title.ifBlank { url }))
        val trimmed = current.take(250)
        val arr = JSONArray()
        trimmed.forEach { h ->
            arr.put(
                JSONObject().apply {
                    put("url", h.url)
                    put("title", h.title)
                    put("visitedAt", h.visitedAt)
                }
            )
        }
        prefs(context).edit().putString(KEY_HISTORY, arr.toString()).apply()
        return trimmed
    }

    fun clearHistory(context: Context) {
        prefs(context).edit().remove(KEY_HISTORY).apply()
    }

    fun clearSiteData() {
        try {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
        } catch (_: Exception) {
        }
    }
}
