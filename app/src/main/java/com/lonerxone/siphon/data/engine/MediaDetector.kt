package com.lonerxone.siphon.data.engine

import com.lonerxone.siphon.data.engine.model.MediaKind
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
        val root = SimpleJson.parseObject(jsonText) ?: return XParseResult("", emptyList())

        val items = mutableListOf<DetectedMediaItem>()
        val seenUrls = HashSet<String>()
        var hadGifPosterOnly = false

        fun addUnique(item: DetectedMediaItem) {
            val key = item.url.substringBefore("?")
            if (seenUrls.add(key)) items.add(item)
        }

        // 1. fxtwitter format: { "tweet": { "text": ..., "media": { "all": [...], "videos": [...], "photos": [...] } } }
        val tweet = root.obj("tweet")
        if (tweet != null) {
            val media = tweet.obj("media")
            val all = media?.arr("all")
            if (all != null && all.isNotEmpty()) {
                for (el in all) {
                    val m = el as? SimpleJson.Obj ?: continue
                    val parsed = parseSingleXMediaObject(m)
                    if (parsed != null) addUnique(parsed)
                    else if (isTweetGifPosterUrl(m.str("url")) || isTweetGifPosterUrl(m.str("thumbnail_url"))) {
                        hadGifPosterOnly = true
                    }
                }
            } else {
                val vids = media?.arr("videos")
                if (vids != null) {
                    for (el in vids) {
                        val v = el as? SimpleJson.Obj ?: continue
                        parseSingleXMediaObject(v, forceVideoOrGif = true)?.let { addUnique(it) }
                    }
                }
                val photos = media?.arr("photos")
                if (photos != null) {
                    for (el in photos) {
                        val p = el as? SimpleJson.Obj ?: continue
                        val url = p.str("url")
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
                                width = p.int("width", 0),
                                height = p.int("height", 0)
                            )
                        )
                    }
                }
            }
            val text = tweet.str("text").replace("\n", " ").trim().take(80)
            val author = tweet.obj("author")?.str("name").orEmpty()
            return XParseResult(
                title = if (text.isNotBlank()) text else author,
                items = filterPosters(items),
                hadGifPosterOnly = hadGifPosterOnly && items.isEmpty()
            )
        }

        // 2. vxtwitter format: { "media_extended": [...], "text": ..., "user_name": ... }
        val vxArr = root.arr("media_extended")
        if (vxArr != null) {
            for (el in vxArr) {
                val m = el as? SimpleJson.Obj ?: continue
                val parsed = parseSingleXMediaObject(m)
                if (parsed != null) addUnique(parsed)
                else if (isTweetGifPosterUrl(m.str("url")) || isTweetGifPosterUrl(m.str("thumbnail_url"))) {
                    hadGifPosterOnly = true
                }
            }
            val text = root.str("text").replace("\n", " ").trim().take(80)
            val author = root.str("user_name")
            return XParseResult(
                title = if (text.isNotBlank()) text else author,
                items = filterPosters(items),
                hadGifPosterOnly = hadGifPosterOnly && items.isEmpty()
            )
        }

        // 3. Raw Twitter API / syndication / GraphQL: extended_entities.media or mediaDetails
        val rawArr = root.obj("extended_entities")?.arr("media")
            ?: root.arr("mediaDetails")
            ?: root.obj("legacy")?.obj("extended_entities")?.arr("media")
        if (rawArr != null) {
            for (el in rawArr) {
                val m = el as? SimpleJson.Obj ?: continue
                val parsed = parseSingleXMediaObject(m)
                if (parsed != null) addUnique(parsed)
                else if (isTweetGifPosterUrl(m.str("media_url_https"))) {
                    hadGifPosterOnly = true
                }
            }
            val text = root.str("text")
                .ifBlank { root.obj("legacy")?.str("full_text").orEmpty() }
                .replace("\n", " ").trim().take(80)
            return XParseResult(
                title = text,
                items = filterPosters(items),
                hadGifPosterOnly = hadGifPosterOnly && items.isEmpty()
            )
        }

        return XParseResult("", emptyList())
    }

    private fun parseSingleXMediaObject(m: SimpleJson.Obj, forceVideoOrGif: Boolean = false): DetectedMediaItem? {
        val type = m.str("type").lowercase()
        val rawUrl = m.str("url")
            .ifBlank { m.str("media_url_https") }
            .ifBlank { m.str("media_url") }
        val thumb = m.str("thumbnail_url")
            .ifBlank { m.str("media_url_https") }
            .takeIf { it.startsWith("http") }

        val bestVariant = bestMp4VariantUrl(m.obj("video_info")?.arr("variants"))
            ?: bestMp4VariantUrl(m.arr("variants"))

        val videoUrl = when {
            bestVariant != null -> bestVariant
            rawUrl.startsWith("http") && !isTwitterVideoPosterUrl(rawUrl) -> rawUrl
            else -> ""
        }

        val isAnimatedGif = type == "animated_gif" || type == "gif" || isTweetGifVideoUrl(videoUrl)
        val isVideo = forceVideoOrGif || type == "video"

        if (isAnimatedGif || isVideo) {
            if (videoUrl.isBlank()) return null
            val durationMs = m.obj("video_info")?.long("duration_millis", 0L) ?: 0L
            val durationSec = if (durationMs > 0L) durationMs / 1000.0
            else {
                val d = m.dbl("duration", Double.NaN)
                when {
                    !d.isNaN() && d > 0.0 -> d
                    else -> {
                        val ms = m.dbl("duration_millis", 0.0)
                        if (ms > 0.0) ms / 1000.0 else 0.0
                    }
                }
            }
            val w = m.int("width", m.obj("original_info")?.int("width", 0) ?: 0)
            val h = m.int("height", m.obj("original_info")?.int("height", 0) ?: 0)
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
            width = m.int("width", 0),
            height = m.int("height", 0)
        )
    }

    private fun bestMp4VariantUrl(variants: List<Any?>?): String? {
        if (variants.isNullOrEmpty()) return null
        var bestUrl: String? = null
        var bestBitrate = -1L
        for (el in variants) {
            val v = el as? SimpleJson.Obj ?: continue
            val ct = v.str("content_type").lowercase()
            val u = v.str("url")
            if (!u.startsWith("http")) continue
            if (ct.isNotBlank() && ct != "video/mp4") continue
            val bitrate = v.long("bitrate", 0L)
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

/**
 * Tiny pure-Kotlin JSON parser so MediaDetector has zero Android/org.json dependency
 * and runs identically on Android and JVM unit tests.
 */
private class SimpleJson(private val s: String) {
    private var pos = 0

    class Obj(private val map: Map<String, Any?>) {
        fun obj(key: String): Obj? = map[key] as? Obj
        @Suppress("UNCHECKED_CAST")
        fun arr(key: String): List<Any?>? = map[key] as? List<Any?>
        fun str(key: String): String = (map[key] as? String).orEmpty()
        fun int(key: String, default: Int): Int = (map[key] as? Number)?.toInt() ?: default
        fun long(key: String, default: Long): Long = (map[key] as? Number)?.toLong() ?: default
        fun dbl(key: String, default: Double): Double = (map[key] as? Number)?.toDouble() ?: default
    }

    private fun skipWs() {
        while (pos < s.length && s[pos].isWhitespace()) pos++
    }

    private fun parseValue(): Any? {
        skipWs()
        if (pos >= s.length) return null
        return when (s[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> { pos += 4; true }
            'f' -> { pos += 5; false }
            'n' -> { pos += 4; null }
            else -> parseNumber()
        }
    }

    private fun parseObject(): Obj {
        pos++ // '{'
        val map = LinkedHashMap<String, Any?>()
        skipWs()
        if (pos < s.length && s[pos] == '}') {
            pos++
            return Obj(map)
        }
        while (pos < s.length) {
            skipWs()
            if (pos >= s.length || s[pos] != '"') break
            val key = parseString()
            skipWs()
            if (pos < s.length && s[pos] == ':') pos++
            map[key] = parseValue()
            skipWs()
            if (pos < s.length && s[pos] == ',') {
                pos++
            } else {
                if (pos < s.length && s[pos] == '}') pos++
                break
            }
        }
        return Obj(map)
    }

    private fun parseArray(): List<Any?> {
        pos++ // '['
        val list = ArrayList<Any?>()
        skipWs()
        if (pos < s.length && s[pos] == ']') {
            pos++
            return list
        }
        while (pos < s.length) {
            list.add(parseValue())
            skipWs()
            if (pos < s.length && s[pos] == ',') {
                pos++
            } else {
                if (pos < s.length && s[pos] == ']') pos++
                break
            }
        }
        return list
    }

    private fun parseString(): String {
        pos++ // opening '"'
        val sb = StringBuilder()
        while (pos < s.length) {
            val c = s[pos++]
            if (c == '"') break
            if (c == '\\' && pos < s.length) {
                when (val esc = s[pos++]) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> if (pos + 4 <= s.length) {
                        val hex = s.substring(pos, pos + 4)
                        pos += 4
                        sb.append(hex.toInt(16).toChar())
                    }
                    else -> sb.append(esc)
                }
            } else {
                sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun parseNumber(): Number {
        val start = pos
        while (pos < s.length && (s[pos].isDigit() || s[pos] in "-+.eE")) pos++
        val raw = s.substring(start, pos)
        return if (raw.contains('.') || raw.contains('e', ignoreCase = true)) {
            raw.toDoubleOrNull() ?: 0.0
        } else {
            raw.toLongOrNull() ?: 0L
        }
    }

    companion object {
        fun parseObject(text: String): Obj? = try {
            SimpleJson(text).parseValue() as? Obj
        } catch (_: Exception) {
            null
        }
    }
}
