package com.lonerxone.siphon.data.engine

import android.content.Context
import com.lonerxone.siphon.data.db.entity.EngineType
import com.lonerxone.siphon.data.engine.model.DownloadProgress
import com.lonerxone.siphon.data.engine.model.DownloadRequest
import com.lonerxone.siphon.data.engine.model.MediaFormat
import com.lonerxone.siphon.data.engine.model.MediaMetadata
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

private data class Fmt(
    val id: String,
    val ext: String,
    val protocol: String,
    val shortSide: Int,
    val bitrate: Double,
    val vcodec: String,
    val acodec: String,
    val hasVideo: Boolean,
    val hasConfirmedAudio: Boolean,
    val isAudioOnly: Boolean,
    val size: Long
)

private class DirectSource(
    val url: String,
    val headers: Map<String, String>,
    val fileName: String
)

private fun JSONObject.str(name: String): String {
    val s = optString(name, "")
    return if (s == "null") "" else s
}

@Singleton
class YtDlpEngine @Inject constructor(
    @ApplicationContext private val context: Context
) : DownloadEngine {

    override val engineType: EngineType = EngineType.YT_DLP

    private val activeProcesses = ConcurrentHashMap<String, String>()
    private val directConnections = ConcurrentHashMap<String, HttpURLConnection>()
    private val pausedIds = ConcurrentHashMap.newKeySet<String>()
    private val metadataCache = ConcurrentHashMap<String, Pair<Long, MediaMetadata>>()
    private val infoJsonCache = ConcurrentHashMap<String, String>()

    private val sizeRegex = Regex("""of\s+~?\s*([\d.]+)\s*([KMGT]?i?B)""")
    private val speedRegex = Regex("""at\s+([\d.]+)\s*([KMGT]?i?B)/s""")
    private val percentRegex = Regex("""(\d+(?:\.\d+)?)%""")
    private val fragRegex = Regex("""frag\s+(\d+)/(\d+)""")
    private val ariaRegex = Regex("""([\d.]+)([KMGT]?i?B)/([\d.]+)([KMGT]?i?B)\((\d+)%\).*?DL:([\d.]+)([KMGT]?i?B)""")
    private val intermediateFileRegex = Regex("""\.f[\w-]+\.\w+$""")

    // ---------------------------------------------------------------- metadata

    override suspend fun fetchMetadata(url: String): Result<MediaMetadata> {
        // The same link inspected again within 10 minutes is answered instantly
        val cached = metadataCache[url]
        if (cached != null && System.currentTimeMillis() - cached.first < 10L * 60 * 1000) {
            return Result.success(cached.second)
        }
        val result = fetchMetadataUncached(url)
        result.getOrNull()?.let {
            if (metadataCache.size > 100) metadataCache.clear()
            metadataCache[url] = Pair(System.currentTimeMillis(), it)
        }
        return result
    }

    private suspend fun fetchMetadataUncached(url: String): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        try {
            val siteName = extractDomain(url)

            // If the site changed and the engine can't read it, update the engine once and retry
            val rawText = try {
                runInfo(url)
            } catch (e: Exception) {
                runInfoRecover(url, e)
            }

            val jsonStart = rawText.indexOf('{')
            if (jsonStart < 0) throw IllegalStateException("No media information found for this link.")
            val jsonText = rawText.substring(jsonStart)
            val root = JSONObject(jsonText)

            // Keep the info so the download step does not need to extract the page again
            saveInfoFile(url, jsonText)

            // Handle multi-media posts (e.g. X post with multiple videos/GIFs when --no-playlist is omitted)
            val entriesArr = root.optJSONArray("entries")
            if (entriesArr != null && entriesArr.length() > 1) {
                val multiFormats = mutableListOf<MediaFormat>()
                var firstThumb: String? = null
                for (i in 0 until entriesArr.length()) {
                    val entry = entriesArr.optJSONObject(i) ?: continue
                    val entryUrl = entry.str("url").ifBlank { bestDirectMp4Url(entry) }
                    if (!entryUrl.startsWith("http")) continue
                    val entryThumb = entry.str("thumbnail").ifBlank { null }
                    if (firstThumb == null) firstThumb = entryThumb
                    val isGif = isEntrySilentGif(entry, entryUrl)
                    val w = entry.optInt("width", 0)
                    val h = entry.optInt("height", 0)
                    val fps = entry.optDouble("fps", 0.0).takeIf { !it.isNaN() } ?: 0.0
                    val dur = entry.optDouble("duration", 0.0).takeIf { !it.isNaN() } ?: 0.0
                    val plan = if (isGif) MediaDetector.planGifConversion(w, h, fps, dur) else null
                    val ext = entry.str("ext").ifBlank { "mp4" }
                    multiFormats.add(
                        MediaFormat(
                            formatId = if (isGif) "gifmp4:$entryUrl" else "vid:$entryUrl",
                            label = if (isGif) "GIF ${i + 1}" else "Video ${i + 1}",
                            ext = ext,
                            fileSizeApprox = entry.optLong("filesize", entry.optLong("filesize_approx", 0L)),
                            kind = if (isGif) com.lonerxone.siphon.data.engine.model.MediaKind.GIF else com.lonerxone.siphon.data.engine.model.MediaKind.VIDEO,
                            previewUrl = if (isGif) entryUrl else entryThumb,
                            sourceUrl = entryUrl,
                            isMp4Gif = isGif,
                            hasAudio = !isGif && entryHasAudio(entry),
                            estimatedGifBytes = plan?.estimatedBytes ?: 0L,
                            width = w,
                            height = h,
                            fps = fps,
                            durationSeconds = dur
                        )
                    )
                }
                if (multiFormats.isNotEmpty()) {
                    val title = root.str("title").ifBlank { "Media Download" }
                    return@withContext Result.success(
                        MediaMetadata(
                            url = url,
                            title = title,
                            thumbnailUrl = firstThumb,
                            durationSeconds = 0L,
                            site = siteName,
                            formats = multiFormats,
                            hasAudio = multiFormats.any { it.hasAudio }
                        )
                    )
                }
            }

            // Unwrap single-element playlist entry if present
            val target = if (entriesArr != null && entriesArr.length() == 1) {
                entriesArr.optJSONObject(0) ?: root
            } else {
                root
            }

            val title = target.str("title").ifBlank { root.str("title").ifBlank { "Media Download" } }
            val thumbnail = target.str("thumbnail").ifBlank { null } ?: run {
                val thumbs = target.optJSONArray("thumbnails")
                var picked: String? = null
                if (thumbs != null) {
                    for (i in thumbs.length() - 1 downTo 0) {
                        val u = thumbs.optJSONObject(i)?.str("url") ?: ""
                        if (u.startsWith("http")) {
                            picked = u
                            break
                        }
                    }
                }
                picked
            }
            val durationRaw = target.optDouble("duration", 0.0)
            val duration = if (durationRaw.isNaN()) 0L else durationRaw.toLong()
            val rootExt = target.str("ext").ifBlank { "mp4" }
            val rootExact = target.optLong("filesize", 0L)
            val rootSize = if (rootExact > 0L) rootExact else target.optLong("filesize_approx", 0L)

            val formats = buildFormatOptions(target, duration).ifEmpty {
                val hasAudio = entryHasAudio(target)
                val fallbackList = mutableListOf(
                    MediaFormat(
                        formatId = "bv*+ba/b",
                        label = if (hasAudio) "Best quality (with audio)" else "Best quality",
                        ext = rootExt,
                        fileSizeApprox = rootSize,
                        hasAudio = hasAudio
                    )
                )
                if (hasAudio) {
                    val estAudio = if (duration > 0L) duration * 16_000L else 0L
                    fallbackList.add(
                        MediaFormat(
                            formatId = "audio:mp3",
                            label = "Audio only (MP3)",
                            ext = "mp3",
                            fileSizeApprox = estAudio,
                            isAudioOnly = true,
                            kind = com.lonerxone.siphon.data.engine.model.MediaKind.AUDIO
                        )
                    )
                    fallbackList.add(
                        MediaFormat(
                            formatId = "audio:m4a",
                            label = "Audio only (M4A)",
                            ext = "m4a",
                            fileSizeApprox = estAudio,
                            isAudioOnly = true,
                            kind = com.lonerxone.siphon.data.engine.model.MediaKind.AUDIO
                        )
                    )
                }
                fallbackList
            }

            Result.success(
                MediaMetadata(
                    url = url,
                    title = title,
                    thumbnailUrl = thumbnail,
                    durationSeconds = duration,
                    site = siteName,
                    formats = formats,
                    hasAudio = formats.any { it.hasAudio }
                )
            )
        } catch (e: Exception) {
            Result.failure(Exception(parseErrorMessage(e), e))
        }
    }

    private fun runInfo(url: String): String {
        val request = YoutubeDLRequest(url).apply {
            addOption("--dump-single-json")
            // Omit --no-playlist ONLY for multi-media social posts so YouTube playlists never download everything
            if (!MediaDetector.isMultiMediaPostUrl(url)) {
                addOption("--no-playlist")
            }
            addOption("--no-warnings")
            addOption("--socket-timeout", "15")
            addOption("--force-ipv4")
            // Use local on-device browser cookies ONLY for X/Twitter (never sent to third parties)
            if (MediaDetector.isXHost(url)) {
                BrowserCookieExporter.exportXCookies(context)?.let { cookieFile ->
                    addOption("--cookies", cookieFile.absolutePath)
                }
            }
            if (isYoutube(url)) {
                addOption("--extractor-args", "youtube:skip=translated_subs")
            }
        }
        val response = YoutubeDL.getInstance().execute(
            request = request,
            processId = "info-" + System.nanoTime()
        ) { _, _, _ -> }
        return response.out.trim()
    }

    private fun isYoutube(url: String): Boolean {
        val host = try {
            URI(url).host?.lowercase() ?: ""
        } catch (e: Exception) {
            ""
        }
        return host.endsWith("youtube.com") || host == "youtu.be" || host.endsWith("youtube-nocookie.com")
    }

    private fun runInfoClient(url: String, client: String): String {
        val request = YoutubeDLRequest(url).apply {
            addOption("--dump-single-json")
            addOption("--no-playlist")
            addOption("--no-warnings")
            addOption("--socket-timeout", "15")
            addOption("--force-ipv4")
            addOption("--extractor-args", "youtube:player_client=$client")
        }
        val response = YoutubeDL.getInstance().execute(
            request = request,
            processId = "info-" + System.nanoTime()
        ) { _, _, _ -> }
        return response.out.trim()
    }

    /** When the first attempt fails: update the engine, then try other YouTube clients. */
    private fun runInfoRecover(url: String, first: Exception): String {
        var lastError: Exception = first

        if (isExtractorProblem(first.message) && tryEngineUpdate()) {
            try {
                return runInfo(url)
            } catch (e: Exception) {
                lastError = e
            }
        }

        if (isYoutube(url)) {
            for (client in listOf("ios", "tv", "android_vr", "mweb")) {
                try {
                    return runInfoClient(url, client)
                } catch (e: Exception) {
                    lastError = e
                }
            }
        }

        throw lastError
    }

    private fun isExtractorProblem(message: String?): Boolean {
        if (message == null) return false
        return message.contains("Unable to extract", ignoreCase = true) ||
            message.contains("ExtractorError", ignoreCase = true) ||
            message.contains("yt-dlp -U", ignoreCase = true)
    }

    private fun tryEngineUpdate(): Boolean {
        val prefs = context.getSharedPreferences("siphon_engine", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("last_heal", 0L) < 15L * 60 * 1000) return false
        prefs.edit().putLong("last_heal", now).apply()
        return try {
            val status = YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.NIGHTLY)
            if (status == YoutubeDL.UpdateStatus.DONE) {
                prefs.edit().putLong("last_update", now).apply()
                true
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun sha1(text: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(text.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun infoDir(): File {
        val dir = File(context.cacheDir, "info")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun saveInfoFile(url: String, json: String) {
        try {
            val dir = infoDir()
            val cutoff = System.currentTimeMillis() - 6L * 60 * 60 * 1000
            dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
            val file = File(dir, sha1(url) + ".json")
            file.writeText(json)
            if (infoJsonCache.size > 40) infoJsonCache.clear()
            infoJsonCache[file.absolutePath] = json
        } catch (_: Exception) {
        }
    }

    private fun readInfoJson(infoFile: File): String {
        return infoJsonCache[infoFile.absolutePath] ?: infoFile.readText().also {
            if (infoJsonCache.size > 40) infoJsonCache.clear()
            infoJsonCache[infoFile.absolutePath] = it
        }
    }

    private fun loadInfoFile(url: String): File? {
        val file = File(infoDir(), sha1(url) + ".json")
        val fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < 3L * 60 * 60 * 1000
        return if (fresh) file else null
    }

    private fun buildFormatOptions(root: JSONObject, durationSeconds: Long): List<MediaFormat> {
        val audioExts = setOf("m4a", "mp3", "opus", "ogg", "aac", "wav", "flac", "weba")
        val parsed = mutableListOf<Fmt>()
        val arr = root.optJSONArray("formats")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                val id = f.str("format_id")
                if (id.isBlank()) continue
                val protocol = f.str("protocol").lowercase()
                if (protocol.startsWith("mhtml")) continue
                if (f.str("format_note").equals("storyboard", ignoreCase = true)) continue

                val ext = f.str("ext").lowercase()
                val vcodecRaw = f.str("vcodec").lowercase()
                val acodecRaw = f.str("acodec").lowercase()
                val height = f.optInt("height", 0)
                val width = f.optInt("width", 0)
                val tbrRaw = f.optDouble("tbr", 0.0)
                val abrRaw = f.optDouble("abr", 0.0)
                val tbr = if (tbrRaw.isNaN()) 0.0 else tbrRaw
                val abr = if (abrRaw.isNaN()) 0.0 else abrRaw
                val bitrate = maxOf(tbr, abr)

                val hasVideo = vcodecRaw != "none" && (vcodecRaw.isNotBlank() || height > 0 || width > 0)
                val isAudioOnly = !hasVideo && acodecRaw != "none" &&
                    (acodecRaw.isNotBlank() || abr > 0.0 || ext in audioExts)
                val hasConfirmedAudio = acodecRaw != "none" && acodecRaw.isNotBlank()
                if (!hasVideo && !isAudioOnly) continue

                val shortSide = if (width > 0 && height > 0) minOf(width, height) else maxOf(height, width)

                val exact = f.optLong("filesize", 0L)
                val approx = f.optLong("filesize_approx", 0L)
                val estimated = if (durationSeconds > 0L && bitrate > 0.0) {
                    (bitrate * 1000.0 / 8.0 * durationSeconds).toLong()
                } else {
                    0L
                }
                val size = if (exact > 0L) exact else if (approx > 0L) approx else estimated

                parsed.add(
                    Fmt(
                        id = id,
                        ext = ext,
                        protocol = protocol,
                        shortSide = shortSide,
                        bitrate = bitrate,
                        vcodec = vcodecRaw,
                        acodec = acodecRaw,
                        hasVideo = hasVideo,
                        hasConfirmedAudio = hasConfirmedAudio,
                        isAudioOnly = isAudioOnly,
                        size = size
                    )
                )
            }
        }

        val videos = parsed.filter { it.hasVideo }
        val audios = parsed.filter { it.isAudioOnly }
        val bestAudio = audios
            .sortedWith(
                compareByDescending<Fmt> {
                    it.ext == "m4a" || it.acodec.startsWith("mp4a") || it.acodec.startsWith("aac")
                }.thenByDescending { it.bitrate }
            )
            .firstOrNull()

        fun isProgressiveMuxed(f: Fmt): Boolean {
            val adaptive = f.protocol.contains("m3u8") ||
                f.protocol.contains("dash") ||
                f.protocol.contains("f4m")
            if (adaptive) return false
            if (f.acodec == "none") return false
            if (f.hasConfirmedAudio) return true
            // Progressive HTTP MP4/WebM on sites like X, TikTok, Instagram often omit acodec when already muxed
            return (f.protocol == "https" || f.protocol == "http" || f.protocol.isBlank()) &&
                f.ext in setOf("mp4", "webm", "mov", "mkv") &&
                !f.id.contains("video", ignoreCase = true) &&
                !f.id.startsWith("dash", ignoreCase = true) &&
                !f.id.startsWith("hls", ignoreCase = true)
        }

        val bestMp4Url = bestDirectMp4Url(root)
        val isSilentGif = isEntrySilentGif(root, bestMp4Url)

        // X GIF (silent looping MP4): offer Save as MP4 vs Save as GIF, with NO Audio-only options
        if (isSilentGif && videos.isNotEmpty()) {
            val bestVid = videos.maxByOrNull { it.bitrate } ?: videos.first()
            val w = root.optInt("width", 0)
            val h = root.optInt("height", 0)
            val fps = root.optDouble("fps", 0.0).takeIf { !it.isNaN() } ?: 0.0
            val dur = root.optDouble("duration", durationSeconds.toDouble()).takeIf { !it.isNaN() } ?: durationSeconds.toDouble()
            val plan = MediaDetector.planGifConversion(w, h, fps, dur)
            return listOf(
                MediaFormat(
                    formatId = bestVid.id,
                    label = "Save as MP4 (Original)",
                    ext = "mp4",
                    fileSizeApprox = bestVid.size,
                    kind = com.lonerxone.siphon.data.engine.model.MediaKind.GIF,
                    previewUrl = bestMp4Url.ifBlank { null },
                    sourceUrl = bestMp4Url.ifBlank { null },
                    isMp4Gif = true,
                    hasAudio = false,
                    width = w,
                    height = h,
                    fps = fps,
                    durationSeconds = dur
                ),
                MediaFormat(
                    formatId = "gif:convert",
                    label = "Save as GIF (.gif)",
                    ext = "gif",
                    fileSizeApprox = plan.estimatedBytes,
                    kind = com.lonerxone.siphon.data.engine.model.MediaKind.GIF,
                    previewUrl = bestMp4Url.ifBlank { null },
                    sourceUrl = bestMp4Url.ifBlank { null },
                    isMp4Gif = true,
                    hasAudio = false,
                    estimatedGifBytes = plan.estimatedBytes,
                    width = w,
                    height = h,
                    fps = fps,
                    durationSeconds = dur
                )
            )
        }

        val hasAnyAudioTrack = bestAudio != null ||
            videos.any { it.hasConfirmedAudio || (it.acodec != "none" && isProgressiveMuxed(it)) }

        val standard = listOf(2160, 1440, 1080, 720, 480, 360, 240)
        fun bucketOf(side: Int): Int = standard.firstOrNull { side >= it * 0.9 } ?: 240
        val groups = videos.groupBy { bucketOf(it.shortSide) }

        val options = mutableListOf<MediaFormat>()
        for (bucket in standard) {
            val group = groups[bucket] ?: continue
            // Prefer progressive muxed streams with audio (e.g. X http-* MP4), then H.264/avc1, then highest bitrate
            val best = group
                .sortedWith(
                    compareByDescending<Fmt> { isProgressiveMuxed(it) }
                        .thenByDescending { it.vcodec.startsWith("avc1") || it.vcodec.contains("h264") || it.ext == "mp4" }
                        .thenByDescending { it.bitrate }
                )
                .first()

            val muxed = isProgressiveMuxed(best)
            val audio = bestAudio
            val selector = when {
                muxed && best.hasConfirmedAudio -> best.id
                muxed && audio == null -> best.id
                muxed && audio != null -> "${best.id}/${best.id}+${audio.id}/bv*[height<=$bucket]+ba/b"
                audio != null -> "${best.id}+${audio.id}/${best.id}+ba/bv*[height<=$bucket]+ba/b[height<=$bucket]/bv*+ba/b"
                else -> "${best.id}+ba/${best.id}/bv*+ba/b"
            }
            val needsAudioSize = !muxed && audio != null
            val totalSize = best.size + (if (needsAudioSize && audio != null) audio.size else 0L)
            options.add(
                MediaFormat(
                    formatId = selector,
                    label = bucketLabel(bucket),
                    ext = if (!muxed && audio != null) "mp4" else best.ext.ifBlank { "mp4" },
                    fileSizeApprox = totalSize,
                    resolution = "${bucket}p",
                    kind = com.lonerxone.siphon.data.engine.model.MediaKind.VIDEO,
                    hasAudio = hasAnyAudioTrack
                )
            )
        }

        // Offer animated GIF conversion for short clips (<= 30s)
        if (options.isNotEmpty() && durationSeconds in 1L..30L) {
            val w = root.optInt("width", 0)
            val h = root.optInt("height", 0)
            val fps = root.optDouble("fps", 0.0).takeIf { !it.isNaN() } ?: 0.0
            val plan = MediaDetector.planGifConversion(w, h, fps, durationSeconds.toDouble())
            options.add(
                MediaFormat(
                    formatId = "gif:convert",
                    label = "Save as GIF (.gif)",
                    ext = "gif",
                    fileSizeApprox = plan.estimatedBytes,
                    kind = com.lonerxone.siphon.data.engine.model.MediaKind.GIF,
                    isMp4Gif = true,
                    hasAudio = false,
                    estimatedGifBytes = plan.estimatedBytes,
                    width = w,
                    height = h,
                    fps = fps,
                    durationSeconds = durationSeconds.toDouble()
                )
            )
        }

        // Hide "Audio only" for GIFs and any media with no audio track
        if (hasAnyAudioTrack) {
            val audioChoice = bestAudio
            if (audioChoice != null) {
                val audioExt = audioChoice.ext.ifBlank { "m4a" }
                options.add(
                    MediaFormat(
                        formatId = audioChoice.id,
                        label = "Audio only (Original)",
                        ext = audioExt,
                        fileSizeApprox = audioChoice.size,
                        isAudioOnly = true,
                        kind = com.lonerxone.siphon.data.engine.model.MediaKind.AUDIO,
                        hasAudio = true
                    )
                )
                if (!audioExt.equals("mp3", ignoreCase = true)) {
                    options.add(
                        MediaFormat(
                            formatId = "audio:mp3",
                            label = "Audio only (MP3)",
                            ext = "mp3",
                            fileSizeApprox = audioChoice.size,
                            isAudioOnly = true,
                            kind = com.lonerxone.siphon.data.engine.model.MediaKind.AUDIO,
                            hasAudio = true
                        )
                    )
                }
            } else if (options.isNotEmpty()) {
                val estAudioBytes = if (durationSeconds > 0L) durationSeconds * 16_000L else 0L
                options.add(
                    MediaFormat(
                        formatId = "audio:mp3",
                        label = "Audio only (MP3)",
                        ext = "mp3",
                        fileSizeApprox = estAudioBytes,
                        isAudioOnly = true,
                        kind = com.lonerxone.siphon.data.engine.model.MediaKind.AUDIO,
                        hasAudio = true
                    )
                )
                options.add(
                    MediaFormat(
                        formatId = "audio:m4a",
                        label = "Audio only (M4A)",
                        ext = "m4a",
                        fileSizeApprox = estAudioBytes,
                        isAudioOnly = true,
                        kind = com.lonerxone.siphon.data.engine.model.MediaKind.AUDIO,
                        hasAudio = true
                    )
                )
            }
        }

        return options
    }

    private fun bestDirectMp4Url(obj: JSONObject): String {
        val direct = obj.str("url")
        if (direct.startsWith("http") && direct.substringBefore("?").lowercase().endsWith(".mp4")) return direct
        val arr = obj.optJSONArray("formats") ?: return direct
        var best = ""
        var bestBr = -1.0
        for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            val u = f.str("url")
            if (!u.startsWith("http")) continue
            if (MediaDetector.isTweetGifVideoUrl(u)) return u
            if (f.str("ext").equals("mp4", true)) {
                val br = f.optDouble("tbr", 0.0).takeIf { !it.isNaN() } ?: 0.0
                if (best.isBlank() || br >= bestBr) {
                    bestBr = br
                    best = u
                }
            }
        }
        return best.ifBlank { direct }
    }

    private fun isEntrySilentGif(obj: JSONObject, directUrl: String): Boolean {
        if (MediaDetector.isTweetGifVideoUrl(directUrl)) return true
        val arr = obj.optJSONArray("formats")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                if (MediaDetector.isTweetGifVideoUrl(f.str("url"))) return true
            }
        }
        val ext = obj.str("ext").lowercase()
        if (ext == "gif") return true
        return false
    }

    private fun entryHasAudio(obj: JSONObject): Boolean {
        if (isEntrySilentGif(obj, bestDirectMp4Url(obj))) return false
        val arr = obj.optJSONArray("formats") ?: return !obj.str("acodec").equals("none", true)
        var anyUnknown = false
        for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            val ac = f.str("acodec").lowercase()
            if (ac.isNotBlank() && ac != "none") return true
            if (ac.isBlank()) anyUnknown = true
        }
        return anyUnknown
    }

    private fun bucketLabel(bucket: Int): String = when (bucket) {
        2160 -> "4K Ultra HD"
        1440 -> "1440p QHD"
        1080 -> "1080p Full HD"
        720 -> "720p HD"
        480 -> "480p"
        360 -> "360p"
        else -> "${bucket}p"
    }

    // ---------------------------------------------------------------- download

    override suspend fun startDownload(
        request: DownloadRequest,
        onProgress: (DownloadProgress) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        pausedIds.remove(request.id)
        activeProcesses[request.id] = request.id

        try {
            if (!request.outputDir.exists()) {
                request.outputDir.mkdirs()
            }

            val fid = request.formatId ?: "bv*+ba/b"
            val infoFile = loadInfoFile(request.url)

            // Attempt 1: plain HTTP download of a direct file (fastest, no Python)
            if (infoFile != null) {
                val source = directSourceFor(infoFile, fid)
                if (source != null) {
                    try {
                        val file = downloadDirectFast(request, source, onProgress)
                        return@withContext Result.success(file)
                    } catch (e: Exception) {
                        if (pausedIds.contains(request.id)) {
                            return@withContext Result.failure(Exception("Paused"))
                        }
                    }
                }
            }

            // Attempt 2: yt-dlp with the saved info and multi-connection aria2c
            // Attempt 3: yt-dlp doing everything itself
            val attempts = if (infoFile != null) listOf(infoFile, null) else listOf<File?>(null)
            var lastError: Exception? = null
            for (attemptInfo in attempts) {
                try {
                    val file = runYtDlp(request, fid, attemptInfo, onProgress)
                    return@withContext Result.success(file)
                } catch (e: Exception) {
                    lastError = e
                    if (pausedIds.contains(request.id)) break
                }
            }

            val error = lastError ?: IllegalStateException("Download failed")
            Result.failure(Exception(parseErrorMessage(error), error))
        } finally {
            activeProcesses.remove(request.id)
            directConnections.remove(request.id)
        }
    }

    private fun directSourceFor(infoFile: File, formatId: String): DirectSource? {
        if (formatId.contains("+") || formatId.startsWith("audio:") || formatId.startsWith("gif:")) return null
        val primaryId = formatId.substringBefore("/")
        if (primaryId.contains("+") || primaryId.startsWith("bv") || primaryId.startsWith("ba")) return null
        return try {
            val root = JSONObject(readInfoJson(infoFile))
            if (root.str("extractor_key").lowercase().contains("youtube")) return null

            var chosen: JSONObject? = null
            val arr = root.optJSONArray("formats")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (o.str("format_id") == primaryId) {
                        chosen = o
                        break
                    }
                }
            }
            val src: JSONObject = chosen ?: (if (primaryId == "best") root else return null)

            // Never bypass yt-dlp+FFmpeg if the chosen stream explicitly has no audio track
            if (src.str("acodec").equals("none", ignoreCase = true)) return null

            val mediaUrl = src.str("url")
            val protocol = src.str("protocol").ifBlank { "https" }.lowercase()
            if (!mediaUrl.startsWith("http")) return null
            if (protocol != "https" && protocol != "http") return null
            if (src.has("fragments")) return null

            val headers = LinkedHashMap<String, String>()
            val hdr = src.optJSONObject("http_headers") ?: root.optJSONObject("http_headers")
            if (hdr != null) {
                val keys = hdr.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    headers[k] = hdr.optString(k)
                }
            }
            val cookies = src.str("cookies")
            if (cookies.isNotBlank()) headers["Cookie"] = cookies

            val ext = src.str("ext").ifBlank { root.str("ext").ifBlank { "mp4" } }
            val title = root.str("title").ifBlank { "download" }
            val id = root.str("id")
            val safeTitle = title.replace(Regex("""[\\/:*?"<>|\n\r]"""), "_").take(100).trim()
            val name = if (id.isNotBlank()) "$safeTitle [$id].$ext" else "$safeTitle.$ext"
            DirectSource(mediaUrl, headers, name)
        } catch (e: Exception) {
            null
        }
    }

    private fun downloadDirect(
        request: DownloadRequest,
        source: DirectSource,
        onProgress: (DownloadProgress) -> Unit
    ): File {
        val target = File(request.outputDir, source.fileName)
        val part = File(request.outputDir, source.fileName + ".part")
        var startAt = if (part.exists()) part.length() else 0L

        val conn = (URL(source.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 30000
            instanceFollowRedirects = true
            source.headers.forEach { (k, v) ->
                if (!k.equals("Accept-Encoding", ignoreCase = true)) setRequestProperty(k, v)
            }
            setRequestProperty("Accept-Encoding", "identity")
            if (startAt > 0L) setRequestProperty("Range", "bytes=$startAt-")
        }
        directConnections[request.id] = conn

        try {
            val code = conn.responseCode
            if (code != 200 && code != 206) {
                if (code == 416) part.delete()
                throw IOException("HTTP $code")
            }
            val append = code == 206 && startAt > 0L
            if (!append) startAt = 0L

            val remaining = conn.contentLengthLong
            val total = if (remaining > 0L) remaining + startAt else 0L
            var done = startAt
            var lastTick = System.currentTimeMillis()
            var lastBytes = done

            conn.inputStream.use { input ->
                FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        done += read
                        val now = System.currentTimeMillis()
                        if (now - lastTick >= 500L) {
                            val speed = ((done - lastBytes) * 1000L) / (now - lastTick)
                            val pct = if (total > 0L) done * 100f / total else 0f
                            val eta = if (speed > 0L && total > 0L) (total - done) / speed else 0L
                            onProgress(
                                DownloadProgress(
                                    progressPercent = pct,
                                    bytesDownloaded = done,
                                    totalBytes = total,
                                    speedBps = speed,
                                    etaSeconds = eta
                                )
                            )
                            lastTick = now
                            lastBytes = done
                        }
                    }
                }
            }

            if (total > 0L && done < total) throw IOException("Connection closed early")
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) throw IOException("Could not finish the file")
            onProgress(
                DownloadProgress(
                    progressPercent = 100f,
                    bytesDownloaded = done,
                    totalBytes = done,
                    speedBps = 0L,
                    etaSeconds = 0L
                )
            )
            return target
        } finally {
            directConnections.remove(request.id)
            conn.disconnect()
        }
    }

    private fun downloadDirectFast(
        request: DownloadRequest,
        source: DirectSource,
        onProgress: (DownloadProgress) -> Unit
    ): File {
        val target = File(request.outputDir, source.fileName)
        val part = File(request.outputDir, source.fileName + ".part")

        val result = HttpDownloader.download(
            url = source.url,
            headers = source.headers,
            partFile = part,
            isCancelled = { pausedIds.contains(request.id) },
            onProgress = { done, total, speed ->
                val percent = if (total > 0L) (done * 96f / total).coerceIn(0f, 96f) else 0f
                val eta = if (speed > 0L && total > done) (total - done) / speed else 0L
                onProgress(
                    DownloadProgress(
                        progressPercent = percent,
                        bytesDownloaded = done,
                        totalBytes = total,
                        speedBps = speed,
                        etaSeconds = eta
                    )
                )
            },
            segmentCount = request.segmentCount,
            speedLimitKbps = request.speedLimitKbps
        )

        if (target.exists()) target.delete()
        if (!part.renameTo(target)) throw IOException("Could not finish the file")
        onProgress(
            DownloadProgress(
                progressPercent = 96f,
                bytesDownloaded = result.bytes,
                totalBytes = result.bytes,
                speedBps = 0L,
                etaSeconds = 0L
            )
        )
        return target
    }

    /**
     * Checks whether aria2c is safe for this info JSON. Adaptive HLS/m3u8/DASH streams (like X,
     * Reddit, Twitch) download and merge audio much more reliably with yt-dlp's native
     * multi-fragment downloader than with external aria2c.
     */
    private fun canUseAria2c(infoFile: File, fid: String): Boolean {
        return try {
            val root = JSONObject(readInfoJson(infoFile))
            val primaryIds = fid.substringBefore("/").split("+").map { it.trim() }.toSet()
            val arr = root.optJSONArray("formats") ?: return false
            var matchedAny = false
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.str("format_id") in primaryIds) {
                    matchedAny = true
                    val proto = o.str("protocol").lowercase()
                    if (proto.contains("m3u8") || proto.contains("dash") || proto.contains("f4m") || o.has("fragments")) {
                        return false
                    }
                }
            }
            matchedAny
        } catch (_: Exception) {
            false
        }
    }

    private fun runYtDlp(
        request: DownloadRequest,
        fid: String,
        infoFile: File?,
        onProgress: (DownloadProgress) -> Unit
    ): File {
        val ytdlRequest = if (infoFile != null) {
            YoutubeDLRequest(emptyList())
        } else {
            YoutubeDLRequest(request.url)
        }

        val isAudioExtract = fid == "audio:mp3" || fid == "audio:m4a"
        val isGifConvert = fid == "gif:convert"
        val useAria2c = infoFile != null && !isAudioExtract && !isGifConvert && canUseAria2c(infoFile, fid)

        ytdlRequest.apply {
            if (infoFile != null) {
                addOption("--load-info-json", infoFile.absolutePath)
                if (useAria2c) {
                    val segs = request.segmentCount.coerceIn(1, 8)
                    addOption("--downloader", "libaria2c.so")
                    addOption(
                        "--external-downloader-args",
                        "aria2c:-x $segs -s $segs -k 1M --min-split-size=1M --file-allocation=none --max-tries=5 --retry-wait=1"
                    )
                }
            }

            val outTemplate = File(request.outputDir, "%(title).100s [%(id)s].%(ext)s").absolutePath
            addOption("-o", outTemplate)

            if (!MediaDetector.isMultiMediaPostUrl(request.url)) {
                addOption("--no-playlist")
            }
            if (MediaDetector.isXHost(request.url)) {
                BrowserCookieExporter.exportXCookies(context)?.let { cookieFile ->
                    addOption("--cookies", cookieFile.absolutePath)
                }
            }
            addOption("-c")
            addOption("--retries", "10")
            addOption("--fragment-retries", "10")
            addOption("--socket-timeout", "25")
            addOption("--concurrent-fragments", "16")
            addOption("--buffer-size", "64K")
            addOption("--http-chunk-size", "10M")
            addOption("--force-ipv4")
            addOption("--add-metadata")
            addOption("--no-mtime")
            RequestHeaderRegistry.get(request.url)?.forEach { (headerName, headerValue) ->
                if (headerValue.isNotBlank()) addOption("--add-header", "$headerName:$headerValue")
            }

            when (fid) {
                "audio:mp3" -> {
                    addOption("-f", "bestaudio/best")
                    addOption("-x")
                    addOption("--audio-format", "mp3")
                    addOption("--audio-quality", "0")
                }
                "audio:m4a" -> {
                    addOption("-f", "bestaudio/best")
                    addOption("-x")
                    addOption("--audio-format", "m4a")
                    addOption("--audio-quality", "0")
                }
                "gif:convert" -> {
                    // Download best MP4 first, then convert with GifConverter (source FPS capped at 25, original size unless > 20 MB)
                    addOption("-f", "bestvideo[ext=mp4]/best[ext=mp4]/best")
                    addOption("--merge-output-format", "mp4")
                }
                else -> {
                    val formatArg = if (fid.contains("/")) fid else "$fid/bv*+ba/b"
                    addOption("-f", formatArg)
                    addOption("--merge-output-format", "mp4")
                }
            }

            if (request.speedLimitKbps > 0) {
                addOption("-r", "${request.speedLimitKbps}K")
            }
        }

        // Smooth, strictly monotonic multi-stream progress tracking (handles yt-dlp, aria2c, HLS frags, and FFmpeg merge)
        val expectsDualStream = !isAudioExtract && !isGifConvert && (fid.contains("+") || fid.contains("bv*+ba"))
        var streamIndex = 0
        var lastRawPct = 0f
        var highestMappedPct = 0f
        var currentStreamTotal = 0L
        var accumulatedCompletedBytes = 0L
        var lastTotalEmitted = 0L
        var lastDoneEmitted = 0L
        var smoothSpeed = 0L

        fun toBytes(n: String, u: String): Long {
            val v = n.toDoubleOrNull() ?: return 0L
            val mul = when (u.uppercase().take(1)) {
                "K" -> 1024.0
                "M" -> 1024.0 * 1024.0
                "G" -> 1024.0 * 1024.0 * 1024.0
                "T" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
                else -> 1.0
            }
            return (v * mul).toLong()
        }

        YoutubeDL.getInstance().execute(
            request = ytdlRequest,
            processId = request.id
        ) { progress, etaInSeconds, line ->
            val text = line ?: ""

            // Detect post-processing (FFmpeg audio merge / MP3 extraction / GIF encode / metadata)
            if (text.contains("[Merger]", ignoreCase = true) ||
                text.contains("[Fixup", ignoreCase = true) ||
                text.contains("[ExtractAudio]", ignoreCase = true) ||
                text.contains("[VideoConvertor]", ignoreCase = true) ||
                text.contains("[Metadata]", ignoreCase = true)
            ) {
                val mergePct = maxOf(highestMappedPct, 96.5f)
                highestMappedPct = mergePct
                onProgress(
                    DownloadProgress(
                        progressPercent = mergePct,
                        bytesDownloaded = maxOf(lastDoneEmitted, lastTotalEmitted),
                        totalBytes = lastTotalEmitted,
                        speedBps = 0L,
                        etaSeconds = 0L
                    )
                )
                return@execute
            }

            // Detect transition from video stream -> audio stream
            if (text.contains("[download] Destination:", ignoreCase = true)) {
                if (lastRawPct > 15f || currentStreamTotal > 0L) {
                    streamIndex++
                    accumulatedCompletedBytes += currentStreamTotal
                    currentStreamTotal = 0L
                    lastRawPct = 0f
                }
                return@execute
            }

            val ariaMatch = ariaRegex.find(text)
            val sizeMatch = sizeRegex.find(text)
            val speedMatch = speedRegex.find(text)
            val fragMatch = fragRegex.find(text)

            var rawPct = -1f
            var streamSize = 0L
            var streamDone = 0L
            var speedBytes = 0L

            if (ariaMatch != null) {
                streamDone = toBytes(ariaMatch.groupValues[1], ariaMatch.groupValues[2])
                streamSize = toBytes(ariaMatch.groupValues[3], ariaMatch.groupValues[4])
                rawPct = ariaMatch.groupValues[5].toFloatOrNull()
                    ?: if (streamSize > 0L) (streamDone * 100f / streamSize) else -1f
                speedBytes = toBytes(ariaMatch.groupValues[6], ariaMatch.groupValues[7])
            } else {
                rawPct = when {
                    progress in 0f..100f -> progress
                    text.contains("[download]") -> percentRegex.find(text)?.groupValues?.get(1)?.toFloatOrNull() ?: -1f
                    else -> -1f
                }
                if (rawPct < 0f && fragMatch != null) {
                    val cur = fragMatch.groupValues[1].toFloatOrNull() ?: 0f
                    val tot = fragMatch.groupValues[2].toFloatOrNull() ?: 0f
                    if (tot > 0f) rawPct = (cur * 100f / tot).coerceIn(0f, 100f)
                }
                streamSize = sizeMatch?.let { toBytes(it.groupValues[1], it.groupValues[2]) } ?: 0L
                speedBytes = speedMatch?.let { toBytes(it.groupValues[1], it.groupValues[2]) } ?: 0L
                if (streamSize > 0L && rawPct >= 0f) {
                    streamDone = (streamSize * rawPct / 100.0).toLong()
                }
            }

            // Skip non-progress log lines so they never reset the bar to 0%
            if (rawPct < 0f) return@execute

            // Secondary stream detection if yt-dlp restarted 0% after a stream finished
            if (expectsDualStream && streamIndex == 0 && lastRawPct >= 90f && rawPct < 15f) {
                streamIndex = 1
                accumulatedCompletedBytes += currentStreamTotal
                currentStreamTotal = 0L
            }
            lastRawPct = rawPct

            if (streamSize > 0L) {
                currentStreamTotal = maxOf(currentStreamTotal, streamSize)
            }
            val effectiveStreamTotal = if (currentStreamTotal > 0L) currentStreamTotal else streamSize
            val effectiveStreamDone = if (streamDone > 0L) streamDone else (effectiveStreamTotal * rawPct / 100.0).toLong()

            val mappedPct = when {
                expectsDualStream -> {
                    if (streamIndex == 0) (rawPct * 0.84f)
                    else (84f + rawPct * 0.12f)
                }
                isAudioExtract -> rawPct * 0.88f
                else -> rawPct * 0.96f
            }.coerceIn(0f, 96.5f)

            highestMappedPct = maxOf(highestMappedPct, mappedPct)

            if (speedBytes > 0L) {
                smoothSpeed = if (smoothSpeed == 0L) speedBytes else (speedBytes * 35 + smoothSpeed * 65) / 100
            }

            val totalBytesNow = maxOf(lastTotalEmitted, accumulatedCompletedBytes + effectiveStreamTotal)
            val doneBytesNow = maxOf(lastDoneEmitted, accumulatedCompletedBytes + effectiveStreamDone)
            lastTotalEmitted = totalBytesNow
            lastDoneEmitted = if (totalBytesNow > 0L) doneBytesNow.coerceAtMost(totalBytesNow) else doneBytesNow

            val computedEta = when {
                etaInSeconds > 0L -> etaInSeconds.toLong()
                smoothSpeed > 0L && totalBytesNow > lastDoneEmitted -> (totalBytesNow - lastDoneEmitted) / smoothSpeed
                else -> 0L
            }

            onProgress(
                DownloadProgress(
                    progressPercent = highestMappedPct,
                    bytesDownloaded = lastDoneEmitted,
                    totalBytes = lastTotalEmitted,
                    speedBps = smoothSpeed,
                    etaSeconds = computedEta
                )
            )
        }

        val files = request.outputDir.listFiles { file ->
            file.isFile &&
                !file.name.endsWith(".part") &&
                !file.name.endsWith(".ytdl") &&
                !file.name.endsWith(".temp") &&
                !file.name.endsWith(".aria2") &&
                !intermediateFileRegex.containsMatchIn(file.name)
        }
        val downloaded = files?.maxByOrNull { it.lastModified() }
            ?: throw IllegalStateException("Download finished but the output file was not found")

        if (isGifConvert && !downloaded.name.endsWith(".gif", ignoreCase = true)) {
            onProgress(
                DownloadProgress(
                    progressPercent = 96.5f,
                    bytesDownloaded = maxOf(lastDoneEmitted, downloaded.length()),
                    totalBytes = maxOf(lastTotalEmitted, downloaded.length()),
                    speedBps = 0L,
                    etaSeconds = 0L
                )
            )
            val gifFile = File(request.outputDir, downloaded.name.substringBeforeLast('.') + ".gif")
            val converted = GifConverter.convertMp4ToGif(context, downloaded, gifFile)
            downloaded.delete()
            return converted
        }

        return downloaded
    }

    // ---------------------------------------------------------------- control

    override suspend fun pause(id: String): Boolean = withContext(Dispatchers.IO) {
        if (!activeProcesses.containsKey(id)) return@withContext false
        pausedIds.add(id)
        directConnections[id]?.let {
            try {
                it.disconnect()
            } catch (e: Exception) {
            }
        }
        try {
            // Stops the process but leaves the partial file so it can resume
            YoutubeDL.getInstance().destroyProcessById(id)
        } catch (e: Exception) {
        }
        true
    }

    override suspend fun resume(id: String): Boolean {
        // Resume = start again; partial files are continued
        return true
    }

    override suspend fun cancel(id: String): Boolean = withContext(Dispatchers.IO) {
        pause(id)
    }

    private fun extractDomain(url: String): String {
        return try {
            val uri = URI(url)
            val host = uri.host ?: return "Web"
            if (host.startsWith("www.")) host.substring(4) else host
        } catch (e: Exception) {
            "Web"
        }
    }

    private fun parseErrorMessage(e: Throwable): String {
        val msg = e.message ?: return "Download failed. Please check the link."
        return when {
            msg.contains("Unable to download webpage", ignoreCase = true) ||
                msg.contains("Temporary failure in name resolution", ignoreCase = true) ||
                msg.contains("timed out", ignoreCase = true) ||
                msg.contains("Network is unreachable", ignoreCase = true) ->
                "Network problem. Check your connection and try again."
            msg.contains("Unable to extract", ignoreCase = true) ||
                msg.contains("ExtractorError", ignoreCase = true) ->
                "This site changed how it serves videos. SIPHON tried updating its engine. Try the link again in a few minutes."
            msg.contains("No video could be found", ignoreCase = true) ->
                "No video was found here, and no downloadable images either. Try opening the page in the Browser tab."
            msg.contains("Sign in to confirm", ignoreCase = true) ||
                msg.contains("not a bot", ignoreCase = true) ->
                "This site wants a login or a bot check."
            msg.contains("HTTP Error 404", ignoreCase = true) ||
                msg.contains("404 Not Found", ignoreCase = true) ->
                "Link expired or the content was removed (404)."
            msg.contains("HTTP Error 403", ignoreCase = true) ->
                "Access denied (403). The link may have expired."
            msg.contains("No space left on device", ignoreCase = true) ->
                "Not enough free storage space."
            msg.contains("Unsupported URL", ignoreCase = true) ->
                "This site isn't supported yet. Try updating the engine in Settings."
            else -> msg
        }
    }
}