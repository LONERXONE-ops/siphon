package com.lonerxone.siphon.data.engine

import com.lonerxone.siphon.data.engine.model.MediaFormat
import com.lonerxone.siphon.data.engine.model.MediaKind
import com.lonerxone.siphon.data.engine.model.MediaMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

private class ScanResult(
    val title: String,
    val items: List<DetectedMediaItem>
)

@Singleton
class PageMediaFinder @Inject constructor() {

    private val browserAgent =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    private val botAgent = "Mozilla/5.0 (compatible; Twitterbot/1.0)"

    /** Hosts where direct HTML/API media lookup beats yt-dlp (GIF sites, image galleries, .gifv). */
    fun shouldPreferPageFinder(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.substringBefore("?").endsWith(".gifv")) return true
        val host = MediaDetector.hostOf(url)
        return host == "tenor.com" || host.endsWith(".tenor.com") ||
            host == "giphy.com" || host.endsWith(".giphy.com") ||
            host == "imgur.com" || host.endsWith(".imgur.com") ||
            host == "pinterest.com" || host.endsWith(".pinterest.com") || host == "pin.it" ||
            host == "unsplash.com" || host.endsWith(".unsplash.com") ||
            host == "pexels.com" || host.endsWith(".pexels.com") ||
            host == "deviantart.com" || host.endsWith(".deviantart.com") ||
            host == "artstation.com" || host.endsWith(".artstation.com")
    }

    suspend fun find(pageUrl: String): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        try {
            val host = MediaDetector.hostOf(pageUrl)
            if (isVideoOnlySite(host, pageUrl)) {
                throw IllegalStateException("This is a video page, so its preview pictures are not offered.")
            }

            val detected = mutableListOf<DetectedMediaItem>()
            var title = ""

            // 1. Imgur .gifv direct expansion (offers both MP4 and real GIF immediately)
            if (pageUrl.substringBefore("?").lowercase().endsWith(".gifv")) {
                val base = pageUrl.substringBefore("?").dropLast(5)
                detected.add(
                    DetectedMediaItem(
                        url = "$base.mp4",
                        kind = MediaKind.GIF,
                        ext = "mp4",
                        thumbnailUrl = "$base.gif",
                        isMp4Gif = true,
                        hasAudio = false,
                        label = "GIF (MP4)"
                    )
                )
                detected.add(
                    DetectedMediaItem(
                        url = "$base.gif",
                        kind = MediaKind.GIF,
                        ext = "gif",
                        thumbnailUrl = "$base.gif",
                        isMp4Gif = false,
                        hasAudio = false,
                        label = "GIF"
                    )
                )
                title = base.substringAfterLast('/').ifBlank { "Imgur GIF" }
            }

            // 2. Giphy pages: resolve direct media.giphy.com GIF & MP4 instantly
            if (detected.isEmpty() && (host == "giphy.com" || host.endsWith(".giphy.com"))) {
                val giphy = giphyMedia(pageUrl)
                detected.addAll(giphy.items)
                if (title.isBlank()) title = giphy.title
            }

            // 3. X / Twitter posts: check fxtwitter, vxtwitter, and Twitter syndication (NO browser cookies sent!)
            if (MediaDetector.isXStatusUrl(pageUrl)) {
                val tweet = tweetMedia(pageUrl)
                detected.addAll(tweet.items)
                if (title.isBlank()) title = tweet.title
                if (detected.isEmpty()) {
                    // NEVER silently fall back to HTML thumbnail / poster scraping on X posts
                    val hint = if (tweet.hadGifPosterOnly) {
                        "Detected an X GIF post, but couldn't extract its video stream. Try signing in to X in the Browser tab and inspecting again."
                    } else {
                        "Couldn't extract media from this X post. If it's private or age-restricted, sign in to X in the Browser tab and try again."
                    }
                    throw IllegalStateException(hint)
                }
            }

            // 4. Reddit posts & galleries via public JSON API (handles i.redd.it GIFs, galleries, v.redd.it)
            if (detected.isEmpty() && (host.endsWith("reddit.com") || host == "redd.it")) {
                val reddit = redditMedia(pageUrl)
                detected.addAll(reddit.items)
                if (title.isBlank()) title = reddit.title
            }

            // 5. Tenor & all other sites: fast OkHttp HTML + OpenGraph + JSON-LD + embedded CDN scan
            if (detected.isEmpty() && !MediaDetector.isXHost(pageUrl)) {
                val scanned = scanPage(pageUrl)
                detected.addAll(scanned.items)
                if (title.isBlank()) title = scanned.title
            }

            val cleaned = MediaDetector.filterPosters(deduplicate(detected))
            if (cleaned.isEmpty()) {
                throw IllegalStateException("No downloadable media was found on this page.")
            }

            val formats = buildFormats(cleaned)
            val anyAudio = cleaned.any { it.hasAudio }

            // Single X/MP4-backed GIF post: offer direct Save as MP4 vs Save as GIF choice right in the sheet!
            if (cleaned.size == 1 && cleaned[0].isMp4Gif) {
                val g = cleaned[0]
                val plan = MediaDetector.planGifConversion(g.width, g.height, g.fps, g.durationSeconds)
                val singleFormats = listOf(
                    MediaFormat(
                        formatId = "mp4gif:mp4:${g.url}",
                        label = "Save as MP4 (Original)",
                        ext = "mp4",
                        fileSizeApprox = 0L,
                        kind = MediaKind.GIF,
                        previewUrl = g.url,
                        sourceUrl = g.url,
                        isMp4Gif = true,
                        hasAudio = false,
                        width = g.width,
                        height = g.height,
                        fps = g.fps,
                        durationSeconds = g.durationSeconds
                    ),
                    MediaFormat(
                        formatId = "mp4gif:gif:${g.url}",
                        label = "Save as GIF (.gif)",
                        ext = "gif",
                        fileSizeApprox = plan.estimatedBytes,
                        kind = MediaKind.GIF,
                        previewUrl = g.url,
                        sourceUrl = g.url,
                        isMp4Gif = true,
                        hasAudio = false,
                        estimatedGifBytes = plan.estimatedBytes,
                        width = g.width,
                        height = g.height,
                        fps = g.fps,
                        durationSeconds = g.durationSeconds
                    )
                )
                return@withContext Result.success(
                    MediaMetadata(
                        url = pageUrl,
                        title = title.ifBlank { host },
                        thumbnailUrl = g.thumbnailUrl ?: g.url,
                        durationSeconds = g.durationSeconds.toLong(),
                        site = host,
                        formats = singleFormats,
                        hasAudio = false
                    )
                )
            }

            Result.success(
                MediaMetadata(
                    url = pageUrl,
                    title = title.ifBlank { host },
                    thumbnailUrl = cleaned.firstOrNull()?.let { it.thumbnailUrl ?: it.url },
                    durationSeconds = 0L,
                    site = host,
                    formats = formats,
                    hasAudio = anyAudio
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun deduplicate(items: List<DetectedMediaItem>): List<DetectedMediaItem> {
        val out = mutableListOf<DetectedMediaItem>()
        val seen = HashSet<String>()
        for (item in items) {
            val key = item.url.substringBefore("?")
            if (seen.add(key)) out.add(item)
        }
        return out
    }

    private fun buildFormats(items: List<DetectedMediaItem>): List<MediaFormat> {
        val gifs = items.filter { it.kind == MediaKind.GIF }
        val videos = items.filter { it.kind == MediaKind.VIDEO }
        val images = items.filter { it.kind == MediaKind.IMAGE }
        val audios = items.filter { it.kind == MediaKind.AUDIO }

        val out = mutableListOf<MediaFormat>()
        var idx = 0
        for (g in gifs.take(20)) {
            idx++
            val plan = if (g.isMp4Gif) MediaDetector.planGifConversion(g.width, g.height, g.fps, g.durationSeconds) else null
            val prefix = if (g.isMp4Gif) "gifmp4:" else "gif:"
            out.add(
                MediaFormat(
                    formatId = "$prefix${g.url}",
                    label = when {
                        g.label.isNotBlank() -> g.label
                        gifs.size == 1 -> "GIF"
                        else -> "GIF $idx"
                    },
                    ext = g.ext,
                    fileSizeApprox = 0L,
                    kind = MediaKind.GIF,
                    previewUrl = if (g.isMp4Gif) g.url else g.url,
                    sourceUrl = g.url,
                    isMp4Gif = g.isMp4Gif,
                    hasAudio = false,
                    estimatedGifBytes = plan?.estimatedBytes ?: 0L,
                    width = g.width,
                    height = g.height,
                    fps = g.fps,
                    durationSeconds = g.durationSeconds
                )
            )
        }
        idx = 0
        for (v in videos.take(12)) {
            idx++
            out.add(
                MediaFormat(
                    formatId = "vid:${v.url}",
                    label = if (videos.size == 1) "Video" else "Video $idx",
                    ext = v.ext,
                    fileSizeApprox = 0L,
                    kind = MediaKind.VIDEO,
                    previewUrl = v.thumbnailUrl,
                    sourceUrl = v.url,
                    hasAudio = v.hasAudio,
                    width = v.width,
                    height = v.height,
                    durationSeconds = v.durationSeconds
                )
            )
        }
        idx = 0
        for (img in images.take(40)) {
            idx++
            out.add(
                MediaFormat(
                    formatId = "img:${img.url}",
                    label = if (images.size == 1) "Image" else "Image $idx",
                    ext = img.ext,
                    fileSizeApprox = 0L,
                    kind = MediaKind.IMAGE,
                    previewUrl = img.thumbnailUrl ?: img.url,
                    sourceUrl = img.url,
                    hasAudio = false,
                    width = img.width,
                    height = img.height
                )
            )
        }
        idx = 0
        for (a in audios.take(10)) {
            idx++
            out.add(
                MediaFormat(
                    formatId = "aud:${a.url}",
                    label = if (audios.size == 1) "Audio" else "Audio $idx",
                    ext = a.ext,
                    fileSizeApprox = 0L,
                    isAudioOnly = true,
                    kind = MediaKind.AUDIO,
                    sourceUrl = a.url,
                    hasAudio = true
                )
            )
        }
        return out
    }

    // ---------------------------------------------------------------- Giphy

    private fun giphyMedia(pageUrl: String): ScanResult {
        val path = pageUrl.substringBefore("?").trimEnd('/')
        val slug = path.substringAfterLast('/')
        val id = when {
            path.contains("/gifs/") -> slug.substringAfterLast('-')
            path.contains("/embed/") || path.contains("/media/") -> slug
            else -> ""
        }
        val validId = id.takeIf { it.length >= 8 && it.all { c -> c.isLetterOrDigit() } }
        if (validId != null) {
            val niceTitle = slug.substringBeforeLast('-', slug).replace('-', ' ').trim()
            val gifUrl = "https://media.giphy.com/media/$validId/giphy.gif"
            val mp4Url = "https://media.giphy.com/media/$validId/giphy.mp4"
            return ScanResult(
                title = niceTitle.ifBlank { "Giphy GIF" },
                items = listOf(
                    DetectedMediaItem(gifUrl, MediaKind.GIF, "gif", thumbnailUrl = gifUrl, hasAudio = false, label = "GIF"),
                    DetectedMediaItem(mp4Url, MediaKind.GIF, "mp4", thumbnailUrl = gifUrl, isMp4Gif = true, hasAudio = false, label = "GIF (MP4)")
                )
            )
        }
        return scanPage(pageUrl)
    }

    // ---------------------------------------------------------------- X / Twitter (public APIs, NEVER sends browser cookies)

    private fun tweetMedia(pageUrl: String): XParseResult {
        val (user, id) = MediaDetector.extractTweetInfo(pageUrl) ?: return XParseResult("", emptyList())

        var hadPosterOnly = false
        val endpoints = listOf(
            "https://api.fxtwitter.com/$user/status/$id",
            "https://api.vxtwitter.com/$user/status/$id",
            "https://cdn.syndication.twimg.com/tweet-result?id=$id&token=x"
        )
        for (endpoint in endpoints) {
            val body = try {
                httpGetPublic(endpoint, browserAgent)
            } catch (_: Exception) {
                continue
            }
            val parsed = MediaDetector.parseXJson(body)
            if (parsed.items.isNotEmpty()) return parsed
            if (parsed.hadGifPosterOnly) hadPosterOnly = true
        }
        return XParseResult("", emptyList(), hadGifPosterOnly = hadPosterOnly)
    }

    // ---------------------------------------------------------------- Reddit

    private fun redditMedia(pageUrl: String): ScanResult {
        val empty = ScanResult("", emptyList())
        val clean = pageUrl.substringBefore("?").trimEnd('/')
        val jsonUrl = if (clean.endsWith(".json")) clean else "$clean.json"
        val body = try {
            httpGetPublic(jsonUrl, "SIPHON/1.0 (Android)")
        } catch (_: Exception) {
            return empty
        }
        return try {
            val arr = JSONArray(body)
            val post = arr.optJSONObject(0)
                ?.optJSONObject("data")
                ?.optJSONArray("children")
                ?.optJSONObject(0)
                ?.optJSONObject("data") ?: return empty

            val title = post.optString("title").trim().take(90)
            val items = mutableListOf<DetectedMediaItem>()

            // Reddit multi-image / GIF gallery
            val meta = post.optJSONObject("media_metadata")
            if (meta != null) {
                val keys = meta.keys()
                while (keys.hasNext()) {
                    val entry = meta.optJSONObject(keys.next()) ?: continue
                    val s = entry.optJSONObject("s") ?: continue
                    val gifUrl = s.optString("gif").replace("&amp;", "&")
                    val imgUrl = s.optString("u").replace("&amp;", "&")
                    val mp4Url = s.optString("mp4").replace("&amp;", "&")
                    if (gifUrl.startsWith("http")) {
                        items.add(DetectedMediaItem(gifUrl, MediaKind.GIF, "gif", thumbnailUrl = gifUrl, hasAudio = false))
                    } else if (mp4Url.startsWith("http")) {
                        items.add(DetectedMediaItem(mp4Url, MediaKind.GIF, "mp4", thumbnailUrl = imgUrl.ifBlank { null }, isMp4Gif = true, hasAudio = false))
                    } else if (imgUrl.startsWith("http")) {
                        items.add(DetectedMediaItem(imgUrl, MediaKind.IMAGE, MediaDetector.guessExtFromUrl(imgUrl, "jpg"), thumbnailUrl = imgUrl, hasAudio = false))
                    }
                }
            }

            // Direct link on post (e.g. i.redd.it/xxx.gif or i.redd.it/xxx.jpg)
            val direct = post.optString("url_overridden_by_dest").ifBlank { post.optString("url") }
                .replace("&amp;", "&")
            if (direct.startsWith("http")) {
                when {
                    MediaDetector.isGifUrl(direct) ->
                        items.add(DetectedMediaItem(direct, MediaKind.GIF, "gif", thumbnailUrl = direct, hasAudio = false))
                    direct.substringBefore("?").lowercase().endsWith(".gifv") -> {
                        val b = direct.substringBefore("?").dropLast(5)
                        items.add(DetectedMediaItem("$b.mp4", MediaKind.GIF, "mp4", thumbnailUrl = "$b.gif", isMp4Gif = true, hasAudio = false))
                        items.add(DetectedMediaItem("$b.gif", MediaKind.GIF, "gif", thumbnailUrl = "$b.gif", hasAudio = false))
                    }
                    else -> {
                        MediaDetector.classifyUrl(direct)?.let { items.add(it) }
                    }
                }
            }

            // Reddit preview GIF / MP4 variants (e.g. animated posts with gif/mp4 variants)
            val previewImages = post.optJSONObject("preview")?.optJSONArray("images")
            if (previewImages != null) {
                for (i in 0 until previewImages.length()) {
                    val variants = previewImages.optJSONObject(i)?.optJSONObject("variants") ?: continue
                    val gifSrc = variants.optJSONObject("gif")?.optJSONObject("source")?.optString("url")?.replace("&amp;", "&").orEmpty()
                    val mp4Src = variants.optJSONObject("mp4")?.optJSONObject("source")?.optString("url")?.replace("&amp;", "&").orEmpty()
                    if (gifSrc.startsWith("http")) {
                        items.add(DetectedMediaItem(gifSrc, MediaKind.GIF, "gif", thumbnailUrl = gifSrc, hasAudio = false))
                    }
                    if (mp4Src.startsWith("http")) {
                        items.add(DetectedMediaItem(mp4Src, MediaKind.GIF, "mp4", thumbnailUrl = gifSrc.ifBlank { null }, isMp4Gif = true, hasAudio = false))
                    }
                }
            }

            ScanResult(title, items)
        } catch (_: Exception) {
            empty
        }
    }

    // ---------------------------------------------------------------- Generic pages (Tenor, Pinterest, blogs, etc.)

    private fun scanPage(pageUrl: String): ScanResult {
        val html = try {
            httpGetPublic(pageUrl, browserAgent)
        } catch (_: Exception) {
            ""
        }
        var result = parseHtml(html, pageUrl)

        if (result.items.isEmpty()) {
            val botHtml = try {
                httpGetPublic(pageUrl, botAgent)
            } catch (_: Exception) {
                ""
            }
            val botResult = parseHtml(botHtml, pageUrl)
            if (botResult.items.isNotEmpty()) {
                result = botResult
            }
        }
        return result
    }

    private fun attr(tag: String, name: String): String? {
        val m = Regex("""\b$name\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(tag)
        return m?.groupValues?.get(1)
    }

    private fun parseHtml(html: String, base: String): ScanResult {
        if (html.isBlank()) return ScanResult("", emptyList())

        val items = mutableListOf<DetectedMediaItem>()

        fun resolve(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.trim().replace("&amp;", "&").replace("\\u002F", "/").replace("\\/", "/")
            if (cleaned.startsWith("data:") || cleaned.startsWith("javascript:") || cleaned.startsWith("blob:")) return null
            val absolute = try {
                URL(URL(base), cleaned).toString()
            } catch (_: Exception) {
                return null
            }
            return if (absolute.startsWith("http")) absolute else null
        }

        fun addCandidate(url: String, hintKind: MediaKind? = null) {
            val classified = MediaDetector.classifyUrl(url)
            if (classified != null) {
                items.add(classified)
            } else if (hintKind == MediaKind.IMAGE && !url.lowercase().substringBefore("?").endsWith(".svg")) {
                items.add(
                    DetectedMediaItem(
                        url = url,
                        kind = if (MediaDetector.isGifUrl(url)) MediaKind.GIF else MediaKind.IMAGE,
                        ext = MediaDetector.guessExtFromUrl(url, "jpg"),
                        thumbnailUrl = url,
                        hasAudio = false
                    )
                )
            }
        }

        var ogTitle = ""

        // 1. Meta tags (OpenGraph & Twitter cards — Tenor/Giphy put real .gif in og:image & .mp4 in og:video)
        for (m in Regex("""<meta\s[^>]*>""", RegexOption.IGNORE_CASE).findAll(html)) {
            val tag = m.value
            val key = (attr(tag, "property") ?: attr(tag, "name"))?.lowercase() ?: continue
            val content = attr(tag, "content")
            when (key) {
                "og:image", "og:image:url", "og:image:secure_url", "twitter:image", "twitter:image:src" ->
                    resolve(content)?.let { addCandidate(it, MediaKind.IMAGE) }
                "og:video", "og:video:url", "og:video:secure_url", "twitter:player:stream" ->
                    resolve(content)?.let { addCandidate(it) }
                "og:audio", "og:audio:url", "og:audio:secure_url" ->
                    resolve(content)?.let { addCandidate(it) }
                "og:title" -> if (content != null) ogTitle = content
            }
        }

        // 2. JSON-LD & embedded media CDN URLs (catches Tenor media1.tenor.com/*.gif & *.mp4, Giphy, Pinterest, Imgur)
        for (m in Regex("""https?:\\?/\\?/[^"'\s<>]+\.(?:gif|mp4|webm|webp)(?:\?[^"'\s<>]*)?""", RegexOption.IGNORE_CASE).findAll(html)) {
            val u = resolve(m.value) ?: continue
            MediaDetector.classifyUrl(u)?.let { items.add(it) }
            if (items.size >= 40) break
        }

        // 3. <img> and <picture><source srcset>
        for (m in Regex("""<(?:img|source)\s[^>]*>""", RegexOption.IGNORE_CASE).findAll(html)) {
            val tag = m.value
            var src = attr(tag, "data-src") ?: attr(tag, "data-original") ?: attr(tag, "src")
            val srcset = attr(tag, "srcset")
            if (srcset != null) {
                val last = srcset.split(",").lastOrNull()?.trim()?.substringBefore(" ")
                if (!last.isNullOrBlank()) src = last
            }
            val url = resolve(src) ?: continue
            addCandidate(url, if (tag.lowercase().startsWith("<img")) MediaKind.IMAGE else null)
        }

        // 4. <video> and <audio> tags
        for (m in Regex("""<(?:video|audio)\s[^>]*>""", RegexOption.IGNORE_CASE).findAll(html)) {
            val url = resolve(attr(m.value, "src") ?: attr(m.value, "data-src")) ?: continue
            addCandidate(url)
        }

        val pageTitle = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.trim().orEmpty()
        val title = (if (ogTitle.isNotBlank()) ogTitle else pageTitle)
            .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").take(100)

        return ScanResult(title = title, items = items)
    }

    private fun isVideoOnlySite(host: String, url: String): Boolean {
        val h = host.lowercase()
        val lower = url.lowercase()
        return h.endsWith("youtube.com") || h == "youtu.be" || h.endsWith("tiktok.com") ||
            h.endsWith("vimeo.com") || h.endsWith("dailymotion.com") || h.endsWith("twitch.tv") ||
            (h.endsWith("facebook.com") && (lower.contains("/watch") || lower.contains("/reel") || lower.contains("/videos"))) ||
            (h.endsWith("instagram.com") && (lower.contains("/reel") || lower.contains("/tv/")))
    }

    /** Public HTTP GET — never attaches browser cookies. */
    private fun httpGetPublic(url: String, userAgent: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "text/html,application/json;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        HttpDownloader.sharedClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val source = resp.body?.source() ?: return ""
            source.request(2_000_000L)
            val buffer = source.buffer.clone()
            val len = minOf(buffer.size, 2_000_000L)
            return buffer.readUtf8(len)
        }
    }
}
