package com.lonerxone.siphon.ui.browser

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import coil.compose.AsyncImage
import com.lonerxone.siphon.data.db.entity.WaitlistRule
import com.lonerxone.siphon.data.engine.MediaDetector
import com.lonerxone.siphon.data.engine.RequestHeaderRegistry
import com.lonerxone.siphon.data.engine.model.MediaFormat
import com.lonerxone.siphon.data.engine.model.MediaKind
import com.lonerxone.siphon.data.engine.model.MediaMetadata
import com.lonerxone.siphon.ui.components.AnimatedGifPreview
import com.lonerxone.siphon.ui.components.BrandMark
import com.lonerxone.siphon.ui.components.CircleActionButton
import com.lonerxone.siphon.ui.components.PillTextField
import com.lonerxone.siphon.ui.components.SiphonCard
import com.lonerxone.siphon.ui.components.SiphonPrimaryButton
import com.lonerxone.siphon.ui.components.SiphonSecondaryButton
import com.lonerxone.siphon.ui.components.formatFileSize
import com.lonerxone.siphon.ui.components.pressable
import com.lonerxone.siphon.ui.home.HomeViewModel
import com.lonerxone.siphon.ui.theme.AccentError
import com.lonerxone.siphon.ui.theme.AccentSuccess
import com.lonerxone.siphon.ui.theme.AccentWarning
import com.lonerxone.siphon.ui.theme.DarkBackground
import com.lonerxone.siphon.ui.theme.DarkBorder
import com.lonerxone.siphon.ui.theme.DarkElevated
import com.lonerxone.siphon.ui.theme.DarkSurface
import com.lonerxone.siphon.ui.theme.OnAccent
import com.lonerxone.siphon.ui.theme.PrimaryGradientStart
import com.lonerxone.siphon.ui.theme.SiphonMotion
import com.lonerxone.siphon.ui.theme.SiphonPrimaryGradient
import com.lonerxone.siphon.ui.theme.TextMuted
import com.lonerxone.siphon.ui.theme.TextPrimary
import com.lonerxone.siphon.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

private val QUICK_SITES = listOf(
    "YouTube" to "https://m.youtube.com",
    "TikTok" to "https://www.tiktok.com",
    "X" to "https://x.com",
    "Instagram" to "https://www.instagram.com",
    "Facebook" to "https://m.facebook.com",
    "Reddit" to "https://www.reddit.com",
    "Pinterest" to "https://www.pinterest.com",
    "Vimeo" to "https://vimeo.com"
)

private val probePermits = Semaphore(3)

private fun hostOf(url: String): String {
    return try {
        val host = Uri.parse(url).host ?: ""
        if (host.startsWith("www.")) host.substring(4) else host
    } catch (_: Exception) {
        ""
    }
}

private fun extensionOf(url: String, kind: String): String {
    val path = url.substringBefore("?").lowercase()
    val ext = path.substringAfterLast('.', "")
    if (ext.length in 2..5 && ext.all { it.isLetterOrDigit() }) return ext
    return when (kind) {
        "GIF" -> "gif"
        "VIDEO" -> "mp4"
        "AUDIO" -> "mp3"
        "IMAGE" -> "jpg"
        "STREAM" -> "mp4"
        else -> "bin"
    }
}

private fun normalizeInput(input: String): String {
    val t = input.trim()
    return when {
        t.startsWith("http://") || t.startsWith("https://") -> t
        t.contains(" ") || !t.contains(".") -> "https://www.google.com/search?q=" + Uri.encode(t)
        else -> "https://$t"
    }
}

private fun kindLabel(kind: String): String = when (kind) {
    "GIF" -> "GIF"
    "VIDEO" -> "Video"
    "AUDIO" -> "Audio"
    "STREAM" -> "Stream (HLS / DASH)"
    "IMAGE" -> "Image"
    else -> "File"
}

private fun isVideoSiteUrl(url: String): Boolean {
    val lower = url.lowercase()
    return lower.contains("youtube.com") || lower.contains("youtu.be") || lower.contains("tiktok.com") ||
        lower.contains("x.com") || lower.contains("twitter.com") || lower.contains("instagram.com") ||
        lower.contains("reddit.com") || lower.contains("facebook.com") ||
        lower.contains("vimeo.com") || lower.contains("dailymotion.com") || lower.contains("twitch.tv")
}

private suspend fun probeSize(media: SniffedMedia): String? {
    if (media.kind == "STREAM") return "Stream"
    return probePermits.withPermit {
        withContext(Dispatchers.IO) {
            try {
                val conn = (URL(media.url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "HEAD"
                    connectTimeout = 4000
                    readTimeout = 4000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", BrowserState.userAgent.ifBlank { "Mozilla/5.0" })
                    if (media.referer.isNotBlank()) setRequestProperty("Referer", media.referer)
                    val cookie = CookieManager.getInstance().getCookie(media.url)
                    if (!cookie.isNullOrBlank()) setRequestProperty("Cookie", cookie)
                }
                val length = try {
                    conn.contentLengthLong
                } finally {
                    conn.disconnect()
                }
                if (length > 0L) formatFileSize(length) else null
            } catch (_: Exception) {
                null
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    visible: Boolean,
    onOpenDownloads: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val networkState by viewModel.networkState.collectAsState()
    val waitlistRules by viewModel.waitlistRules.collectAsState()
    val defaultRuleId by viewModel.defaultWaitlistRuleId.collectAsState()

    val tab = remember(BrowserState.activeTabId, BrowserState.tabs.size) {
        BrowserHolder.ensureActiveTab(context)
    }

    var showFound by remember { mutableStateOf(false) }
    var showTabsSheet by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var findMatchText by remember { mutableStateOf("") }
    var toast by remember { mutableStateOf<String?>(null) }
    var selectedRuleId by remember(defaultRuleId) { mutableStateOf(defaultRuleId) }

    val fullscreenView = BrowserState.customFullscreenView

    // Handle fullscreen video orientation and immersive mode cleanly
    DisposableEffect(fullscreenView) {
        val activity = context as? Activity
        if (fullscreenView != null && activity != null) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        onDispose {
            if (fullscreenView != null && activity != null) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    fun openUrl(raw: String) {
        val target = normalizeInput(raw)
        tab.showStart = false
        tab.urlText = target
        tab.webView.loadUrl(target)
    }

    fun buildMediaMetadata(media: SniffedMedia, convertMp4ToGif: Boolean = false): Pair<MediaMetadata, MediaFormat> {
        val headers = HashMap<String, String>()
        headers["Referer"] = media.referer.ifBlank { BrowserHolder.liveUrl() }
        if (BrowserState.userAgent.isNotBlank()) headers["User-Agent"] = BrowserState.userAgent
        val cookie = CookieManager.getInstance().getCookie(media.url)
        if (!cookie.isNullOrBlank()) headers["Cookie"] = cookie

        val direct = media.kind != "STREAM"
        RequestHeaderRegistry.put(media.url, headers, direct)

        val shouldConvertGif = media.isMp4Gif && convertMp4ToGif
        val ext = when {
            shouldConvertGif -> "gif"
            media.isMp4Gif -> "mp4"
            else -> extensionOf(media.url, media.kind)
        }
        val mediaKind = when (media.kind) {
            "GIF" -> MediaKind.GIF
            "IMAGE" -> MediaKind.IMAGE
            "AUDIO" -> MediaKind.AUDIO
            "FILE" -> MediaKind.FILE
            else -> MediaKind.VIDEO
        }
        val formatId = when {
            shouldConvertGif -> "gif:convert"
            direct -> "direct"
            else -> "bv*+ba/b"
        }
        val label = when {
            shouldConvertGif -> "GIF (.gif)"
            media.isMp4Gif -> "GIF (MP4)"
            else -> kindLabel(media.kind) + " ($ext)"
        }
        val hasAudio = mediaKind != MediaKind.GIF && mediaKind != MediaKind.IMAGE
        val format = MediaFormat(
            formatId = formatId,
            label = label,
            ext = ext,
            fileSizeApprox = 0L,
            isAudioOnly = media.kind == "AUDIO",
            kind = mediaKind,
            previewUrl = media.url,
            sourceUrl = media.url,
            isMp4Gif = media.isMp4Gif,
            hasAudio = hasAudio
        )
        val meta = MediaMetadata(
            url = media.url,
            title = tab.pageTitle.ifBlank { hostOf(media.url) }.take(80),
            thumbnailUrl = media.thumbnailUrl ?: if (media.kind == "IMAGE" || (media.kind == "GIF" && !media.isMp4Gif)) media.url else null,
            durationSeconds = 0L,
            site = hostOf(media.url),
            formats = listOf(format),
            isDirectFile = direct,
            hasAudio = hasAudio
        )
        return meta to format
    }

    fun startDownload(media: SniffedMedia, parkToWaitlist: Boolean, convertMp4ToGif: Boolean = false) {
        val (meta, format) = buildMediaMetadata(media, convertMp4ToGif = convertMp4ToGif)
        if (parkToWaitlist) {
            viewModel.downloadLater(meta, format.formatId, format.label, selectedRuleId)
            toast = "Parked to waitlist"
        } else {
            viewModel.onDownloadNowClicked(meta, format.formatId, format.label)
            if (networkState.isWifi) toast = "Added to downloads"
        }
    }

    BackHandler(enabled = visible && (fullscreenView != null || showFindBar || tab.canGoBack || !tab.showStart)) {
        when {
            fullscreenView != null -> BrowserHolder.exitFullscreen()
            showFindBar -> {
                showFindBar = false
                findQuery = ""
                tab.webView.clearMatches()
            }
            !tab.showStart && tab.webView.canGoBack() -> tab.webView.goBack()
            else -> tab.showStart = true
        }
    }

    // Keep scroll position, tabs, and session alive across tab switches
    LaunchedEffect(visible, tab.id) {
        if (visible) {
            tab.webView.onResume()
            tab.webView.resumeTimers()
        } else {
            showFound = false
            toast = null
            tab.webView.onPause()
            tab.webView.pauseTimers()
            try {
                CookieManager.getInstance().flush()
            } catch (_: Exception) {
            }
        }
    }

    LaunchedEffect(BrowserState.openFoundSheet) {
        if (BrowserState.openFoundSheet) {
            showFound = true
            BrowserState.openFoundSheet = false
        }
    }

    LaunchedEffect(BrowserState.pendingUrl, visible) {
        val pending = BrowserState.pendingUrl
        if (visible && !pending.isNullOrBlank()) {
            BrowserState.pendingUrl = null
            openUrl(pending)
        }
    }

    LaunchedEffect(toast) {
        if (toast != null) {
            delay(3200)
            toast = null
        }
    }

    // Fullscreen video overlay takes over the whole screen cleanly
    if (fullscreenView != null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        (fullscreenView.parent as? ViewGroup)?.removeView(fullscreenView)
                        addView(
                            fullscreenView,
                            ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                }
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
                    .clickable { BrowserHolder.exitFullscreen() },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Close, contentDescription = "Exit fullscreen", tint = Color.White)
            }
        }
        return
    }

    val isSecure = tab.currentUrl.startsWith("https://")
    val isInsecureHttp = tab.currentUrl.startsWith("http://")
    val isLoading = tab.progress in 1..99 && !tab.showStart
    val isBookmarked = BrowserState.bookmarks.any { it.url == tab.currentUrl }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .imePadding()
    ) {
        // Clean compact pure-black address bar (maximum vertical space for web content)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DarkBackground)
                .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PillTextField(
                value = tab.urlText,
                onValueChange = { tab.urlText = it },
                placeholder = "Search or type a URL",
                modifier = Modifier.weight(1f),
                leading = {
                    Icon(
                        imageVector = when {
                            isSecure -> Icons.Default.Lock
                            isInsecureHttp -> Icons.Default.LockOpen
                            else -> Icons.Default.Search
                        },
                        contentDescription = null,
                        tint = when {
                            isSecure -> AccentSuccess
                            isInsecureHttp -> AccentWarning
                            else -> TextSecondary
                        },
                        modifier = Modifier.size(16.dp)
                    )
                },
                trailing = {
                    if (!tab.showStart) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable {
                                    if (isLoading) tab.webView.stopLoading() else tab.webView.reload()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isLoading) Icons.Default.Close else Icons.Default.Refresh,
                                contentDescription = if (isLoading) "Stop" else "Reload",
                                tint = TextSecondary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                },
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
                onImeAction = {
                    if (tab.urlText.isNotBlank()) openUrl(tab.urlText)
                }
            )

            // Compact inline tab switcher button
            Box(
                modifier = Modifier
                    .pressable(onClick = { showTabsSheet = true })
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(DarkSurface)
                    .border(1.dp, DarkBorder, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(21.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .border(1.5.dp, TextPrimary, RoundedCornerShape(5.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${BrowserState.tabs.size}",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimary
                    )
                }
            }
        }

        // Animated find in page bar
        AnimatedVisibility(
            visible = showFindBar,
            enter = expandVertically(SiphonMotion.sizeSpring()) + fadeIn(SiphonMotion.fastTween(160)),
            exit = shrinkVertically(SiphonMotion.sizeSpring()) + fadeOut(SiphonMotion.fastTween(120))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DarkSurface)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = findQuery,
                    onValueChange = { q ->
                        findQuery = q
                        if (q.isBlank()) {
                            tab.webView.clearMatches()
                            findMatchText = ""
                        } else {
                            tab.webView.setFindListener { active, total, _ ->
                                findMatchText = if (total > 0) "${active + 1}/$total" else "0/0"
                            }
                            tab.webView.findAllAsync(q)
                        }
                    },
                    placeholder = { Text("Find in page", color = TextMuted, fontSize = 13.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = DarkBackground,
                        unfocusedContainerColor = DarkBackground,
                        focusedBorderColor = TextSecondary,
                        unfocusedBorderColor = DarkBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        cursorColor = TextPrimary
                    )
                )
                if (findMatchText.isNotBlank()) {
                    Text(findMatchText, fontSize = 11.sp, color = TextSecondary)
                }
                ToolIcon(Icons.Default.KeyboardArrowUp, "Previous", true) { tab.webView.findNext(false) }
                ToolIcon(Icons.Default.KeyboardArrowDown, "Next", true) { tab.webView.findNext(true) }
                ToolIcon(Icons.Default.Close, "Close", true) {
                    showFindBar = false
                    findQuery = ""
                    findMatchText = ""
                    tab.webView.clearMatches()
                }
            }
        }

        // Animated blocked popup banner with per-site allow toggle
        val blockedHost = BrowserState.blockedPopupHost
        AnimatedVisibility(
            visible = !blockedHost.isNullOrBlank(),
            enter = expandVertically(SiphonMotion.sizeSpring()) + fadeIn(SiphonMotion.fastTween(160)),
            exit = shrinkVertically(SiphonMotion.sizeSpring()) + fadeOut(SiphonMotion.fastTween(120))
        ) {
            if (!blockedHost.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DarkElevated)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Blocked redirect on $blockedHost",
                        fontSize = 11.5.sp,
                        color = TextSecondary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = { BrowserHolder.allowPopupsForHost(context, blockedHost, true) }) {
                        Text("Allow site", color = TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Dismiss",
                        tint = TextSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { BrowserState.blockedPopupHost = null }
                    )
                }
            }
        }

        if (isLoading) {
            LinearProgressIndicator(
                progress = { tab.progress / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = TextPrimary,
                trackColor = DarkBorder
            )
        } else {
            Spacer(modifier = Modifier.height(2.dp))
        }

        // Page container: hosts active tab's SiphonWebView inside top-gated SwipeRefreshLayout
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    SwipeRefreshLayout(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        setProgressBackgroundColorSchemeColor(android.graphics.Color.parseColor("#151518"))
                        setColorSchemeColors(android.graphics.Color.WHITE)
                    }
                },
                update = { swipe ->
                    val currentWeb = tab.webView
                    if (currentWeb.parent !== swipe) {
                        for (i in swipe.childCount - 1 downTo 0) {
                            val child = swipe.getChildAt(i)
                            if (child is SiphonWebView) swipe.removeView(child)
                        }
                        (currentWeb.parent as? ViewGroup)?.removeView(currentWeb)
                        swipe.addView(
                            currentWeb,
                            ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        )
                    }
                    swipe.setOnChildScrollUpCallback { _, _ ->
                        currentWeb.scrollY > 0 || currentWeb.canScrollVertically(-1)
                    }
                    currentWeb.onTopStateChanged = { atTop ->
                        swipe.isEnabled = atTop && !tab.showStart
                    }
                    swipe.setOnRefreshListener {
                        currentWeb.reload()
                        swipe.postDelayed({ swipe.isRefreshing = false }, 700)
                    }
                    swipe.isEnabled = !tab.showStart &&
                        currentWeb.scrollY <= 0 &&
                        !currentWeb.canScrollVertically(-1)
                    if (tab.progress >= 100 && swipe.isRefreshing) {
                        swipe.isRefreshing = false
                    }
                }
            )

            if (tab.showStart) {
                StartPage(onOpen = { openUrl(it) })
            }

            // Floating "found media" action button (pure monochrome, zero clutter)
            androidx.compose.animation.AnimatedVisibility(
                visible = tab.found.isNotEmpty() && !tab.showStart,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(14.dp),
                enter = scaleIn(SiphonMotion.fastTween(150), initialScale = 0.88f) + fadeIn(SiphonMotion.fastTween(150)),
                exit = scaleOut(SiphonMotion.fastTween(110), targetScale = 0.9f) + fadeOut(SiphonMotion.fastTween(110))
            ) {
                Row(
                    modifier = Modifier
                        .pressable(onClick = { showFound = true })
                        .clip(RoundedCornerShape(16.dp))
                        .background(SiphonPrimaryGradient)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        tint = OnAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Text(
                        text = "${tab.found.size} media",
                        color = OnAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }

            val message = toast
            if (message != null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 76.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(DarkElevated)
                        .border(1.dp, DarkBorder, RoundedCornerShape(20.dp))
                        .clickable {
                            toast = null
                            onOpenDownloads()
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(text = message, color = TextPrimary, fontSize = 13.sp)
                    Spacer(modifier = Modifier.width(14.dp))
                    Text(
                        text = "VIEW",
                        color = TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }

        // Flat pure-black bottom browser bar with single 1dp hairline top divider
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(DarkBorder)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(DarkBackground)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                ToolIcon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tab.canGoBack) { tab.webView.goBack() }
                ToolIcon(Icons.AutoMirrored.Filled.ArrowForward, "Forward", tab.canGoForward) { tab.webView.goForward() }
                ToolIcon(Icons.Default.Home, "Start page", true) { tab.showStart = true }
                ToolIcon(Icons.Default.Add, "New tab", true) { BrowserHolder.newTab(context) }

                // More menu
                Box {
                    ToolIcon(Icons.Default.MoreVert, "More options", true) { showMoreMenu = true }
                    DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                        if (!tab.showStart && tab.currentUrl.isNotBlank()) {
                            DropdownMenuItem(
                                text = { Text(if (isBookmarked) "Remove bookmark" else "Add bookmark") },
                                leadingIcon = {
                                    Icon(
                                        if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    showMoreMenu = false
                                    BrowserHolder.toggleBookmark(context, tab.currentUrl, tab.pageTitle)
                                    toast = if (isBookmarked) "Bookmark removed" else "Bookmarked"
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Find in page") },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                onClick = {
                                    showMoreMenu = false
                                    showFindBar = true
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(if (tab.desktopMode) "Mobile site" else "Desktop site") },
                            leadingIcon = { Icon(Icons.Default.DesktopWindows, contentDescription = null) },
                            onClick = {
                                showMoreMenu = false
                                BrowserHolder.setDesktopMode(tab, !tab.desktopMode)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Bookmarks (${BrowserState.bookmarks.size})") },
                            leadingIcon = { Icon(Icons.Default.Bookmark, contentDescription = null) },
                            onClick = {
                                showMoreMenu = false
                                showBookmarksSheet = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("History") },
                            leadingIcon = { Icon(Icons.Default.History, contentDescription = null) },
                            onClick = {
                                showMoreMenu = false
                                showHistorySheet = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(if (BrowserState.adBlockEnabled) "Ad blocker: On" else "Ad blocker: Off") },
                            leadingIcon = { Icon(Icons.Default.Shield, contentDescription = null) },
                            onClick = {
                                showMoreMenu = false
                                BrowserHolder.toggleAdBlock(context)
                                toast = if (BrowserState.adBlockEnabled) "Ad blocker enabled" else "Ad blocker paused"
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                Row(
                    modifier = Modifier
                        .pressable(enabled = !tab.showStart, onClick = {
                            val live = BrowserHolder.liveUrl()
                            if (live.isNotBlank()) viewModel.fetchLinkInfo(live)
                        })
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (tab.showStart) DarkSurface else Color.White)
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        tint = if (tab.showStart) TextMuted else OnAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Inspect",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (tab.showStart) TextMuted else OnAccent
                    )
                }
            }
        }
    }

    // ---- Found Media Sheet (Download now OR Park to waitlist with rule picker)
    if (showFound) {
        var foundFilter by remember { mutableStateOf("ALL") }
        val allFound = tab.found.toList()
        val hasMultipleKinds = allFound.map { it.kind }.distinct().size > 1
        val filteredFound = when (foundFilter) {
            "VIDEO" -> allFound.filter { it.kind == "VIDEO" || it.kind == "STREAM" }
            "GIF" -> allFound.filter { it.kind == "GIF" }
            "AUDIO" -> allFound.filter { it.kind == "AUDIO" }
            "IMAGE" -> allFound.filter { it.kind == "IMAGE" }
            else -> allFound
        }

        ModalBottomSheet(
            onDismissRequest = { showFound = false },
            containerColor = DarkSurface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text("Found on this page", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Text("${allFound.size} items detected", fontSize = 12.sp, color = TextSecondary)

                if (hasMultipleKinds) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("ALL" to "All", "VIDEO" to "Video", "GIF" to "GIFs", "AUDIO" to "Audio", "IMAGE" to "Images").forEach { (key, lbl) ->
                            val active = foundFilter == key
                            Box(
                                modifier = Modifier
                                    .pressable(onClick = { foundFilter = key })
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(if (active) PrimaryGradientStart else DarkElevated)
                                    .border(1.dp, if (active) PrimaryGradientStart else DarkBorder, RoundedCornerShape(16.dp))
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = lbl,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = if (active) OnAccent else TextSecondary
                                )
                            }
                        }
                    }
                }

                if (waitlistRules.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    InlineRulePicker(
                        rules = waitlistRules,
                        selectedRuleId = selectedRuleId,
                        onSelect = { selectedRuleId = it }
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (filteredFound.isEmpty()) {
                    Text(
                        text = if (isVideoSiteUrl(BrowserHolder.liveUrl())) {
                            "Videos on this site are read by Inspect. Open a video and tap Inspect."
                        } else {
                            "Nothing in this category yet. Press play on the media or scroll the page."
                        },
                        fontSize = 13.sp,
                        color = TextSecondary
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filteredFound, key = { it.url }) { media ->
                            FoundRow(
                                media = media,
                                onDownloadNow = { convertToGif ->
                                    startDownload(media, parkToWaitlist = false, convertMp4ToGif = convertToGif)
                                    showFound = false
                                },
                                onParkLater = { convertToGif ->
                                    startDownload(media, parkToWaitlist = true, convertMp4ToGif = convertToGif)
                                    showFound = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    // ---- Long-press link / image menu
    val longPress = BrowserState.longPressTarget
    if (longPress != null) {
        ModalBottomSheet(
            onDismissRequest = { BrowserState.longPressTarget = null },
            containerColor = DarkSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (longPress.isImage) "Image options" else "Link options",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
                Text(
                    text = longPress.url,
                    fontSize = 11.sp,
                    color = TextMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (waitlistRules.isNotEmpty()) {
                    InlineRulePicker(
                        rules = waitlistRules,
                        selectedRuleId = selectedRuleId,
                        onSelect = { selectedRuleId = it }
                    )
                }

                SiphonPrimaryButton(
                    text = "Download with SIPHON",
                    onClick = {
                        BrowserState.longPressTarget = null
                        if (longPress.isImage) {
                            val detected = MediaDetector.classifyUrl(longPress.url, referer = tab.currentUrl)
                            val kindStr = when (detected?.kind) {
                                MediaKind.GIF -> "GIF"
                                MediaKind.VIDEO -> "VIDEO"
                                MediaKind.AUDIO -> "AUDIO"
                                else -> "IMAGE"
                            }
                            startDownload(
                                SniffedMedia(
                                    url = longPress.url,
                                    kind = kindStr,
                                    referer = tab.currentUrl,
                                    isMp4Gif = detected?.isMp4Gif == true
                                ),
                                parkToWaitlist = false
                            )
                        } else {
                            viewModel.fetchLinkInfo(longPress.url)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                SiphonSecondaryButton(
                    text = "Park to waitlist",
                    onClick = {
                        BrowserState.longPressTarget = null
                        if (longPress.isImage) {
                            val detected = MediaDetector.classifyUrl(longPress.url, referer = tab.currentUrl)
                            val kindStr = when (detected?.kind) {
                                MediaKind.GIF -> "GIF"
                                MediaKind.VIDEO -> "VIDEO"
                                MediaKind.AUDIO -> "AUDIO"
                                else -> "IMAGE"
                            }
                            startDownload(
                                SniffedMedia(
                                    url = longPress.url,
                                    kind = kindStr,
                                    referer = tab.currentUrl,
                                    isMp4Gif = detected?.isMp4Gif == true
                                ),
                                parkToWaitlist = true
                            )
                        } else {
                            viewModel.quickParkUrl(longPress.url, selectedRuleId)
                            toast = "Parked to waitlist"
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    icon = { Icon(Icons.Default.Schedule, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(16.dp)) }
                )

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SiphonSecondaryButton(
                        text = "Open in new tab",
                        onClick = {
                            BrowserState.longPressTarget = null
                            BrowserHolder.newTab(context, url = longPress.url, select = true)
                        },
                        modifier = Modifier.weight(1f),
                        icon = { Icon(Icons.Default.OpenInNew, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(16.dp)) }
                    )
                    SiphonSecondaryButton(
                        text = "Copy link",
                        onClick = {
                            BrowserState.longPressTarget = null
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("URL", longPress.url))
                            toast = "Link copied"
                        },
                        modifier = Modifier.weight(1f),
                        icon = { Icon(Icons.Default.ContentCopy, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(16.dp)) }
                    )
                }
            }
        }
    }

    // ---- Tabs Manager Sheet (open, switch, close, reorder)
    if (showTabsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showTabsSheet = false },
            containerColor = DarkSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Tabs (${BrowserState.tabs.size})", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                    SiphonPrimaryButton(
                        text = "New tab",
                        onClick = {
                            BrowserHolder.newTab(context)
                            showTabsSheet = false
                        }
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                LazyColumn(
                    modifier = Modifier.heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(BrowserState.tabs.toList(), key = { _, t -> t.id }) { idx, item ->
                        val isActive = item.id == BrowserState.activeTabId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isActive) DarkElevated else DarkBackground)
                                .border(1.dp, if (isActive) TextPrimary else DarkBorder, RoundedCornerShape(14.dp))
                                .clickable {
                                    BrowserHolder.selectTab(item.id)
                                    showTabsSheet = false
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.pageTitle.ifBlank { "Start page" },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = item.currentUrl.ifBlank { "New tab" },
                                    fontSize = 11.sp,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (idx > 0) {
                                ToolIcon(Icons.Default.KeyboardArrowUp, "Move up", true) {
                                    BrowserHolder.reorderTab(idx, idx - 1)
                                }
                            }
                            if (idx < BrowserState.tabs.lastIndex) {
                                ToolIcon(Icons.Default.KeyboardArrowDown, "Move down", true) {
                                    BrowserHolder.reorderTab(idx, idx + 1)
                                }
                            }
                            ToolIcon(Icons.Default.Close, "Close tab", true) {
                                BrowserHolder.closeTab(context, item.id)
                            }
                        }
                    }
                }
            }
        }
    }

    // ---- Bookmarks Sheet
    if (showBookmarksSheet) {
        ModalBottomSheet(
            onDismissRequest = { showBookmarksSheet = false },
            containerColor = DarkSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text("Bookmarks", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Spacer(modifier = Modifier.height(12.dp))
                if (BrowserState.bookmarks.isEmpty()) {
                    Text("No bookmarks saved yet.", fontSize = 13.sp, color = TextSecondary)
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(BrowserState.bookmarks.toList(), key = { it.url }) { b ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(DarkElevated)
                                    .clickable {
                                        openUrl(b.url)
                                        showBookmarksSheet = false
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(b.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(b.url, fontSize = 11.sp, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                ToolIcon(Icons.Default.Close, "Remove", true) {
                                    BrowserHolder.toggleBookmark(context, b.url, b.title)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ---- History & Clear Data Sheet
    if (showHistorySheet) {
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            containerColor = DarkSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("History", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                    Row {
                        TextButton(onClick = {
                            BrowserHolder.clearHistory(context)
                            toast = "History cleared"
                        }) {
                            Text("Clear history", color = AccentError, fontSize = 12.sp)
                        }
                        TextButton(onClick = {
                            BrowserHolder.clearCookiesAndCache(context)
                            toast = "Cookies and cache cleared"
                        }) {
                            Text("Clear site data", color = TextSecondary, fontSize = 12.sp)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                if (BrowserState.history.isEmpty()) {
                    Text("No browsing history yet.", fontSize = 13.sp, color = TextSecondary)
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(BrowserState.history.toList(), key = { "${it.url}_${it.visitedAt}" }) { h ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(DarkElevated)
                                    .clickable {
                                        openUrl(h.url)
                                        showHistorySheet = false
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Text(h.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(h.url, fontSize = 11.sp, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineRulePicker(
    rules: List<WaitlistRule>,
    selectedRuleId: String?,
    onSelect: (String?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val label = selectedRuleId?.let { id -> rules.firstOrNull { it.id == id }?.name } ?: "Any Wi-Fi"
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Waitlist rule", fontSize = 12.sp, color = TextSecondary)
        Box {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(DarkElevated)
                    .border(1.dp, DarkBorder, RoundedCornerShape(12.dp))
                    .clickable { expanded = true }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text("$label ▾", fontSize = 12.sp, color = TextPrimary, fontWeight = FontWeight.Medium)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(text = { Text("Any Wi-Fi") }, onClick = { expanded = false; onSelect(null) })
                rules.forEach { r ->
                    DropdownMenuItem(text = { Text(r.name) }, onClick = { expanded = false; onSelect(r.id) })
                }
            }
        }
    }
}

@Composable
private fun ToolIcon(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .pressable(enabled = enabled, onClick = onClick)
            .size(40.dp)
            .clip(CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (enabled) TextPrimary else TextMuted.copy(alpha = 0.5f),
            modifier = Modifier.size(21.dp)
        )
    }
}

@Composable
private fun StartPage(onOpen: (String) -> Unit) {
    val bookmarks = BrowserState.bookmarks
    val recent = BrowserState.history.take(6)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .padding(horizontal = 16.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(26.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BrandMark(boxSize = 42.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Browser",
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = TextPrimary
                        )
                        Text(
                            text = "Open any site and tap Inspect to capture media",
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(26.dp))
            Text(
                text = "SPEED DIAL",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.4.sp,
                color = TextMuted
            )
            Spacer(modifier = Modifier.height(12.dp))
        }

        items(QUICK_SITES.chunked(4)) { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                row.forEach { (name, url) ->
                    SpeedDialTile(
                        name = name,
                        onClick = { onOpen(url) },
                        modifier = Modifier.weight(1f)
                    )
                }
                repeat(4 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        if (bookmarks.isNotEmpty()) {
            item {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "BOOKMARKS",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp,
                    color = TextMuted
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            items(bookmarks.take(6), key = { "bm_${it.url}" }) { b ->
                FlatLinkRow(
                    icon = Icons.Default.Bookmark,
                    title = b.title.ifBlank { hostOf(b.url) },
                    subtitle = hostOf(b.url),
                    onClick = { onOpen(b.url) }
                )
            }
        }

        if (recent.isNotEmpty()) {
            item {
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = "RECENT",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp,
                    color = TextMuted
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            items(recent, key = { "rec_${it.url}_${it.visitedAt}" }) { h ->
                FlatLinkRow(
                    icon = Icons.Default.History,
                    title = h.title.ifBlank { hostOf(h.url) },
                    subtitle = hostOf(h.url),
                    onClick = { onOpen(h.url) }
                )
            }
        }

        item {
            Spacer(modifier = Modifier.height(80.dp))
        }
    }
}

@Composable
private fun SpeedDialTile(name: String, onClick: () -> Unit, modifier: Modifier) {
    Column(
        modifier = modifier.pressable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(DarkSurface)
                .border(1.dp, DarkBorder, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = name.take(1),
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                color = TextPrimary
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = name,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun FlatLinkRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(DarkBorder.copy(alpha = 0.55f))
        )
    }
}

@Composable
private fun FoundRow(
    media: SniffedMedia,
    onDownloadNow: (convertMp4ToGif: Boolean) -> Unit,
    onParkLater: (convertMp4ToGif: Boolean) -> Unit
) {
    val sizeText by produceState<String?>(initialValue = null, media.url) {
        value = probeSize(media)
    }
    var saveAsRealGif by remember(media.url) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(DarkElevated)
            .padding(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(DarkSurface),
                contentAlignment = Alignment.Center
            ) {
                if (media.kind == "GIF") {
                    AnimatedGifPreview(
                        url = media.url,
                        posterUrl = media.thumbnailUrl,
                        isVideoBacked = media.isMp4Gif,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (media.kind == "IMAGE") {
                    AsyncImage(
                        model = media.url,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = if (media.kind == "AUDIO") Icons.Default.MusicNote else Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = kindLabel(media.kind),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary
                    )
                    val size = sizeText
                    if (size != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = size, fontSize = 11.sp, color = TextSecondary)
                    }
                }
                Text(
                    text = hostOf(media.url) + "  " + media.url.substringAfterLast('/').substringBefore('?'),
                    fontSize = 11.sp,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            CircleActionButton(
                icon = Icons.Default.Schedule,
                description = "Park to waitlist",
                size = 36.dp,
                onClick = { onParkLater(saveAsRealGif) }
            )
            Spacer(modifier = Modifier.width(6.dp))
            CircleActionButton(
                icon = Icons.Default.Download,
                description = "Download now",
                filled = true,
                size = 36.dp,
                onClick = { onDownloadNow(saveAsRealGif) }
            )
        }

        if (media.isMp4Gif) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (!saveAsRealGif) PrimaryGradientStart.copy(alpha = 0.2f) else DarkSurface)
                        .border(1.dp, if (!saveAsRealGif) PrimaryGradientStart else DarkBorder, RoundedCornerShape(8.dp))
                        .clickable { saveAsRealGif = false }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "Save as MP4",
                        fontSize = 11.sp,
                        fontWeight = if (!saveAsRealGif) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (!saveAsRealGif) TextPrimary else TextSecondary
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (saveAsRealGif) PrimaryGradientStart.copy(alpha = 0.2f) else DarkSurface)
                        .border(1.dp, if (saveAsRealGif) PrimaryGradientStart else DarkBorder, RoundedCornerShape(8.dp))
                        .clickable { saveAsRealGif = true }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "Save as GIF (.gif)",
                        fontSize = 11.sp,
                        fontWeight = if (saveAsRealGif) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (saveAsRealGif) TextPrimary else TextSecondary
                    )
                }
            }
        }
    }
}
