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
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import com.lonerxone.siphon.data.engine.RequestHeaderRegistry
import com.lonerxone.siphon.data.engine.model.MediaFormat
import com.lonerxone.siphon.data.engine.model.MediaMetadata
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
    "VIDEO" -> "Video"
    "AUDIO" -> "Audio"
    "STREAM" -> "Stream (HLS / DASH)"
    "IMAGE" -> "Image"
    else -> "File"
}

private fun isVideoSiteUrl(url: String): Boolean {
    val lower = url.lowercase()
    return lower.contains("youtube.com") || lower.contains("youtu.be") || lower.contains("tiktok.com") ||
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

    fun buildMediaMetadata(media: SniffedMedia): Pair<MediaMetadata, MediaFormat> {
        val headers = HashMap<String, String>()
        headers["Referer"] = media.referer.ifBlank { BrowserHolder.liveUrl() }
        if (BrowserState.userAgent.isNotBlank()) headers["User-Agent"] = BrowserState.userAgent
        val cookie = CookieManager.getInstance().getCookie(media.url)
        if (!cookie.isNullOrBlank()) headers["Cookie"] = cookie

        val direct = media.kind != "STREAM"
        RequestHeaderRegistry.put(media.url, headers, direct)

        val ext = extensionOf(media.url, media.kind)
        val format = MediaFormat(
            formatId = if (direct) "direct" else "best",
            label = kindLabel(media.kind) + " ($ext)",
            ext = ext,
            fileSizeApprox = 0L,
            isAudioOnly = media.kind == "AUDIO"
        )
        val meta = MediaMetadata(
            url = media.url,
            title = tab.pageTitle.ifBlank { hostOf(media.url) }.take(80),
            thumbnailUrl = if (media.kind == "IMAGE") media.url else null,
            durationSeconds = 0L,
            site = hostOf(media.url),
            formats = listOf(format),
            isDirectFile = direct
        )
        return meta to format
    }

    fun startDownload(media: SniffedMedia, parkToWaitlist: Boolean) {
        val (meta, format) = buildMediaMetadata(media)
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
        // Smart address bar + page title + security icon
        Column(modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 6.dp)) {
            if (!tab.showStart && tab.pageTitle.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = tab.pageTitle,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (tab.desktopMode) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Desktop", fontSize = 10.sp, color = AccentSuccess, fontWeight = FontWeight.Bold)
                    }
                }
            }

            PillTextField(
                value = tab.urlText,
                onValueChange = { tab.urlText = it },
                placeholder = "Search or enter a link",
                modifier = Modifier.fillMaxWidth(),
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
                        modifier = Modifier.size(18.dp)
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
                                modifier = Modifier.size(18.dp)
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
        }

        // Find in page bar
        if (showFindBar) {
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

        // Blocked popup banner with per-site allow toggle
        val blockedHost = BrowserState.blockedPopupHost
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
                    fontSize = 11.sp,
                    color = TextSecondary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                TextButton(onClick = { BrowserHolder.allowPopupsForHost(context, blockedHost, true) }) {
                    Text("Allow site", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Dismiss",
                    tint = TextMuted,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable { BrowserState.blockedPopupHost = null }
                )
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

            // Floating "found media" badge
            androidx.compose.animation.AnimatedVisibility(
                visible = tab.found.isNotEmpty() && !tab.showStart,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
                enter = scaleIn() + fadeIn(),
                exit = scaleOut() + fadeOut()
            ) {
                Row(
                    modifier = Modifier
                        .pressable(onClick = { showFound = true })
                        .clip(RoundedCornerShape(28.dp))
                        .background(SiphonPrimaryGradient)
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = null,
                        tint = OnAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${tab.found.size} found",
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

        // Bottom browser toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DarkSurface)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            ToolIcon(Icons.Default.Home, "Start page", true) { tab.showStart = true }
            ToolIcon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tab.canGoBack) { tab.webView.goBack() }
            ToolIcon(Icons.AutoMirrored.Filled.ArrowForward, "Forward", tab.canGoForward) { tab.webView.goForward() }

            // Tab switcher button with live count
            Box(
                modifier = Modifier
                    .pressable(onClick = { showTabsSheet = true })
                    .size(40.dp)
                    .clip(CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .border(1.6.dp, TextPrimary, RoundedCornerShape(7.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "${BrowserState.tabs.size}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = TextPrimary
                    )
                }
            }

            // More menu (Find, Desktop, Bookmarks, History, Ad-block)
            Box {
                ToolIcon(Icons.Default.MoreVert, "More options", true) { showMoreMenu = true }
                DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("New tab") },
                        leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                        onClick = {
                            showMoreMenu = false
                            BrowserHolder.newTab(context)
                        }
                    )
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
                    .clip(RoundedCornerShape(22.dp))
                    .background(if (tab.showStart) DarkElevated else Color.White)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = if (tab.showStart) TextMuted else OnAccent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Inspect",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (tab.showStart) TextMuted else OnAccent
                )
            }
        }
    }

    // ---- Found Media Sheet (Download now OR Park to waitlist with rule picker)
    if (showFound) {
        ModalBottomSheet(
            onDismissRequest = { showFound = false },
            containerColor = DarkSurface
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
            ) {
                Text("Found on this page", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
                Text("${tab.found.size} items", fontSize = 12.sp, color = TextSecondary)

                if (waitlistRules.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    InlineRulePicker(
                        rules = waitlistRules,
                        selectedRuleId = selectedRuleId,
                        onSelect = { selectedRuleId = it }
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (tab.found.isEmpty()) {
                    Text(
                        text = if (isVideoSiteUrl(BrowserHolder.liveUrl())) {
                            "Videos on this site are read by Inspect. Open a video and tap Inspect."
                        } else {
                            "Nothing yet. Press play on the media or scroll the page, then open this again."
                        },
                        fontSize = 13.sp,
                        color = TextSecondary
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(tab.found.toList(), key = { it.url }) { media ->
                            FoundRow(
                                media = media,
                                onDownloadNow = {
                                    startDownload(media, parkToWaitlist = false)
                                    showFound = false
                                },
                                onParkLater = {
                                    startDownload(media, parkToWaitlist = true)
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
                            startDownload(SniffedMedia(longPress.url, "IMAGE", tab.currentUrl), parkToWaitlist = false)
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
                            startDownload(SniffedMedia(longPress.url, "IMAGE", tab.currentUrl), parkToWaitlist = true)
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
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkBackground)
            .padding(horizontal = 16.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(20.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                BrandMark(boxSize = 64.dp)
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Browse. Detect. Download.",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = TextPrimary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Open any site. SIPHON spots the media on the page for you.",
                    fontSize = 13.sp,
                    color = TextSecondary,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StepCard(Icons.Default.Language, "Open", "Visit a site", Modifier.weight(1f))
                StepCard(Icons.Default.PlayArrow, "Detect", "Play or scroll", Modifier.weight(1f))
                StepCard(Icons.Default.Download, "Save", "Tap the badge", Modifier.weight(1f))
            }

            Spacer(modifier = Modifier.height(26.dp))
            Text(
                text = "Quick sites",
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            Spacer(modifier = Modifier.height(12.dp))
        }

        items(QUICK_SITES.chunked(4)) { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                row.forEach { (name, url) ->
                    SiteTile(name = name, onClick = { onOpen(url) }, modifier = Modifier.weight(1f))
                }
                repeat(4 - row.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        item {
            Spacer(modifier = Modifier.height(6.dp))
            SiphonCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Tip",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "For one video on YouTube, TikTok or X, open it and tap Inspect. Long press any link or image to download or park it to your waitlist.",
                    fontSize = 12.sp,
                    color = TextSecondary
                )
            }
            Spacer(modifier = Modifier.height(80.dp))
        }
    }
}

@Composable
private fun StepCard(icon: ImageVector, title: String, subtitle: String, modifier: Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(DarkSurface)
            .border(1.dp, DarkBorder, RoundedCornerShape(18.dp))
            .padding(horizontal = 12.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(DarkElevated),
            contentAlignment = Alignment.Center
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(18.dp))
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(text = title, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
        Text(text = subtitle, fontSize = 11.sp, color = TextMuted)
    }
}

@Composable
private fun SiteTile(name: String, onClick: () -> Unit, modifier: Modifier) {
    Column(
        modifier = modifier.pressable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(DarkSurface)
                .border(1.dp, DarkBorder, CircleShape),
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
            fontSize = 11.sp,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun FoundRow(
    media: SniffedMedia,
    onDownloadNow: () -> Unit,
    onParkLater: () -> Unit
) {
    val sizeText by produceState<String?>(initialValue = null, media.url) {
        value = probeSize(media)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(DarkElevated)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(DarkSurface),
            contentAlignment = Alignment.Center
        ) {
            if (media.kind == "IMAGE") {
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
            onClick = onParkLater
        )
        Spacer(modifier = Modifier.width(6.dp))
        CircleActionButton(
            icon = Icons.Default.Download,
            description = "Download now",
            filled = true,
            size = 36.dp,
            onClick = onDownloadNow
        )
    }
}
