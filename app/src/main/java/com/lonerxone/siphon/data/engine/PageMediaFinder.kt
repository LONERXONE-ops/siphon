package com.lonerxone.siphon.data.engine

import com.lonerxone.siphon.data.engine.model.MediaFormat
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
    val gifs: List<String>,
    val images: List<String>,
    val videos: List<String>,
    val audios: List<String> = emptyList()
)

@Singleton
class PageMediaFinder @Inject constructor() {

    private val browserAgent =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    private val botAgent = "Mozilla/5.0 (compatible; Twitterbot/1.0)"

    private val directVideoExts = listOf(".mp4", ".webm", ".m4v", ".mov", ".mkv")
    private val directAudioExts = listOf(".mp3", ".m4a", ".aac", ".ogg", ".opus", ".wav", ".flac")
    private val directGifExts = listOf(".gif", ".apng")

    /** Hosts where direct HTML/API media lookup beats yt-dlp (GIF sites, image galleries, .gifv). */
    fun shouldPreferPageFinder(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.substringBefore("?").endsWith(".gifv")) return true
        val host = hostOf(url).lowercase()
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
            val host = hostOf(pageUrl).lowercase()
            if (isVideoOnlySite(host, pageUrl)) {
                throw IllegalStateException("This is a video page, so its preview pictures are not offered.")
            }

            val gifs = LinkedHashSet<String>()
            val images = LinkedHashSet<String>()
            val videos = LinkedHashSet<String>()
            val audios = LinkedHashSet<String>()
            var title = ""

            // 1. Imgur .gifv direct expansion (offers both MP4 and GIF immediately)
            if (pageUrl.substringBefore("?").lowercase().endsWith(".gifv")) {
                val base = pageUrl.substringBefore("?").dropLast(5)
                gifs.add("$base.gif")
                videos.add("$base.mp4")
                title = base.substringAfterLast('/').ifBlank { "Imgur GIF" }
            }

            // 2. Giphy pages: resolve direct media.giphy.com GIF & MP4 instantly
            if (gifs.isEmpty() && (host == "giphy.com" || host.endsWith(".giphy.com"))) {
                val giphy = giphyMedia(pageUrl)
                gifs.addAll(giphy.gifs)
                videos.addAll(giphy.videos)
                images.addAll(giphy.images)
                if (title.isBlank()) title = giphy.title
            }

            // 3. X / Twitter posts: check fxtwitter with vxtwitter fallback (handles photos, GIFs, and videos)
            if (gifs.isEmpty() && images.isEmpty() && videos.isEmpty() &&
                (host.endsWith("x.com") || host.endsWith("twitter.com"))
            ) {
                val tweet = tweetMedia(pageUrl)
                gifs.addAll(tweet.gifs)
                images.addAll(tweet.images)
                videos.addAll(tweet.videos)
                if (title.isBlank()) title = tweet.title
            }

            // 4. Reddit posts & galleries via public JSON API (handles i.redd.it GIFs, galleries, v.redd.it)
            if (gifs.isEmpty() && images.isEmpty() && videos.isEmpty() &&
                (host.endsWith("reddit.com") || host == "redd.it")
            ) {
                val reddit = redditMedia(pageUrl)
                gifs.addAll(reddit.gifs)
                images.addAll(reddit.images)
                videos.addAll(reddit.videos)
                if (title.isBlank()) title = reddit.title
            }

            // 5. Tenor & all other sites: fast OkHttp HTML + OpenGraph + JSON-LD + embedded CDN scan
            if (gifs.isEmpty() && images.isEmpty() && videos.isEmpty() && audios.isEmpty()) {
                val scanned = scanPage(pageUrl)
                gifs.addAll(scanned.gifs)
                images.addAll(scanned.images)
                videos.addAll(scanned.videos)
                audios.addAll(scanned.audios)
                if (title.isBlank()) title = scanned.title
            }

            // Put GIFs first so users pasting a GIF page see the GIF right at the top
            val items = mutableListOf<MediaFormat>()
            var n = 0
            for (u in gifs.take(20)) {
                n++
                items.add(
                    MediaFormat(
                        formatId = "img:$u",
                        label = if (gifs.size == 1) "GIF (animated)" else "GIF $n",
                        ext = guessExt(u, "gif"),
                        fileSizeApprox = 0L
                    )
                )
            }
            n = 0
            for (u in videos.take(12)) {
                n++
                val isTweetGif = u.contains("tweet_video", ignoreCase = true)
                items.add(
                    MediaFormat(
                        formatId = "vid:$u",
                        label = when {
                            isTweetGif -> "GIF video (MP4)"
                            videos.size == 1 -> "Video"
                            else -> "Video $n"
                        },
                        ext = guessExt(u, "mp4"),
                        fileSizeApprox = 0L
                    )
                )
            }
            n = 0
            for (u in images.take(40)) {
                n++
                items.add(
                    MediaFormat(
                        formatId = "img:$u",
                        label = "Image $n",
                        ext = guessExt(u, "jpg"),
                        fileSizeApprox = 0L
                    )
                )
            }
            n = 0
            for (u in audios.take(10)) {
                n++
                items.add(
                    MediaFormat(
                        formatId = "aud:$u",
                        label = if (audios.size == 1) "Audio" else "Audio $n",
                        ext = guessExt(u, "mp3"),
                        fileSizeApprox = 0L,
                        isAudioOnly = true
                    )
                )
            }

            if (items.isEmpty()) throw IllegalStateException("No downloadable media was found on this page.")

            Result.success(
                MediaMetadata(
                    url = pageUrl,
                    title = title.ifBlank { host },
                    thumbnailUrl = gifs.firstOrNull() ?: images.firstOrNull(),
                    durationSeconds = 0L,
                    site = host,
                    formats = items
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ---------------------------------------------------------------- Giphy

    private fun giphyMedia(pageUrl: String): ScanResult {
        // Match giphy.com/gifs/slug-ID, giphy.com/embed/ID, giphy.com/media/ID
        val path = pageUrl.substringBefore("?").trimEnd('/')
        val slug = path.substringAfterLast('/')
        val id = when {
            path.contains("/gifs/") -> slug.substringAfterLast('-')
            path.contains("/embed/") || path.contains("/media/") -> slug
            else -> ""
        }
        val validId = id.takeIf { it.length >= 8 && it.all { c -> c.isLetterOrDigit() } }
        val gifs = LinkedHashSet<String>()
        val videos = LinkedHashSet<String>()
        if (validId != null) {
            gifs.add("https://media.giphy.com/media/$validId/giphy.gif")
            videos.add("https://media.giphy.com/media/$validId/giphy.mp4")
            val niceTitle = slug.substringBeforeLast('-', slug).replace('-', ' ').trim()
            return ScanResult(niceTitle.ifBlank { "Giphy GIF" }, gifs.toList(), emptyList(), videos.toList())
        }
        return scanPage(pageUrl)
    }

    // ---------------------------------------------------------------- X / Twitter

    private fun tweetMedia(pageUrl: String): ScanResult {
        val empty = ScanResult("", emptyList(), emptyList(), emptyList())
        val id = Regex("""/status(?:es)?/(\d+)""").find(pageUrl)?.groupValues?.get(1) ?: return empty
        val user = Regex("""(?:x|twitter)\.com/([^/?#]+)/status""").find(pageUrl)?.groupValues?.get(1) ?: "i"

        val fx = fetchFxTwitter(user, id)
        if (fx != null && (fx.gifs.isNotEmpty() || fx.images.isNotEmpty() || fx.videos.isNotEmpty())) {
            return fx
        }
        return fetchVxTwitter(user, id) ?: empty
    }

    private fun fetchFxTwitter(user: String, id: String): ScanResult? {
        val json = try {
            httpGet("https://api.fxtwitter.com/$user/status/$id", browserAgent)
        } catch (_: Exception) {
            return null
        }
        return try {
            val tweet = JSONObject(json).optJSONObject("tweet") ?: return null
            val media = tweet.optJSONObject("media")
            val gifs = LinkedHashSet<String>()
            val images = LinkedHashSet<String>()
            val videos = LinkedHashSet<String>()

            val photos = media?.optJSONArray("photos")
            if (photos != null) {
                for (i in 0 until photos.length()) {
                    val url = photos.optJSONObject(i)?.optString("url").orEmpty()
                    if (url.startsWith("http")) {
                        if (isGifUrl(url)) gifs.add(url) else images.add(originalQuality(url))
                    }
                }
            }
            val vids = media?.optJSONArray("videos")
            if (vids != null) {
                for (i in 0 until vids.length()) {
                    val v = vids.optJSONObject(i) ?: continue
                    val url = v.optString("url").orEmpty()
                    if (url.startsWith("http")) videos.add(url)
                }
            }
            val all = media?.optJSONArray("all")
            if (all != null) {
                for (i in 0 until all.length()) {
                    val m = all.optJSONObject(i) ?: continue
                    val url = m.optString("url").orEmpty()
                    val type = m.optString("type").lowercase()
                    if (!url.startsWith("http")) continue
                    when {
                        type == "gif" || url.contains("tweet_video", ignoreCase = true) -> videos.add(url)
                        type == "video" -> videos.add(url)
                        isGifUrl(url) -> gifs.add(url)
                        else -> images.add(originalQuality(url))
                    }
                }
            }

            val text = tweet.optString("text").replace("\n", " ").trim().take(80)
            val author = tweet.optJSONObject("author")?.optString("name").orEmpty()
            ScanResult(if (text.isNotBlank()) text else author, gifs.toList(), images.toList(), videos.toList())
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchVxTwitter(user: String, id: String): ScanResult? {
        val json = try {
            httpGet("https://api.vxtwitter.com/$user/status/$id", browserAgent)
        } catch (_: Exception) {
            return null
        }
        return try {
            val root = JSONObject(json)
            val gifs = LinkedHashSet<String>()
            val images = LinkedHashSet<String>()
            val videos = LinkedHashSet<String>()
            val arr = root.optJSONArray("media_extended") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val url = m.optString("url").orEmpty()
                val type = m.optString("type").lowercase()
                if (!url.startsWith("http")) continue
                when {
                    type == "gif" || type == "video" -> videos.add(url)
                    isGifUrl(url) -> gifs.add(url)
                    else -> images.add(originalQuality(url))
                }
            }
            val text = root.optString("text").replace("\n", " ").trim().take(80)
            val author = root.optString("user_name").orEmpty()
            ScanResult(if (text.isNotBlank()) text else author, gifs.toList(), images.toList(), videos.toList())
        } catch (_: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- Reddit

    private fun redditMedia(pageUrl: String): ScanResult {
        val empty = ScanResult("", emptyList(), emptyList(), emptyList())
        val clean = pageUrl.substringBefore("?").trimEnd('/')
        val jsonUrl = if (clean.endsWith(".json")) clean else "$clean.json"
        val body = try {
            httpGet(jsonUrl, "SIPHON/1.0 (Android)")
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
            val gifs = LinkedHashSet<String>()
            val images = LinkedHashSet<String>()
            val videos = LinkedHashSet<String>()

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
                    if (gifUrl.startsWith("http")) gifs.add(gifUrl)
                    else if (imgUrl.startsWith("http")) images.add(imgUrl)
                    if (mp4Url.startsWith("http")) videos.add(mp4Url)
                }
            }

            // Direct link on post (e.g. i.redd.it/xxx.gif or i.redd.it/xxx.jpg)
            val direct = post.optString("url_overridden_by_dest").ifBlank { post.optString("url") }
                .replace("&amp;", "&")
            if (direct.startsWith("http")) {
                when {
                    isGifUrl(direct) -> gifs.add(direct)
                    directVideoExts.any { direct.substringBefore("?").lowercase().endsWith(it) } -> videos.add(direct)
                    direct.contains("i.redd.it/") || direct.contains("i.imgur.com/") -> {
                        if (direct.lowercase().endsWith(".gifv")) {
                            val b = direct.dropLast(5)
                            gifs.add("$b.gif")
                            videos.add("$b.mp4")
                        } else {
                            images.add(direct)
                        }
                    }
                }
            }

            // Reddit preview GIF / MP4 variants
            val previewImages = post.optJSONObject("preview")?.optJSONArray("images")
            if (previewImages != null) {
                for (i in 0 until previewImages.length()) {
                    val variants = previewImages.optJSONObject(i)?.optJSONObject("variants") ?: continue
                    val gifSrc = variants.optJSONObject("gif")?.optJSONObject("source")?.optString("url")?.replace("&amp;", "&").orEmpty()
                    val mp4Src = variants.optJSONObject("mp4")?.optJSONObject("source")?.optString("url")?.replace("&amp;", "&").orEmpty()
                    if (gifSrc.startsWith("http")) gifs.add(gifSrc)
                    if (mp4Src.startsWith("http")) videos.add(mp4Src)
                }
            }

            ScanResult(title, gifs.toList(), images.toList(), videos.toList())
        } catch (_: Exception) {
            empty
        }
    }

    private fun originalQuality(url: String): String {
        return if (url.contains("pbs.twimg.com") && !url.contains("name=")) {
            url + (if (url.contains("?")) "&name=orig" else "?name=orig")
        } else {
            url
        }
    }

    // ---------------------------------------------------------------- generic pages (Tenor, Pinterest, blogs, etc.)

    private fun scanPage(pageUrl: String): ScanResult {
        val html = try {
            httpGet(pageUrl, browserAgent)
        } catch (_: Exception) {
            ""
        }
        var result = parseHtml(html, pageUrl)

        if (result.gifs.isEmpty() && result.images.isEmpty() && result.videos.isEmpty() && result.audios.isEmpty()) {
            val botHtml = try {
                httpGet(pageUrl, botAgent)
            } catch (_: Exception) {
                ""
            }
            val botResult = parseHtml(botHtml, pageUrl)
            if (botResult.gifs.isNotEmpty() || botResult.images.isNotEmpty() ||
                botResult.videos.isNotEmpty() || botResult.audios.isNotEmpty()
            ) {
                result = botResult
            }
        }
        return result
    }

    private fun attr(tag: String, name: String): String? {
        val m = Regex("""\b$name\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(tag)
        return m?.groupValues?.get(1)
    }

    private fun isGifUrl(url: String): Boolean {
        val lower = url.lowercase()
        val path = lower.substringBefore("?")
        if (directGifExts.any { path.endsWith(it) }) return true
        return Regex("""(^|[?&])(format|fm|f)=gif(&|$)""").containsMatchIn(lower)
    }

    private fun isDirectVideoUrl(url: String): Boolean {
        val path = url.substringBefore("?").lowercase()
        return directVideoExts.any { path.endsWith(it) }
    }

    private fun isDirectAudioUrl(url: String): Boolean {
        val path = url.substringBefore("?").lowercase()
        return directAudioExts.any { path.endsWith(it) }
    }

    private fun isJunk(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.substringBefore("?").endsWith(".svg")) return true
        val words = listOf("sprite", "favicon", "/icon", "logo", "pixel", "spacer", "1x1", "blank.", "loading", "avatar", "emoji", "badge", "tracking")
        return words.any { lower.contains(it) }
    }

    private fun parseHtml(html: String, base: String): ScanResult {
        if (html.isBlank()) return ScanResult("", emptyList(), emptyList(), emptyList())

        val gifs = LinkedHashSet<String>()
        val images = LinkedHashSet<String>()
        val videos = LinkedHashSet<String>()
        val audios = LinkedHashSet<String>()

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

        fun addCandidateImage(url: String) {
            if (isJunk(url)) return
            if (isGifUrl(url)) gifs.add(url) else images.add(url)
        }

        var ogTitle = ""

        // 1. Meta tags (OpenGraph & Twitter cards — Tenor/Giphy put real .gif in og:image & .mp4 in og:video)
        for (m in Regex("""<meta\s[^>]*>""", RegexOption.IGNORE_CASE).findAll(html)) {
            val tag = m.value
            val key = (attr(tag, "property") ?: attr(tag, "name"))?.lowercase() ?: continue
            val content = attr(tag, "content")
            when (key) {
                "og:image", "og:image:url", "og:image:secure_url", "twitter:image", "twitter:image:src" ->
                    resolve(content)?.let { addCandidateImage(it) }
                "og:video", "og:video:url", "og:video:secure_url", "twitter:player:stream" ->
                    resolve(content)?.let { u ->
                        // Only accept actual video/GIF streams (skip HTML embed player URLs)
                        if (isGifUrl(u)) gifs.add(u)
                        else if (isDirectVideoUrl(u)) videos.add(u)
                    }
                "og:audio", "og:audio:url", "og:audio:secure_url" ->
                    resolve(content)?.let { if (isDirectAudioUrl(it)) audios.add(it) }
                "og:title" -> if (content != null) ogTitle = content
            }
        }

        // 2. JSON-LD & embedded media CDN URLs (catches Tenor media1.tenor.com/*.gif, Giphy, Pinterest, Imgur)
        for (m in Regex("""https?:\\?/\\?/[^"'\s<>]+\.(?:gif|mp4|webm|webp)(?:\?[^"'\s<>]*)?""", RegexOption.IGNORE_CASE).findAll(html)) {
            val u = resolve(m.value) ?: continue
            when {
                isGifUrl(u) && !isJunk(u) -> gifs.add(u)
                isDirectVideoUrl(u) && !isJunk(u) -> videos.add(u)
            }
            if (gifs.size >= 20 && videos.size >= 12) break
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
            when {
                isGifUrl(url) -> if (!isJunk(url)) gifs.add(url)
                isDirectVideoUrl(url) -> videos.add(url)
                isDirectAudioUrl(url) -> audios.add(url)
                tag.lowercase().startsWith("<img") -> addCandidateImage(url)
            }
        }

        // 4. <video> and <audio> tags
        for (m in Regex("""<(?:video|audio)\s[^>]*>""", RegexOption.IGNORE_CASE).findAll(html)) {
            val url = resolve(attr(m.value, "src") ?: attr(m.value, "data-src")) ?: continue
            when {
                isDirectVideoUrl(url) -> videos.add(url)
                isDirectAudioUrl(url) -> audios.add(url)
            }
        }

        val pageTitle = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.trim().orEmpty()
        val title = (if (ogTitle.isNotBlank()) ogTitle else pageTitle)
            .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").take(100)

        return ScanResult(
            title = title,
            gifs = gifs.toList().take(20),
            images = images.toList().take(40),
            videos = videos.toList().take(12),
            audios = audios.toList().take(10)
        )
    }

    private fun guessExt(url: String, fallback: String): String {
        val path = url.substringBefore("?").lowercase()
        val ext = path.substringAfterLast('.', "")
        val known = setOf("jpg", "jpeg", "png", "webp", "gif", "apng", "avif", "mp4", "webm", "m4v", "mov", "mp3", "m4a", "ogg", "wav", "flac")
        if (ext in known) return ext
        val format = Regex("""(?:format|fm|f)=([a-z0-9]+)""").find(url.lowercase())?.groupValues?.get(1)
        return if (format != null && format in known) format else fallback
    }

    private fun isVideoOnlySite(host: String, url: String): Boolean {
        val h = host.lowercase()
        val lower = url.lowercase()
        return h.endsWith("youtube.com") || h == "youtu.be" || h.endsWith("tiktok.com") ||
            h.endsWith("vimeo.com") || h.endsWith("dailymotion.com") || h.endsWith("twitch.tv") ||
            (h.endsWith("facebook.com") && (lower.contains("/watch") || lower.contains("/reel") || lower.contains("/videos"))) ||
            (h.endsWith("instagram.com") && (lower.contains("/reel") || lower.contains("/tv/")))
    }

    private fun hostOf(url: String): String {
        return try {
            val host = URL(url).host ?: ""
            if (host.startsWith("www.")) host.substring(4) else host
        } catch (_: Exception) {
            ""
        }
    }

    private fun httpGet(url: String, userAgent: String): String {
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
