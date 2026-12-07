package com.lonerxone.siphon.data.engine

import com.lonerxone.siphon.data.db.entity.EngineType
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DownloadEngineRouter @Inject constructor(
    private val ytDlpEngine: YtDlpEngine,
    private val aria2cEngine: Aria2cEngine
) {
    private val directExtensions = setOf(
        "zip", "rar", "7z", "tar", "gz", "xz", "bz2",
        "apk", "pdf", "iso", "exe", "msi", "bin",
        "dmg", "deb", "rpm", "epub", "cbz", "cbr", "torrent",
        "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "rtf", "odt",
        "jpg", "jpeg", "png", "webp", "gif", "apng", "bmp", "avif", "heic", "heif", "jfif", "svg", "tif", "tiff",
        "mp4", "m4v", "webm", "mkv", "mov", "avi", "flv", "3gp", "wmv",
        "mp3", "m4a", "aac", "ogg", "opus", "wav", "flac", "wma", "aiff"
    )

    private val directMediaHosts = listOf(
        "media.tenor.com", "media1.tenor.com", "c.tenor.com",
        "media.giphy.com", "media0.giphy.com", "media1.giphy.com",
        "media2.giphy.com", "media3.giphy.com", "media4.giphy.com", "i.giphy.com",
        "i.redd.it", "pbs.twimg.com", "video.twimg.com",
        "cdn.discordapp.com", "media.discordapp.net"
    )

    fun selectEngine(url: String): DownloadEngine {
        val type = determineEngineType(url)
        return when (type) {
            EngineType.ARIA2C -> aria2cEngine
            EngineType.YT_DLP -> ytDlpEngine
        }
    }

    fun determineEngineType(url: String): EngineType {
        if (RequestHeaderRegistry.isDirect(url)) return EngineType.ARIA2C
        try {
            val uri = URI(url)
            val path = (uri.path ?: "").lowercase()
            val ext = path.substringAfterLast('.', "")

            // .gifv is an HTML wrapper page (Imgur), NOT a direct binary file
            if (ext == "gifv") return EngineType.YT_DLP

            if (ext in directExtensions) {
                return EngineType.ARIA2C
            }

            // Image / GIF links that carry the type in the query, like ?format=gif or ?fm=webp
            val query = (uri.query ?: "").lowercase()
            if (Regex("""(^|&)(format|fm|f)=(jpg|jpeg|png|webp|gif|avif|mp4|webm|mp3)""").containsMatchIn(query)) {
                return EngineType.ARIA2C
            }

            val host = (uri.host ?: "").lowercase()
            if (host.endsWith("twimg.com") && (path.contains("/media/") || path.contains("/tweet_video/"))) {
                return EngineType.ARIA2C
            }
            if (directMediaHosts.any { host == it || host.endsWith(".$it") }) {
                if (host.contains("discord") && !path.contains("/attachments/")) {
                    return EngineType.YT_DLP
                }
                return EngineType.ARIA2C
            }
        } catch (_: Exception) {
            // fallback
        }
        return EngineType.YT_DLP
    }
}
