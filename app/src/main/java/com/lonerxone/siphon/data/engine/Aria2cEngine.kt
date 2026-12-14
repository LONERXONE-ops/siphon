package com.lonerxone.siphon.data.engine

import android.content.Context
import android.webkit.MimeTypeMap
import com.lonerxone.siphon.data.db.entity.EngineType
import com.lonerxone.siphon.data.engine.model.DownloadProgress
import com.lonerxone.siphon.data.engine.model.DownloadRequest
import com.lonerxone.siphon.data.engine.model.MediaFormat
import com.lonerxone.siphon.data.engine.model.MediaMetadata
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class Aria2cEngine @Inject constructor(
    @ApplicationContext private val context: Context
) : DownloadEngine {

    override val engineType: EngineType = EngineType.ARIA2C

    private val activeStreams = ConcurrentHashMap<String, Boolean>() // downloadId -> isCancelled/isPaused
    private val metadataCache = ConcurrentHashMap<String, Pair<Long, MediaMetadata>>()

    private val defaultUserAgent =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    private val imageExts = setOf("jpg", "jpeg", "png", "webp", "gif", "apng", "bmp", "avif", "heic", "heif", "jfif", "svg")
    private val videoExts = setOf("mp4", "m4v", "webm", "mkv", "mov", "avi", "flv", "3gp", "wmv")
    private val audioExts = setOf("mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "wma", "aiff")

    override suspend fun fetchMetadata(url: String): Result<MediaMetadata> = withContext(Dispatchers.IO) {
        val cached = metadataCache[url]
        if (cached != null && System.currentTimeMillis() - cached.first < 5L * 60 * 1000) {
            return@withContext Result.success(cached.second)
        }
        try {
            val probeResult = probeDirect(url)
            val contentLength = probeResult.contentLength
            val contentType = probeResult.contentType
            val disposition = probeResult.disposition
            val headerBytes = probeResult.headerBytes

            if (contentType.startsWith("text/html")) {
                throw IOException("This link is a web page, not a file")
            }

            val detected = MediaDetector.classifyUrl(
                url = url,
                contentType = contentType,
                headerBytes = headerBytes
            )
            val sniffed = headerBytes?.let { MediaDetector.sniffHeader(it) }

            val rawBase = baseNameFor(url, disposition)
            val filename = withExtension(rawBase, sniffed?.mimeType ?: contentType, sniffed?.ext)
            val ext = sniffed?.ext ?: detected?.ext ?: filename.substringAfterLast('.', "bin").lowercase()
            val kind = detected?.kind ?: sniffed?.kind ?: kindOf(contentType, ext)
            val isMp4Gif = detected?.isMp4Gif == true

            val formats = if (isMp4Gif) {
                val plan = MediaDetector.planGifConversion(480, 480, 20.0, 4.0)
                listOf(
                    MediaFormat(
                        formatId = "direct",
                        label = "Save as MP4 (Original)",
                        ext = "mp4",
                        fileSizeApprox = if (contentLength > 0L) contentLength else 0L,
                        kind = com.lonerxone.siphon.data.engine.model.MediaKind.GIF,
                        previewUrl = url,
                        sourceUrl = url,
                        isMp4Gif = true,
                        hasAudio = false
                    ),
                    MediaFormat(
                        formatId = "gif:convert",
                        label = "Save as GIF (.gif)",
                        ext = "gif",
                        fileSizeApprox = plan.estimatedBytes,
                        kind = com.lonerxone.siphon.data.engine.model.MediaKind.GIF,
                        previewUrl = url,
                        sourceUrl = url,
                        isMp4Gif = true,
                        hasAudio = false,
                        estimatedGifBytes = plan.estimatedBytes
                    )
                )
            } else {
                val label = when (kind) {
                    com.lonerxone.siphon.data.engine.model.MediaKind.GIF -> "GIF ($ext)"
                    com.lonerxone.siphon.data.engine.model.MediaKind.IMAGE -> "Image ($ext)"
                    com.lonerxone.siphon.data.engine.model.MediaKind.VIDEO -> "Video ($ext)"
                    com.lonerxone.siphon.data.engine.model.MediaKind.AUDIO -> "Audio ($ext)"
                    com.lonerxone.siphon.data.engine.model.MediaKind.FILE -> "File ($ext)"
                }
                listOf(
                    MediaFormat(
                        formatId = "direct",
                        label = label,
                        ext = ext,
                        fileSizeApprox = if (contentLength > 0L) contentLength else 0L,
                        isAudioOnly = kind == com.lonerxone.siphon.data.engine.model.MediaKind.AUDIO,
                        kind = kind,
                        previewUrl = if (kind == com.lonerxone.siphon.data.engine.model.MediaKind.IMAGE || kind == com.lonerxone.siphon.data.engine.model.MediaKind.GIF) url else null,
                        sourceUrl = url,
                        hasAudio = kind == com.lonerxone.siphon.data.engine.model.MediaKind.VIDEO || kind == com.lonerxone.siphon.data.engine.model.MediaKind.AUDIO
                    )
                )
            }

            val metadata = MediaMetadata(
                url = url,
                title = filename,
                thumbnailUrl = if (kind == com.lonerxone.siphon.data.engine.model.MediaKind.IMAGE || kind == com.lonerxone.siphon.data.engine.model.MediaKind.GIF) url else null,
                durationSeconds = 0L,
                site = extractDomain(url),
                formats = formats,
                isDirectFile = true,
                hasAudio = formats.any { it.hasAudio }
            )
            if (metadataCache.size > 100) metadataCache.clear()
            metadataCache[url] = Pair(System.currentTimeMillis(), metadata)
            Result.success(metadata)
        } catch (e: Exception) {
            Result.failure(Exception("Failed to inspect link: ${e.message}", e))
        }
    }

    private class DirectProbe(
        val contentLength: Long,
        val contentType: String,
        val disposition: String?,
        val headerBytes: ByteArray? = null
    )

    private fun buildProbeRequest(url: String, head: Boolean): Request {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", defaultUserAgent)
            .header("Accept", "*/*")
            .header("Accept-Encoding", "identity")
        RequestHeaderRegistry.get(url)?.forEach { (name, value) ->
            if (value.isNotBlank() &&
                !name.equals("Accept-Encoding", ignoreCase = true) &&
                !name.equals("Range", ignoreCase = true)
            ) {
                builder.header(name, value)
            }
        }
        if (head) {
            builder.head()
        } else {
            builder.header("Range", "bytes=0-63")
        }
        return builder.build()
    }

    /** Reuses HttpDownloader's HTTP/2 pooled client and sniffs the first 64 bytes when needed. */
    private fun probeDirect(url: String): DirectProbe {
        var headLen = -1L
        var headType = ""
        var headDisp: String? = null
        var headOk = false

        HttpDownloader.sharedClient.newCall(buildProbeRequest(url, head = true)).execute().use { resp ->
            if (resp.isSuccessful) {
                headOk = true
                headLen = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                headType = (resp.header("Content-Type") ?: "").substringBefore(";").trim().lowercase()
                headDisp = resp.header("Content-Disposition")
            }
        }

        // If HEAD already returned a clear non-octet-stream media MIME, we can still sniff magic bytes
        // when the MIME is generic/missing or the URL has no clear extension.
        val needsSniff = !headOk || headType.isBlank() || headType == "application/octet-stream" ||
            headType == "binary/octet-stream"
        if (!needsSniff) {
            return DirectProbe(headLen, headType, headDisp, null)
        }

        HttpDownloader.sharedClient.newCall(buildProbeRequest(url, head = false)).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 206) {
                if (headOk) return DirectProbe(headLen, headType, headDisp, null)
                throw IOException("Server returned HTTP ${resp.code}")
            }
            val rangeTotal = if (resp.code == 206) {
                (resp.header("Content-Range") ?: "").substringAfterLast('/').toLongOrNull() ?: -1L
            } else {
                -1L
            }
            val len = when {
                rangeTotal > 0L -> rangeTotal
                headLen > 0L -> headLen
                else -> resp.header("Content-Length")?.toLongOrNull() ?: resp.body?.contentLength() ?: -1L
            }
            val type = (resp.header("Content-Type") ?: "").substringBefore(";").trim().lowercase()
                .ifBlank { headType }
            val disp = resp.header("Content-Disposition") ?: headDisp
            val bytes = try {
                val src = resp.body?.source()
                if (src != null) {
                    src.request(64L)
                    val clone = src.buffer.clone()
                    val count = minOf(clone.size, 64L).toInt()
                    if (count > 0) clone.readByteArray(count.toLong()) else null
                } else null
            } catch (_: Exception) {
                null
            }
            return DirectProbe(len, type, disp, bytes)
        }
    }

    override suspend fun startDownload(
        request: DownloadRequest,
        onProgress: (DownloadProgress) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        activeStreams[request.id] = false

        try {
            if (!request.outputDir.exists()) {
                request.outputDir.mkdirs()
            }

            val base = request.customFileName ?: baseNameFor(request.url, null)
            val part = File(request.outputDir, "$base.part")

            val headers = LinkedHashMap<String, String>()
            headers["User-Agent"] = defaultUserAgent
            headers["Accept"] = "*/*"
            RequestHeaderRegistry.get(request.url)?.forEach { (name, value) ->
                if (value.isNotBlank()) headers[name] = value
            }

            val result = HttpDownloader.download(
                url = request.url,
                headers = headers,
                partFile = part,
                isCancelled = { activeStreams[request.id] == true },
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

            val sniffed = MediaDetector.sniffFile(part)
            val finalName = withExtension(
                baseNameFor(request.url, result.contentDisposition, request.customFileName),
                sniffed?.mimeType ?: result.contentType,
                sniffed?.ext
            )
            val finalFile = File(request.outputDir, finalName)
            if (finalFile.exists()) finalFile.delete()
            if (!part.renameTo(finalFile)) throw IOException("Could not finish the file")

            // If the user chose "Save as GIF" for an MP4-backed GIF (X / Tenor / Giphy), convert via bundled FFmpeg
            val outputFile = if (request.formatId == "gif:convert" && sniffed?.ext != "gif" && !finalFile.name.endsWith(".gif", true)) {
                onProgress(
                    DownloadProgress(
                        progressPercent = 96.5f,
                        bytesDownloaded = result.bytes,
                        totalBytes = result.bytes,
                        speedBps = 0L,
                        etaSeconds = 0L
                    )
                )
                val gifName = finalFile.name.substringBeforeLast('.') + ".gif"
                val gifFile = File(request.outputDir, gifName)
                val converted = GifConverter.convertMp4ToGif(context, finalFile, gifFile)
                finalFile.delete()
                converted
            } else {
                finalFile
            }

            val outBytes = outputFile.length().coerceAtLeast(result.bytes)
            onProgress(
                DownloadProgress(
                    progressPercent = 96f,
                    bytesDownloaded = outBytes,
                    totalBytes = outBytes,
                    speedBps = 0L,
                    etaSeconds = 0L
                )
            )

            Result.success(outputFile)
        } catch (e: DownloadPausedException) {
            Result.failure(Exception("Download paused by user"))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            activeStreams.remove(request.id)
        }
    }

    override suspend fun pause(id: String): Boolean {
        activeStreams[id] = true
        return true
    }

    override suspend fun resume(id: String): Boolean {
        activeStreams[id] = false
        return true
    }

    override suspend fun cancel(id: String): Boolean {
        activeStreams[id] = true
        return true
    }

    // ---------------------------------------------------------------- helpers

    private fun sanitize(name: String): String {
        return name.replace(Regex("""[\\/:*?"<>|\n\r]"""), "_").trim().take(120)
    }

    private fun baseNameFor(url: String, contentDisposition: String?, custom: String? = null): String {
        if (!custom.isNullOrBlank()) return custom
        if (!contentDisposition.isNullOrBlank()) {
            val matcher = Pattern.compile("filename\\*?=(?:UTF-8'')?\"?([^\";]+)\"?", Pattern.CASE_INSENSITIVE)
                .matcher(contentDisposition)
            if (matcher.find()) {
                val match = matcher.group(1)
                if (!match.isNullOrBlank()) {
                    val decoded = try {
                        URLDecoder.decode(match, "UTF-8")
                    } catch (e: Exception) {
                        match
                    }
                    return sanitize(decoded)
                }
            }
        }
        val path = try {
            URI(url).path ?: ""
        } catch (e: Exception) {
            ""
        }
        val last = path.substringAfterLast('/', "")
        val decoded = try {
            URLDecoder.decode(last, "UTF-8")
        } catch (e: Exception) {
            last
        }
        return if (decoded.isNotBlank()) sanitize(decoded) else "download"
    }

    private fun withExtension(name: String, contentType: String, sniffedExt: String? = null): String {
        if (!sniffedExt.isNullOrBlank()) {
            val base = name.substringBeforeLast('.', name)
            val currentExt = name.substringAfterLast('.', "").lowercase()
            return if (currentExt == sniffedExt) name else "$base.$sniffedExt"
        }
        val currentExt = name.substringAfterLast('.', "")
        val looksLikeExt = currentExt.length in 2..5 && currentExt.all { it.isLetterOrDigit() }
        if (looksLikeExt) return name
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(contentType)
        return if (!ext.isNullOrBlank()) "$name.$ext" else if (name.contains('.')) name else "$name.bin"
    }

    private fun kindOf(contentType: String, ext: String): com.lonerxone.siphon.data.engine.model.MediaKind {
        return when {
            contentType == "image/gif" || ext == "gif" || ext == "apng" -> com.lonerxone.siphon.data.engine.model.MediaKind.GIF
            contentType.startsWith("image/") || ext in imageExts -> com.lonerxone.siphon.data.engine.model.MediaKind.IMAGE
            contentType.startsWith("video/") || ext in videoExts -> com.lonerxone.siphon.data.engine.model.MediaKind.VIDEO
            contentType.startsWith("audio/") || ext in audioExts -> com.lonerxone.siphon.data.engine.model.MediaKind.AUDIO
            else -> com.lonerxone.siphon.data.engine.model.MediaKind.FILE
        }
    }

    private fun extractDomain(url: String): String {
        return try {
            val uri = URI(url)
            val host = uri.host ?: return "Direct File"
            if (host.startsWith("www.")) host.substring(4) else host
        } catch (e: Exception) {
            "Direct File"
        }
    }
}