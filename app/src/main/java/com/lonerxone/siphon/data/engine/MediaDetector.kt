package com.lonerxone.siphon.data.engine

import com.lonerxone.siphon.data.engine.model.MediaKind
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.net.URI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class SniffedFileType(
    val kind: MediaKind,
    val ext: String,
    val mimeType: String
)

data class DetectedMediaItem(
    val url: String,
    val kind: MediaKind,
    val ext: String,
    val thumbnailUrl: String? = null,
    val isMp4Gif: Boolean = false,
    val isPoster: Boolean = false,
    val hasAudio: Boolean = true,
    val width: Int = 0,
    val height: Int = 0,
    val durationSeconds: Double = 0.0,
    val fps: Double = 0.0,
    val referer: String = "",
    val label: String = ""
)

data class XParseResult(
    val title: String,
    val items: List<DetectedMediaItem>,
    val hadGifPosterOnly: Boolean = false
)

/**
 * Single shared media detection, classification, magic-byte sniffing, and X/GIF parsing
 * module used by BOTH the pasted-link flow and the in-app browser.
 */
object MediaDetector {

    const val MAX_GIF_FPS = 25.0
    const val GIF_WARN_BYTES = 10L * 1024L * 1024L
    const val GIF_AUTO_DOWNSCALE_BYTES = 20L * 1024L * 1024L

    private val directVideoExts = setOf("mp4", "m4v", "webm", "mkv", "mov", "avi", "flv", "3gp", "wmv")
    private val directAudioExts = setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "wma", "aiff")
    private val directImageExts = setOf("jpg", "jpeg", "png", "webp", "bmp", "avif", "heic", "heif", "jfif")
    private val directGifExts = setOf("gif", "apng")
    private val fileExts = setOf("pdf", "zip", "apk", "rar", "7z", "epub", "docx", "xlsx", "pptx")

    private val mediaCdnImageHosts = listOf(
        "media.tenor.com", "media1.tenor.com", "c.tenor.com",
        "media.giphy.com", "media0.giphy.com", "media1.giphy.com",
        "media2.giphy.com", "media3.giphy.com", "media4.giphy.com", "i.giphy.com",
        "i.redd.it", "preview.redd.it", "pbs.twimg.com", "i.imgur.com",
        "i.pinimg.com", "cdn.discordapp.com", "media.discordapp.net"
    )

    private val junkMarkers = listOf(
        "doubleclick", "googlesyndication", "adservice", "/ads/", "adsystem",
        "analytics", "tracking", "beacon", "pixel", "telemetry", "/ping",
        "sprite", "favicon", "/icon", "spacer", "1x1", "blank.", "emoji"
    )

    // ---------------------------------------------------------------- URL helpers

    fun hostOf(url: String): String {
        return try {
            val host = URI(url).host?.lowercase() ?: ""
            if (host.startsWith("www.")) host.substring(4) else host
        } catch (_: Exception) {
            ""
        }
    }

    fun isXHost(url: String): Boolean {
        val h = hostOf(url)
        return h == "x.com" || h.endsWith(".x.com") ||
            h == "twitter.com" || h.endsWith(".twitter.com") ||
            h == "fxtwitter.com" || h == "vxtwitter.com" || h == "fixupx.com"
    }

    fun isXStatusUrl(url: String): Boolean =
        isXHost(url) && Regex("""/status(?:es)?/\d+""").containsMatchIn(url)

    fun extractTweetInfo(url: String): Pair<String, String>? {
        val id = Regex("""/status(?:es)?/(\d+)""").find(url)?.groupValues?.get(1) ?: return null
        val user = Regex("""(?:x|twitter|fxtwitter|vxtwitter|fixupx)\.com/([^/?#]+)/status""")
            .find(url)?.groupValues?.get(1) ?: "i"
        return user to id
    }

    /**
     * Only omit `--no-playlist` on social post URLs that can contain multiple media items
     * (e.g., X posts with multiple photos/GIFs/videos, Instagram carousels, Reddit galleries).
     * Never omit `--no-playlist` on YouTube/TikTok/Vimeo so playlist links don't download everything.
     */
    fun isMultiMediaPostUrl(url: String): Boolean {
        val h = hostOf(url)
        val lower = url.lowercase()
        return when {
            isXStatusUrl(url) -> true
            (h == "instagram.com" || h.endsWith(".instagram.com")) &&
                (lower.contains("/p/") || lower.contains("/stories/")) -> true
            (h == "reddit.com" || h.endsWith(".reddit.com") || h == "redd.it") &&
                (lower.contains("/comments/") || lower.contains("/gallery/")) -> true
            (h == "bsky.app" || h.endsWith(".bsky.app")) && lower.contains("/post/") -> true
            (h == "threads.net" || h.endsWith(".threads.net")) && lower.contains("/post/") -> true
            else -> false
        }
    }

    fun isTweetGifVideoUrl(url: String): Boolean =
        url.contains("video.twimg.com/tweet_video/", ignoreCase = true) ||
            url.contains("/tweet_video/", ignoreCase = true)

    fun isTweetGifPosterUrl(url: String): Boolean =
        url.contains("pbs.twimg.com/tweet_video_thumb/", ignoreCase = true) ||
            url.contains("/tweet_video_thumb/", ignoreCase = true)

    fun isTwitterVideoPosterUrl(url: String): Boolean =
        url.contains("pbs.twimg.com/ext_tw_video_thumb/", ignoreCase = true) ||
            url.contains("pbs.twimg.com/amplify_video_thumb/", ignoreCase = true) ||
            isTweetGifPosterUrl(url)

    fun isGifSiteMp4Url(url: String): Boolean {
        val h = hostOf(url)
        val path = url.substringBefore("?").lowercase()
        if (!path.endsWith(".mp4") && !path.endsWith(".webm")) return false
        return isTweetGifVideoUrl(url) ||
            h.endsWith("tenor.com") ||
            h.endsWith("giphy.com") ||
            (h == "i.imgur.com" && path.endsWith(".mp4"))
    }

    fun isGifUrl(url: String): Boolean {
        val lower = url.lowercase()
        val path = lower.substringBefore("?")
        if (directGifExts.any { path.endsWith(".$it") }) return true
        return Regex("""(^|[?&])(format|fm|f)=gif(&|$)""").containsMatchIn(lower)
    }

    fun originalTwitterImageUrl(url: String): String {
        if (!url.contains("pbs.twimg.com", ignoreCase = true)) return url
        if (isTwitterVideoPosterUrl(url)) return url
        return if (url.contains("name=")) {
            url.replace(Regex("""name=[^&]+"""), "name=orig")
        } else {
            url + (if (url.contains("?")) "&name=orig" else "?name=orig")
        }
    }

    fun guessExtFromUrl(url: String, fallback: String): String {
        val path = url.substringBefore("?").lowercase()
        val ext = path.substringAfterLast('.', "")
        val known = directImageExts + directGifExts + directVideoExts + directAudioExts + fileExts
        if (ext in known) return ext
        val format = Regex("""(?:format|fm|f)=([a-z0-9]+)""").find(url.lowercase())?.groupValues?.get(1)
        return if (format != null && format in known) format else fallback
    }

    // ---------------------------------------------------------------- Magic-byte sniffing

    /**
     * Inspects the first bytes of a file or HTTP body to determine the true media type,
     * independent of URL extensions or misconfigured servers.
     */
    fun sniffHeader(bytes: ByteArray, length: Int = bytes.size): SniffedFileType? {
        val len = min(bytes.size, length)
        if (len < 4) return null

        // GIF87a or GIF89a
        if (len >= 6 &&
            bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte() &&
            bytes[3] == 0x38.toByte() &&
            (bytes[4] == 0x37.toByte() || bytes[4] == 0x39.toByte()) &&
            bytes[5] == 0x61.toByte()
        ) {
            return SniffedFileType(MediaKind.GIF, "gif", "image/gif")
        }

        // ISO Base Media File Format: ....ftyp<brand>
        if (len >= 12 &&
            bytes[4] == 0x66.toByte() && bytes[5] == 0x74.toByte() &&
            bytes[6] == 0x79.toByte() && bytes[7] == 0x70.toByte()
        ) {
            val brand = String(bytes, 8, 4, Charsets.US_ASCII).lowercase()
            return when {
                brand.startsWith("avi") -> SniffedFileType(MediaKind.IMAGE, "avif", "image/avif")
                brand == "heic" || brand == "heix" || brand == "hevc" || brand == "mif1" ->
                    SniffedFileType(MediaKind.IMAGE, "heic", "image/heic")
                brand.startsWith("qt") -> SniffedFileType(MediaKind.VIDEO, "mov", "video/quicktime")
                brand == "m4a " -> SniffedFileType(MediaKind.AUDIO, "m4a", "audio/mp4")
                else -> SniffedFileType(MediaKind.VIDEO, "mp4", "video/mp4")
            }
        }

        // WebM / MKV (EBML header: 1A 45 DF A3)
        if (bytes[0] == 0x1A.toByte() && bytes[1] == 0x45.toByte() &&
            bytes[2] == 0xDF.toByte() && bytes[3] == 0xA3.toByte()
        ) {
            val ascii = String(bytes, 0, min(len, 64), Charsets.ISO_8859_1)
            return if (ascii.contains("matroska", ignoreCase = true)) {
                SniffedFileType(MediaKind.VIDEO, "mkv", "video/x-matroska")
            } else {
                SniffedFileType(MediaKind.VIDEO, "webm", "video/webm")
            }
        }

        // RIFF container: WEBP (static or animated) or WAVE
        if (len >= 12 &&
            bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte()
        ) {
            val fourcc = String(bytes, 8, 4, Charsets.US_ASCII)
            if (fourcc == "WEBP") {
                val head = String(bytes, 0, min(len, 64), Charsets.ISO_8859_1)
                val animated = head.contains("ANIM") || head.contains("ANMF")
                return SniffedFileType(
                    kind = if (animated) MediaKind.GIF else MediaKind.IMAGE,
                    ext = "webp",
                    mimeType = "image/webp"
                )
            }
            if (fourcc == "WAVE") {
                return SniffedFileType(MediaKind.AUDIO, "wav", "audio/wav")
            }
        }

        // PNG (check for acTL chunk -> animated PNG / APNG)
        if (len >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()
        ) {
            val head = String(bytes, 0, min(len, 128), Charsets.ISO_8859_1)
            return if (head.contains("acTL")) {
                SniffedFileType(MediaKind.GIF, "apng", "image/apng")
            } else {
                SniffedFileType(MediaKind.IMAGE, "png", "image/png")
            }
        }

        // JPEG: FF D8 FF
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return SniffedFileType(MediaKind.IMAGE, "jpg", "image/jpeg")
        }

        // MP3 (ID3 or MPEG frame sync)
        if ((bytes[0] == 0x49.toByte() && bytes[1] == 0x44.toByte() && bytes[2] == 0x33.toByte()) ||
            (bytes[0] == 0xFF.toByte() && (bytes[1].toInt() and 0xE0) == 0xE0)
        ) {
            return SniffedFileType(MediaKind.AUDIO, "mp3", "audio/mpeg")
        }

        // Ogg
        if (bytes[0] == 0x4F.toByte() && bytes[1] == 0x67.toByte() &&
            bytes[2] == 0x67.toByte() && bytes[3] == 0x53.toByte()
        ) {
            return SniffedFileType(MediaKind.AUDIO, "ogg", "audio/ogg")
        }

        // FLAC
        if (bytes[0] == 0x66.toByte() && bytes[1] == 0x4C.toByte() &&
            bytes[2] == 0x61.toByte() && bytes[3] == 0x43.toByte()
        ) {
            return SniffedFileType(MediaKind.AUDIO, "flac", "audio/flac")
        }

        return null
    }

    fun sniffFile(file: File): SniffedFileType? {
        if (!file.exists() || !file.isFile || file.length() < 4L) return null
        return try {
            val buf = ByteArray(128)
            val read = FileInputStream(file).use { it.read(buf) }
            if (read > 0) sniffHeader(buf, read) else null
        } catch (_: Exception) {
            null
        }
    }

    fun mimeTypeForExt(ext: String): String = when (ext.lowercase().trimStart('.')) {
        "gif" -> "image/gif"
        "apng" -> "image/apng"
        "mp4", "m4v" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "avi" -> "video/x-msvideo"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "ogg" -> "audio/ogg"
        "opus" -> "audio/opus"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        "jpg", "jpeg", "jfif" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "avif" -> "image/avif"
        "heic", "heif" -> "image/heic"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "apk" -> "application/vnd.android.package-archive"
        else -> "application/octet-stream"
    }

    // ---------------------------------------------------------------- Shared URL + MIME classifier

    /**
     * Shared classifier used by BOTH the in-app browser network/DOM sniffer and direct URL probing.
     * Returns null for non-media URLs (HTML pages, scripts, ad trackers, junk assets).
     */
    fun classifyUrl(
        url: String,
        contentType: String? = null,
        referer: String = "",
        headerBytes: ByteArray? = null
    ): DetectedMediaItem? {
        val clean = url.substringBefore("#")
        val lower = clean.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        if (junkMarkers.any { lower.contains(it) }) return null

        val mime = contentType?.substringBefore(";")?.trim()?.lowercase().orEmpty()
        val sniffed = headerBytes?.let { sniffHeader(it) }

        // X GIF MP4 (video.twimg.com/tweet_video/...)
        if (isTweetGifVideoUrl(clean)) {
            return DetectedMediaItem(
                url = clean,
                kind = MediaKind.GIF,
                ext = "mp4",
                isMp4Gif = true,
                hasAudio = false,
                referer = referer,
                label = "GIF"
            )
        }

        // X GIF poster or video thumbnail — NEVER treat as a normal downloadable image
        if (isTwitterVideoPosterUrl(clean)) {
            return DetectedMediaItem(
                url = clean,
                kind = MediaKind.IMAGE,
                ext = guessExtFromUrl(clean, "jpg"),
                isPoster = true,
                hasAudio = false,
                referer = referer,
                label = "Poster"
            )
        }

        // Magic-byte sniffed type takes priority over URL extension
        if (sniffed != null) {
            val mp4Gif = sniffed.kind == MediaKind.VIDEO && isGifSiteMp4Url(clean)
            return DetectedMediaItem(
                url = clean,
                kind = if (mp4Gif) MediaKind.GIF else sniffed.kind,
                ext = sniffed.ext,
                isMp4Gif = mp4Gif,
                hasAudio = !mp4Gif && sniffed.kind != MediaKind.GIF && sniffed.kind != MediaKind.IMAGE,
                referer = referer
            )
        }

        // HTTP Content-Type takes priority over URL extension
        if (mime.isNotBlank()) {
            when {
                mime == "image/gif" || mime == "image/apng" -> {
                    val ext = if (mime == "image/apng") "apng" else "gif"
                    return DetectedMediaItem(clean, MediaKind.GIF, ext, hasAudio = false, referer = referer)
                }
                mime.startsWith("video/") -> {
                    val ext = when {
                        mime.contains("webm") -> "webm"
                        mime.contains("quicktime") -> "mov"
                        mime.contains("matroska") -> "mkv"
                        else -> guessExtFromUrl(clean, "mp4")
                    }
                    val mp4Gif = isGifSiteMp4Url(clean)
                    return DetectedMediaItem(
                        url = clean,
                        kind = if (mp4Gif) MediaKind.GIF else MediaKind.VIDEO,
                        ext = ext,
                        isMp4Gif = mp4Gif,
                        hasAudio = !mp4Gif,
                        referer = referer
                    )
                }
                mime.startsWith("audio/") -> {
                    val ext = guessExtFromUrl(clean, "mp3")
                    return DetectedMediaItem(clean, MediaKind.AUDIO, ext, hasAudio = true, referer = referer)
                }
                mime.startsWith("image/") && !mime.contains("svg") -> {
                    val ext = when {
                        mime.contains("png") -> "png"
                        mime.contains("webp") -> "webp"
                        mime.contains("avif") -> "avif"
                        mime.contains("heic") -> "heic"
                        else -> "jpg"
                    }
                    return DetectedMediaItem(clean, MediaKind.IMAGE, ext, hasAudio = false, referer = referer)
                }
            }
        }

        val path = lower.substringBefore("?")
        val ext = path.substringAfterLast('.', "")
        val query = lower.substringAfter("?", "")
        val queryFormat = Regex("""(?:^|&)(?:format|fm|f)=([a-z0-9]+)""").find(query)?.groupValues?.get(1)

        // Streaming playlists (HLS / DASH)
        if (ext == "m3u8" || ext == "mpd") {
            return DetectedMediaItem(clean, MediaKind.VIDEO, "mp4", hasAudio = true, referer = referer, label = "Stream")
        }

        // Real GIF / APNG by extension or query parameter
        if (ext in directGifExts || queryFormat == "gif" || queryFormat == "apng") {
            return DetectedMediaItem(clean, MediaKind.GIF, queryFormat ?: ext, hasAudio = false, referer = referer)
        }

        // Direct video (check if it's an MP4-backed GIF from X/Tenor/Giphy/Imgur)
        if (ext in directVideoExts || queryFormat in directVideoExts) {
            val mp4Gif = isGifSiteMp4Url(clean)
            return DetectedMediaItem(
                url = clean,
                kind = if (mp4Gif) MediaKind.GIF else MediaKind.VIDEO,
                ext = queryFormat ?: ext,
                isMp4Gif = mp4Gif,
                hasAudio = !mp4Gif,
                referer = referer
            )
        }

        // Direct audio
        if (ext in directAudioExts) {
            return DetectedMediaItem(clean, MediaKind.AUDIO, ext, hasAudio = true, referer = referer)
        }

        // Images on known media CDNs (including Twitter ?format=jpg without .jpg path extension)
        val isKnownImageHost = mediaCdnImageHosts.any { lower.contains(it) }
        if (isKnownImageHost && (ext in directImageExts || queryFormat in directImageExts)) {
            val resolvedUrl = if (lower.contains("pbs.twimg.com/media/")) originalTwitterImageUrl(clean) else clean
            return DetectedMediaItem(
                url = resolvedUrl,
                kind = MediaKind.IMAGE,
                ext = queryFormat ?: ext,
                hasAudio = false,
                referer = referer
            )
        }

        // Direct downloadable files
        if (ext in fileExts) {
            return DetectedMediaItem(clean, MediaKind.FILE, ext, hasAudio = false, referer = referer)
        }

        return null
    }

    /**
     * Suppresses tweet_video_thumb / video poster frames whenever a real video/GIF exists,
     * and never offers a tweet_video_thumb poster as a standalone downloadable image.
     */
    fun filterPosters(items: List<DetectedMediaItem>): List<DetectedMediaItem> {
        val posterByBase = items.filter { it.isPoster }
        val nonPosters = items.filter { !it.isPoster }
        if (posterByBase.isEmpty()) return nonPosters

        // Attach poster URL as thumbnail preview to any MP4 GIF that doesn't have one yet
        val fallbackPoster = posterByBase.firstOrNull { isTweetGifPosterUrl(it.url) }?.url
            ?: posterByBase.firstOrNull()?.url

        return nonPosters.map { item ->
            if (item.thumbnailUrl.isNullOrBlank() && (item.isMp4Gif || item.kind == MediaKind.VIDEO)) {
                item.copy(thumbnailUrl = fallbackPoster)
            } else {
                item
            }
        }
    }

    // ---------------------------------------------------------------- X / Twitter JSON parser

    /**
     * Parses X/Twitter media from fxtwitter, vxtwitter, or raw Twitter/GraphQL/syndication JSON.
     * - Recognizes `animated_gif`, `gif`, and `video_info.variants` (`video.twimg.com/tweet_video/...`).
     * - Never offers `pbs.twimg.com/tweet_video_thumb/...` as a download; uses it only as preview thumbnail.
     * - Preserves every media item in multi-media tweets with its exact MediaKind.
     */
    fun parseXJson(jsonText: String): XParseResult {
        val root = try {
            JSONObject(jsonText)
        } catch (_: Exception) {
            return XParseResult("", emptyList())
        }

        val items = mutableListOf<DetectedMediaItem>()
        val seenUrls = HashSet<String>()
        var hadGifPosterOnly = false

        fun addUnique(item: DetectedMediaItem) {
            val key = item.url.substringBefore("?")
            if (seenUrls.add(key)) items.add(item)
        }

        // 1. fxtwitter format: { "tweet": { "text": ..., "media": { "all": [...], "videos": [...], "photos": [...] } } }
        val tweet = root.optJSONObject("tweet")
        if (tweet != null) {
            val media = tweet.optJSONObject("media")
            val all = media?.optJSONArray("all")
            if (all != null && all.length() > 0) {
                for (i in 0 until all.length()) {
                    val m = all.optJSONObject(i) ?: continue
                    val parsed = parseSingleXMediaObject(m)
                    if (parsed != null) addUnique(parsed)
                    else if (isTweetGifPosterUrl(m.optString("url")) || isTweetGifPosterUrl(m.optString("thumbnail_url"))) {
                        hadGifPosterOnly = true
                    }
                }
            } else {
                val vids = media?.optJSONArray("videos")
                if (vids != null) {
                    for (i in 0 until vids.length()) {
                        val v = vids.optJSONObject(i) ?: continue
                        parseSingleXMediaObject(v, forceVideoOrGif = true)?.let { addUnique(it) }
                    }
                }
                val photos = media?.optJSONArray("photos")
                if (photos != null) {
                    for (i in 0 until photos.length()) {
                        val p = photos.optJSONObject(i) ?: continue
                        val url = p.optString("url").orEmpty()
                        if (!url.startsWith("http")) continue
                        if (isTwitterVideoPosterUrl(url)) {
                            hadGifPosterOnly = true
                            continue
                        }
                        addUnique(
                            DetectedMediaItem(
                                url = originalTwitterImageUrl(url),
                                kind = if (isGifUrl(url)) MediaKind.GIF else MediaKind.IMAGE,
                                ext = guessExtFromUrl(url, "jpg"),
                                thumbnailUrl = url,
                                hasAudio = false,
                                width = p.optInt("width", 0),
                                height = p.optInt("height", 0)
                            )
                        )
                    }
                }
            }
            val text = tweet.optString("text").replace("\n", " ").trim().take(80)
            val author = tweet.optJSONObject("author")?.optString("name").orEmpty()
            return XParseResult(
                title = if (text.isNotBlank()) text else author,
                items = filterPosters(items),
                hadGifPosterOnly = hadGifPosterOnly && items.isEmpty()
            )
        }

        // 2. vxtwitter format: { "media_extended": [...], "text": ..., "user_name": ... }
        val vxArr = root.optJSONArray("media_extended")
        if (vxArr != null) {
            for (i in 0 until vxArr.length()) {
                val m = vxArr.optJSONObject(i) ?: continue
                val parsed = parseSingleXMediaObject(m)
                if (parsed != null) addUnique(parsed)
                else if (isTweetGifPosterUrl(m.optString("url")) || isTweetGifPosterUrl(m.optString("thumbnail_url"))) {
                    hadGifPosterOnly = true
                }
            }
            val text = root.optString("text").replace("\n", " ").trim().take(80)
            val author = root.optString("user_name").orEmpty()
            return XParseResult(
                title = if (text.isNotBlank()) text else author,
                items = filterPosters(items),
                hadGifPosterOnly = hadGifPosterOnly && items.isEmpty()
            )
        }

        // 3. Raw Twitter API / syndication / GraphQL: extended_entities.media or mediaDetails
        val rawArr = root.optJSONObject("extended_entities")?.optJSONArray("media")
            ?: root.optJSONArray("mediaDetails")
            ?: root.optJSONObject("legacy")?.optJSONObject("extended_entities")?.optJSONArray("media")
        if (rawArr != null) {
            for (i in 0 until rawArr.length()) {
                val m = rawArr.optJSONObject(i) ?: continue
                val parsed = parseSingleXMediaObject(m)
                if (parsed != null) addUnique(parsed)
                else if (isTweetGifPosterUrl(m.optString("media_url_https"))) {
                    hadGifPosterOnly = true
                }
            }
            val text = root.optString("text")
                .ifBlank { root.optJSONObject("legacy")?.optString("full_text").orEmpty() }
                .replace("\n", " ").trim().take(80)
            return XParseResult(
                title = text,
                items = filterPosters(items),
                hadGifPosterOnly = hadGifPosterOnly && items.isEmpty()
            )
        }

        return XParseResult("", emptyList())
    }

    private fun parseSingleXMediaObject(m: JSONObject, forceVideoOrGif: Boolean = false): DetectedMediaItem? {
        val type = m.optString("type").lowercase()
        val rawUrl = m.optString("url")
            .ifBlank { m.optString("media_url_https") }
            .ifBlank { m.optString("media_url") }
        val thumb = m.optString("thumbnail_url")
            .ifBlank { m.optString("media_url_https") }
            .takeIf { it.startsWith("http") }

        val bestVariant = bestMp4VariantUrl(m.optJSONObject("video_info")?.optJSONArray("variants"))
            ?: bestMp4VariantUrl(m.optJSONArray("variants"))

        val videoUrl = when {
            bestVariant != null -> bestVariant
            rawUrl.startsWith("http") && !isTwitterVideoPosterUrl(rawUrl) -> rawUrl
            else -> ""
        }

        val isAnimatedGif = type == "animated_gif" || type == "gif" || isTweetGifVideoUrl(videoUrl)
        val isVideo = forceVideoOrGif || type == "video"

        if (isAnimatedGif || isVideo) {
            if (videoUrl.isBlank()) return null
            val durationMs = m.optJSONObject("video_info")?.optLong("duration_millis", 0L) ?: 0L
            val durationSec = if (durationMs > 0L) durationMs / 1000.0
            else m.optDouble("duration", m.optDouble("duration_millis", 0.0) / 1000.0).takeIf { !it.isNaN() && it > 0 } ?: 0.0
            val w = m.optInt("width", m.optJSONObject("original_info")?.optInt("width", 0) ?: 0)
            val h = m.optInt("height", m.optJSONObject("original_info")?.optInt("height", 0) ?: 0)
            return DetectedMediaItem(
                url = videoUrl,
                kind = if (isAnimatedGif) MediaKind.GIF else MediaKind.VIDEO,
                ext = guessExtFromUrl(videoUrl, "mp4"),
                thumbnailUrl = thumb,
                isMp4Gif = isAnimatedGif,
                hasAudio = !isAnimatedGif,
                width = w,
                height = h,
                durationSeconds = durationSec
            )
        }

        if (!rawUrl.startsWith("http")) return null
        if (isTwitterVideoPosterUrl(rawUrl)) return null

        val realGif = isGifUrl(rawUrl)
        return DetectedMediaItem(
            url = if (realGif) rawUrl else originalTwitterImageUrl(rawUrl),
            kind = if (realGif) MediaKind.GIF else MediaKind.IMAGE,
            ext = guessExtFromUrl(rawUrl, if (realGif) "gif" else "jpg"),
            thumbnailUrl = thumb ?: rawUrl,
            hasAudio = false,
            width = m.optInt("width", 0),
            height = m.optInt("height", 0)
        )
    }

    private fun bestMp4VariantUrl(variants: JSONArray?): String? {
        if (variants == null || variants.length() == 0) return null
        var bestUrl: String? = null
        var bestBitrate = -1L
        for (i in 0 until variants.length()) {
            val v = variants.optJSONObject(i) ?: continue
            val ct = v.optString("content_type").lowercase()
            val u = v.optString("url")
            if (!u.startsWith("http")) continue
            if (ct.isNotBlank() && ct != "video/mp4") continue
            val bitrate = v.optLong("bitrate", 0L)
            if (bestUrl == null || bitrate >= bestBitrate) {
                bestBitrate = bitrate
                bestUrl = u
            }
        }
        return bestUrl
    }

    // ---------------------------------------------------------------- GIF sizing & conversion math

    /**
     * Computes target FPS (source frame rate, capped at 25) and target width (original size
     * unless the estimated GIF would exceed [GIF_AUTO_DOWNSCALE_BYTES]), plus estimated byte size.
     */
    data class GifConversionPlan(
        val targetFps: Double,
        val targetWidth: Int, // 0 means keep original width
        val estimatedBytes: Long,
        val shouldWarnLarge: Boolean
    )

    fun planGifConversion(
        sourceWidth: Int,
        sourceHeight: Int,
        sourceFps: Double,
        durationSeconds: Double
    ): GifConversionPlan {
        val effectiveFps = when {
            sourceFps > 0.0 -> min(sourceFps, MAX_GIF_FPS)
            else -> 20.0
        }
        val dur = if (durationSeconds > 0.0) durationSeconds else 4.0
        val w = if (sourceWidth > 0) sourceWidth else 480
        val h = if (sourceHeight > 0) sourceHeight else 480

        val rawEstimate = estimateGifBytes(w, h, effectiveFps, dur)
        if (rawEstimate <= GIF_AUTO_DOWNSCALE_BYTES || sourceWidth <= 0) {
            return GifConversionPlan(
                targetFps = effectiveFps,
                targetWidth = 0, // preserve original dimensions
                estimatedBytes = rawEstimate,
                shouldWarnLarge = rawEstimate >= GIF_WARN_BYTES
            )
        }

        // Only downscale if the GIF would be very large (> 20 MB), keeping aspect ratio & even width
        val scale = sqrt(GIF_AUTO_DOWNSCALE_BYTES.toDouble() / rawEstimate.toDouble()).coerceIn(0.35, 1.0)
        val scaledW = ((w * scale).roundToInt() / 2 * 2).coerceAtLeast(320)
        val scaledH = (h * (scaledW.toDouble() / w.toDouble())).roundToInt()
        val scaledEstimate = estimateGifBytes(scaledW, scaledH, effectiveFps, dur)
        return GifConversionPlan(
            targetFps = effectiveFps,
            targetWidth = scaledW,
            estimatedBytes = scaledEstimate,
            shouldWarnLarge = scaledEstimate >= GIF_WARN_BYTES
        )
    }

    fun estimateGifBytes(width: Int, height: Int, fps: Double, durationSeconds: Double): Long {
        if (width <= 0 || height <= 0 || fps <= 0.0 || durationSeconds <= 0.0) return 0L
        // Palette-optimized LZW GIF typically averages ~0.18 bytes per pixel-frame
        val totalFrames = fps * durationSeconds
        return (width.toDouble() * height.toDouble() * totalFrames * 0.18).toLong().coerceAtLeast(16_384L)
    }
}
