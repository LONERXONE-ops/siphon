package com.lonerxone.siphon.ui.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.lonerxone.siphon.data.engine.MediaDetector
import com.lonerxone.siphon.data.engine.model.MediaKind
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.util.UUID

data class SniffedMedia(
    val url: String,
    val kind: String,
    val referer: String,
    val isMp4Gif: Boolean = false,
    val isPoster: Boolean = false,
    val thumbnailUrl: String? = null
)

data class LongPressTarget(
    val url: String,
    val isImage: Boolean
)

class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    val webView: SiphonWebView
) {
    var currentUrl by mutableStateOf("")
    var urlText by mutableStateOf("")
    var progress by mutableIntStateOf(100)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var pageTitle by mutableStateOf("New tab")
    var showStart by mutableStateOf(true)
    var desktopMode by mutableStateOf(false)
    var lastPageUrl: String = ""
    val found = mutableStateListOf<SniffedMedia>()

    fun addFound(
        url: String,
        kind: String,
        referer: String,
        isMp4Gif: Boolean = false,
        isPoster: Boolean = false
    ) {
        if (found.size >= 80) return
        val key = url.substringBefore("?")
        if (found.any { it.url.substringBefore("?") == key }) return

        val posterFlag = isPoster || MediaDetector.isTwitterVideoPosterUrl(url)
        val mp4GifFlag = isMp4Gif || MediaDetector.isTweetGifVideoUrl(url)
        val normalizedKind = when {
            mp4GifFlag -> "GIF"
            posterFlag -> "IMAGE"
            else -> kind
        }

        // Never offer a poster frame when a real GIF/video variant is already detected.
        if (posterFlag) {
            val existingGifIdx = found.indexOfFirst { it.isMp4Gif || it.kind == "GIF" || it.kind == "VIDEO" }
            if (existingGifIdx >= 0) {
                val existing = found[existingGifIdx]
                if (existing.thumbnailUrl.isNullOrBlank()) {
                    found[existingGifIdx] = existing.copy(thumbnailUrl = url)
                }
                return
            }
        }

        // When a real GIF/video arrives, remove any previously captured poster frames and keep one as thumbnail.
        var thumb: String? = null
        if (mp4GifFlag || normalizedKind == "GIF" || normalizedKind == "VIDEO") {
            val posters = found.filter { it.isPoster }
            if (posters.isNotEmpty()) {
                thumb = posters.first().url
                found.removeAll(posters)
            }
        }

        found.add(
            SniffedMedia(
                url = url,
                kind = normalizedKind,
                referer = referer,
                isMp4Gif = mp4GifFlag,
                isPoster = posterFlag,
                thumbnailUrl = thumb
            )
        )
    }
}

/** Reactive browser UI state backed by real multi-tab instances. */
object BrowserState {
    val tabs = mutableStateListOf<BrowserTab>()
    var activeTabId by mutableStateOf<String?>(null)
    var openFoundSheet by mutableStateOf(false)
    var userAgent by mutableStateOf("")
    var adBlockEnabled by mutableStateOf(true)
    val popupAllowedHosts = mutableStateListOf<String>()
    val bookmarks = mutableStateListOf<BrowserBookmark>()
    val history = mutableStateListOf<BrowserHistoryEntry>()
    var longPressTarget by mutableStateOf<LongPressTarget?>(null)
    var blockedPopupHost by mutableStateOf<String?>(null)
    var pendingUrl by mutableStateOf<String?>(null)

    // Fullscreen video state
    var customFullscreenView by mutableStateOf<View?>(null)
    var customFullscreenCallback: WebChromeClient.CustomViewCallback? = null

    val activeTab: BrowserTab?
        get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.firstOrNull()
}

private val SCAN_JS = """
(function() {
  var out = [];
  function isGif(u) {
    var l = (u || '').toLowerCase();
    var p = l.split('?')[0];
    return p.endsWith('.gif') || p.endsWith('.apng') || /[?&](format|fm|f)=gif(&|$)/.test(l) || l.indexOf('tweet_video/') !== -1;
  }
  function isPoster(u) {
    var l = (u || '').toLowerCase();
    return l.indexOf('tweet_video_thumb') !== -1 || l.indexOf('ext_tw_video_thumb') !== -1 || l.indexOf('amplify_video_thumb') !== -1;
  }
  function add(kind, u) {
    if (!u || u.indexOf('http') !== 0) return;
    if (isPoster(u)) { out.push('POSTER|' + u); return; }
    if (isGif(u)) kind = 'GIF';
    out.push(kind + '|' + u);
  }
  document.querySelectorAll('video').forEach(function(v) {
    add('VIDEO', v.currentSrc || v.src || v.getAttribute('data-src'));
    v.querySelectorAll('source').forEach(function(s) { add('VIDEO', s.src || s.getAttribute('data-src')); });
  });
  document.querySelectorAll('audio').forEach(function(a) {
    add('AUDIO', a.currentSrc || a.src);
    a.querySelectorAll('source').forEach(function(s) { add('AUDIO', s.src); });
  });
  document.querySelectorAll('picture source').forEach(function(s) {
    var ss = s.srcset || s.getAttribute('data-srcset') || '';
    if (ss) {
      var last = ss.split(',').pop().trim().split(/\s+/)[0];
      add('IMAGE', last);
    }
  });
  document.querySelectorAll('img').forEach(function(i) {
    var u = i.currentSrc || i.src || i.getAttribute('data-src') || i.getAttribute('data-original');
    if (!u) return;
    if (isGif(u) || ((i.naturalWidth || 0) >= 120 && (i.naturalHeight || 0) >= 120)) {
      add('IMAGE', u);
    }
  });
  var ogImg = document.querySelector('meta[property="og:image"]');
  if (ogImg) { add('IMAGE', ogImg.content); }
  var ogVid = document.querySelector('meta[property="og:video"], meta[property="og:video:secure_url"], meta[name="twitter:player:stream"]');
  if (ogVid && ogVid.content && /\.(mp4|webm|m4v|mov|m3u8)(\?|$)/i.test(ogVid.content)) {
    add('VIDEO', ogVid.content);
  }
  return out.join('\n');
})();
"""

private val adTrackerHosts = setOf(
    "doubleclick.net", "googlesyndication.com", "googleadservices.com",
    "google-analytics.com", "googletagmanager.com", "adservice.google.com",
    "pagead2.googlesyndication.com", "adnxs.com", "adsrvr.org",
    "amazon-adsystem.com", "taboola.com", "outbrain.com", "criteo.com",
    "pubmatic.com", "rubiconproject.com", "openx.net", "scorecardresearch.com",
    "quantserve.com", "hotjar.com", "mixpanel.com", "segment.io",
    "facebook.net", "connect.facebook.net", "pixel.facebook.com",
    "ads.twitter.com", "analytics.tiktok.com", "popads.net", "propellerads.com",
    "exoclick.com", "juicyads.com", "trafficjunky.net"
)

private val junkMarkers = listOf(
    "doubleclick", "googlesyndication", "adservice", "/ads/", "adsystem",
    "analytics", "tracking", "beacon", "pixel", "telemetry", "/ping"
)

private fun isAdOrTracker(url: String): Boolean {
    return try {
        val host = Uri.parse(url).host?.lowercase() ?: return false
        adTrackerHosts.any { host == it || host.endsWith(".$it") }
    } catch (_: Exception) {
        false
    }
}

private fun classifyWithSharedDetector(url: String, referer: String): SniffedMedia? {
    val lower = url.substringBefore("#").lowercase()
    if (junkMarkers.any { lower.contains(it) }) return null
    val path = lower.substringBefore("?")
    if (path.endsWith(".m3u8") || path.endsWith(".mpd")) {
        return SniffedMedia(url = url, kind = "STREAM", referer = referer)
    }
    val detected = MediaDetector.classifyUrl(url = url, referer = referer) ?: return null
    val kindStr = when (detected.kind) {
        MediaKind.GIF -> "GIF"
        MediaKind.VIDEO -> "VIDEO"
        MediaKind.IMAGE -> "IMAGE"
        MediaKind.AUDIO -> "AUDIO"
        MediaKind.FILE -> "FILE"
    }
    return SniffedMedia(
        url = detected.url,
        kind = kindStr,
        referer = referer,
        isMp4Gif = detected.isMp4Gif,
        isPoster = detected.isPoster
    )
}

private fun errorHtml(url: String, reason: String): String {
    val safeUrl = url.replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    val safeReason = reason.replace("<", "&lt;").replace(">", "&gt;")
    return """<html><head><meta name="viewport" content="width=device-width, initial-scale=1"></head><body style="background:#000;color:#F5F5F7;font-family:sans-serif;padding:28px"><h2 style="margin-top:48px">Could not open this page</h2><p style="color:#9A9AA3">$safeReason</p><p style="color:#5C5C64;word-break:break-all;font-size:12px">$safeUrl</p><p><a href="$safeUrl" style="color:#F5F5F7">Try again</a></p></body></html>"""
}

private const val DESKTOP_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

/**
 * Owns all live BrowserTab WebView instances so switching tabs keeps scroll position and state.
 */
object BrowserHolder {
    private var defaultMobileUa: String = ""
    private var storageLoaded = false
    private var appCtx: Context? = null

    fun current(): SiphonWebView? = BrowserState.activeTab?.webView

    fun liveUrl(): String {
        val tab = BrowserState.activeTab ?: return ""
        val url = tab.webView.url
        return if (!url.isNullOrBlank() && url != "about:blank") url else tab.currentUrl
    }

    fun warmUp(appContext: Context) {
        appCtx = appContext.applicationContext
        ensureStorageLoaded(appContext)
        if (BrowserState.tabs.isEmpty()) {
            createTab(MutableContextWrapper(appContext), initialUrl = null, select = true)
        }
    }

    private fun ensureStorageLoaded(context: Context) {
        if (storageLoaded) return
        storageLoaded = true
        BrowserState.adBlockEnabled = BrowserStorage.isAdBlockEnabled(context)
        BrowserState.popupAllowedHosts.clear()
        BrowserState.popupAllowedHosts.addAll(BrowserStorage.getPopupAllowedHosts(context))
        BrowserState.bookmarks.clear()
        BrowserState.bookmarks.addAll(BrowserStorage.loadBookmarks(context))
        BrowserState.history.clear()
        BrowserState.history.addAll(BrowserStorage.loadHistory(context))
    }

    fun ensureActiveTab(context: Context): BrowserTab {
        appCtx = context.applicationContext
        ensureStorageLoaded(context)
        val existing = BrowserState.activeTab
        if (existing != null) {
            (existing.webView.context as? MutableContextWrapper)?.baseContext = context
            return existing
        }
        return createTab(context, initialUrl = null, select = true)
    }

    fun newTab(context: Context, url: String? = null, select: Boolean = true): BrowserTab {
        appCtx = context.applicationContext
        ensureStorageLoaded(context)
        return createTab(context, initialUrl = url, select = select)
    }

    fun selectTab(tabId: String) {
        if (BrowserState.tabs.any { it.id == tabId }) {
            BrowserState.activeTab?.webView?.onPause()
            BrowserState.activeTabId = tabId
            BrowserState.activeTab?.webView?.onResume()
        }
    }

    fun closeTab(context: Context, tabId: String) {
        val idx = BrowserState.tabs.indexOfFirst { it.id == tabId }
        if (idx < 0) return
        val removed = BrowserState.tabs.removeAt(idx)
        try {
            (removed.webView.parent as? ViewGroup)?.removeView(removed.webView)
            removed.webView.stopLoading()
            removed.webView.destroy()
        } catch (_: Exception) {
        }
        if (BrowserState.tabs.isEmpty()) {
            createTab(context, initialUrl = null, select = true)
        } else if (BrowserState.activeTabId == tabId) {
            val next = BrowserState.tabs[idx.coerceAtMost(BrowserState.tabs.lastIndex)]
            BrowserState.activeTabId = next.id
        }
    }

    fun reorderTab(fromIndex: Int, toIndex: Int) {
        if (fromIndex !in BrowserState.tabs.indices || toIndex !in BrowserState.tabs.indices) return
        if (fromIndex == toIndex) return
        val item = BrowserState.tabs.removeAt(fromIndex)
        BrowserState.tabs.add(toIndex, item)
    }

    fun setDesktopMode(tab: BrowserTab, enabled: Boolean) {
        tab.desktopMode = enabled
        val s = tab.webView.settings
        s.userAgentString = if (enabled) DESKTOP_USER_AGENT else defaultMobileUa.ifBlank { s.userAgentString }
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        if (!tab.showStart && tab.currentUrl.isNotBlank()) {
            tab.webView.reload()
        }
    }

    fun toggleAdBlock(context: Context) {
        val next = !BrowserState.adBlockEnabled
        BrowserState.adBlockEnabled = next
        BrowserStorage.setAdBlockEnabled(context, next)
    }

    fun allowPopupsForHost(context: Context, host: String, allowed: Boolean) {
        BrowserStorage.setPopupAllowedForHost(context, host, allowed)
        BrowserState.popupAllowedHosts.clear()
        BrowserState.popupAllowedHosts.addAll(BrowserStorage.getPopupAllowedHosts(context))
        if (allowed && BrowserState.blockedPopupHost.equals(host, ignoreCase = true)) {
            BrowserState.blockedPopupHost = null
        }
    }

    fun toggleBookmark(context: Context, url: String, title: String) {
        val updated = BrowserStorage.toggleBookmark(context, url, title)
        BrowserState.bookmarks.clear()
        BrowserState.bookmarks.addAll(updated)
    }

    fun clearHistory(context: Context) {
        BrowserStorage.clearHistory(context)
        BrowserState.history.clear()
    }

    fun clearCookiesAndCache(context: Context) {
        BrowserStorage.clearSiteData()
        BrowserState.tabs.forEach { tab ->
            try {
                tab.webView.clearCache(true)
            } catch (_: Exception) {
            }
        }
    }

    fun exitFullscreen() {
        try {
            BrowserState.customFullscreenCallback?.onCustomViewHidden()
        } catch (_: Exception) {
        }
        BrowserState.customFullscreenView = null
        BrowserState.customFullscreenCallback = null
    }

    private fun scanPage(tab: BrowserTab) {
        val view = tab.webView
        view.evaluateJavascript(SCAN_JS) { raw ->
            val text = try {
                (JSONTokener(raw).nextValue() as? String) ?: ""
            } catch (_: Exception) {
                ""
            }
            val referer = view.url ?: ""
            text.split("\n").forEach { line ->
                val idx = line.indexOf('|')
                if (idx > 0) {
                    val rawKind = line.substring(0, idx)
                    val foundUrl = line.substring(idx + 1)
                    val detected = MediaDetector.classifyUrl(foundUrl, referer = referer)
                    val isPoster = rawKind == "POSTER" || detected?.isPoster == true
                    val isMp4Gif = detected?.isMp4Gif == true
                    val finalKind = when {
                        isMp4Gif || detected?.kind == MediaKind.GIF -> "GIF"
                        isPoster -> "IMAGE"
                        else -> rawKind
                    }
                    tab.addFound(foundUrl, finalKind, referer, isMp4Gif = isMp4Gif, isPoster = isPoster)
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createTab(context: Context, initialUrl: String?, select: Boolean): BrowserTab {
        val wrapped = MutableContextWrapper(context)
        val view = SiphonWebView(wrapped)
        view.setBackgroundColor(Color.BLACK)
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)

        val s = view.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.databaseEnabled = true
        s.loadsImagesAutomatically = true
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.setSupportMultipleWindows(false)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.mediaPlaybackRequiresUserGesture = false
        @Suppress("DEPRECATION")
        s.setRenderPriority(WebSettings.RenderPriority.HIGH)

        if (defaultMobileUa.isBlank()) {
            defaultMobileUa = s.userAgentString ?: ""
            BrowserState.userAgent = defaultMobileUa
        }

        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(view, true)

        val tab = BrowserTab(webView = view)

        // Long-press link and image detection
        view.setOnLongClickListener {
            val hit = view.hitTestResult
            val extra = hit.extra
            if (!extra.isNullOrBlank() && (extra.startsWith("http://") || extra.startsWith("https://"))) {
                when (hit.type) {
                    WebView.HitTestResult.IMAGE_TYPE,
                    WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                        BrowserState.longPressTarget = LongPressTarget(extra, isImage = true)
                        return@setOnLongClickListener true
                    }
                    WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                        BrowserState.longPressTarget = LongPressTarget(extra, isImage = false)
                        return@setOnLongClickListener true
                    }
                }
            }
            false
        }

        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val req = request ?: return false
                val uri = req.url
                val scheme = uri.scheme?.lowercase().orEmpty()

                if (scheme == "http" || scheme == "https" || scheme == "about" ||
                    scheme == "data" || scheme == "blob" || scheme == "javascript"
                ) {
                    // Block unsolicited cross-domain popup/redirect when not triggered by user gesture
                    if (req.isForMainFrame && !req.hasGesture() && req.isRedirect) {
                        val currentHost = try { Uri.parse(tab.currentUrl).host?.lowercase() } catch (_: Exception) { null }
                        val targetHost = uri.host?.lowercase()
                        if (!currentHost.isNullOrBlank() && !targetHost.isNullOrBlank() &&
                            currentHost != targetHost &&
                            !targetHost.endsWith(".$currentHost") &&
                            !currentHost.endsWith(".$targetHost") &&
                            BrowserState.popupAllowedHosts.none { it.equals(currentHost, ignoreCase = true) }
                        ) {
                            if (isAdOrTracker(uri.toString())) {
                                view?.post { BrowserState.blockedPopupHost = currentHost }
                                return true
                            }
                        }
                    }
                    return false
                }

                if (scheme == "intent") {
                    val fallback = try {
                        Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                            .getStringExtra("browser_fallback_url")
                    } catch (_: Exception) {
                        null
                    }
                    if (!fallback.isNullOrBlank()) view?.loadUrl(fallback)
                    return true
                }
                return true
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString() ?: return null
                if (BrowserState.adBlockEnabled && request.isForMainFrame == false && isAdOrTracker(url)) {
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                if (view != null) {
                    val referer = request.requestHeaders["Referer"] ?: tab.currentUrl
                    val classified = classifyWithSharedDetector(url, referer)
                    if (classified != null) {
                        view.post {
                            tab.addFound(
                                url = classified.url,
                                kind = classified.kind,
                                referer = classified.referer,
                                isMp4Gif = classified.isMp4Gif,
                                isPoster = classified.isPoster
                            )
                        }
                    }
                }
                return null
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (url != null && url != "about:blank") {
                    tab.lastPageUrl = url
                    tab.currentUrl = url
                    tab.urlText = url
                    tab.showStart = false
                    tab.found.clear()
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (view == null || url == null || url == "about:blank") return
                tab.canGoBack = view.canGoBack()
                tab.canGoForward = view.canGoForward()
                try {
                    CookieManager.getInstance().flush()
                } catch (_: Exception) {
                }
                appCtx?.let { ctx ->
                    val updated = BrowserStorage.recordHistory(ctx, url, tab.pageTitle)
                    BrowserState.history.clear()
                    BrowserState.history.addAll(updated)
                }
                scanPage(tab)
                view.postDelayed({ scanPage(tab) }, 2200)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true && view != null) {
                    val failing = request.url.toString()
                    if (failing.startsWith("http")) {
                        val reason = error?.description?.toString().orEmpty()
                        view.loadDataWithBaseURL(failing, errorHtml(failing, reason), "text/html", "UTF-8", failing)
                    }
                }
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                if (url == "about:blank") return
                tab.canGoBack = view?.canGoBack() == true
                tab.canGoForward = view?.canGoForward() == true

                if (url != null && !isReload && url != tab.lastPageUrl) {
                    tab.lastPageUrl = url
                    tab.currentUrl = url
                    tab.urlText = url
                    tab.showStart = false
                    tab.found.clear()
                    view?.postDelayed({ scanPage(tab) }, 1200)
                }
            }
        }

        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                tab.progress = newProgress
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) tab.pageTitle = title
            }

            override fun onShowCustomView(customView: View?, callback: CustomViewCallback?) {
                if (customView == null) return
                BrowserState.customFullscreenView = customView
                BrowserState.customFullscreenCallback = callback
            }

            override fun onHideCustomView() {
                BrowserState.customFullscreenView = null
                BrowserState.customFullscreenCallback = null
            }
        }

        view.setDownloadListener { url, _, _, _, _ ->
            view.post {
                tab.addFound(url, "FILE", tab.currentUrl)
                BrowserState.openFoundSheet = true
            }
        }

        BrowserState.tabs.add(tab)
        if (select || BrowserState.activeTabId == null) {
            BrowserState.activeTabId = tab.id
        }
        if (!initialUrl.isNullOrBlank()) {
            tab.showStart = false
            tab.urlText = initialUrl
            tab.currentUrl = initialUrl
            view.loadUrl(initialUrl)
        }
        return tab
    }
}
