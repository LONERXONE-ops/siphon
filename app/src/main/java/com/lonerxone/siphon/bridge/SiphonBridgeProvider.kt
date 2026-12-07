package com.lonerxone.siphon.bridge

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import com.lonerxone.siphon.SiphonApp
import com.lonerxone.siphon.data.db.dao.DownloadDao
import com.lonerxone.siphon.data.engine.model.MediaFormat
import com.lonerxone.siphon.data.engine.model.MediaMetadata
import com.lonerxone.siphon.data.logging.AppLogger
import com.lonerxone.siphon.data.network.NetworkMonitor
import com.lonerxone.siphon.data.repository.DownloadRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

/**
 * Exported IPC bridge allowing companion apps (such as HALO) to inspect links using
 * SIPHON's real download engines and enqueue downloads directly into SIPHON without
 * leaving the current app.
 */
class SiphonBridgeProvider : ContentProvider() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface BridgeEntryPoint {
        fun downloadRepository(): DownloadRepository
        fun downloadDao(): DownloadDao
        fun networkMonitor(): NetworkMonitor
    }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context?.applicationContext ?: return errorBundle("SIPHON context unavailable")
        val entry = try {
            EntryPointAccessors.fromApplication(ctx, BridgeEntryPoint::class.java)
        } catch (e: Exception) {
            return errorBundle("SIPHON is starting up. Try again in a moment.")
        }

        val repo = entry.downloadRepository()
        val dao = entry.downloadDao()
        val net = entry.networkMonitor()

        return when (method) {
            METHOD_PING -> Bundle().apply {
                val state = net.getCurrentState()
                val activeCount = runBlocking { dao.getActiveDownloadCount() }
                putBoolean(KEY_OK, true)
                putBoolean(KEY_IS_WIFI, state.isWifi)
                putString(KEY_SSID, state.ssid)
                putInt(KEY_ACTIVE_COUNT, activeCount)
            }

            METHOD_ACTIVE_DOWNLOADS -> runBlocking {
                val active = dao.getActiveDownloads().first()
                val arr = JSONArray()
                active.forEach { d ->
                    arr.put(
                        JSONObject().apply {
                            put("id", d.id)
                            put("title", d.title)
                            put("site", d.site)
                            put("progress", d.progress.toDouble())
                            put("speedBps", d.speedBps)
                            put("etaSeconds", d.etaSeconds)
                            put("status", d.status.name)
                            put("formatLabel", d.formatLabel.orEmpty())
                        }
                    )
                }
                Bundle().apply {
                    putBoolean(KEY_OK, true)
                    putInt(KEY_ACTIVE_COUNT, active.size)
                    putString(KEY_ACTIVE_JSON, arr.toString())
                }
            }

            METHOD_INSPECT -> {
                val url = arg?.trim().orEmpty()
                if (url.isBlank()) return errorBundle("Please enter a valid link")

                runBlocking {
                    SiphonApp.awaitEnginesReady()
                    val result = repo.fetchMetadata(url)
                    result.fold(
                        onSuccess = { meta ->
                            val formatsArr = JSONArray()
                            meta.formats.forEach { f ->
                                val lowerExt = f.ext.lowercase()
                                val lowerLabel = f.label.lowercase()
                                val isGif = lowerExt == "gif" || f.formatId.startsWith("gif:") || lowerLabel.contains("gif")
                                val mediaKind = when {
                                    isGif -> "GIF"
                                    f.isAudioOnly || lowerExt in setOf("mp3", "m4a", "aac", "opus", "ogg", "flac", "wav") -> "AUDIO"
                                    lowerExt in setOf("jpg", "jpeg", "png", "webp", "avif", "heic") || f.formatId.startsWith("img:") -> "IMAGE"
                                    lowerExt in setOf("mp4", "mkv", "webm", "mov", "m4v", "ts") || f.formatId.startsWith("vid:") -> "VIDEO"
                                    else -> "FILE"
                                }
                                formatsArr.put(
                                    JSONObject().apply {
                                        put("formatId", f.formatId)
                                        put("label", f.label)
                                        put("ext", f.ext)
                                        put("sizeBytes", f.fileSizeApprox)
                                        put("formattedSize", f.formattedSize)
                                        put("isAudioOnly", f.isAudioOnly)
                                        put("isGif", isGif)
                                        put("mediaKind", mediaKind)
                                    }
                                )
                            }
                            val netState = net.getCurrentState()
                            val activeCount = dao.getActiveDownloadCount()
                            Bundle().apply {
                                putBoolean(KEY_OK, true)
                                putString(KEY_URL, meta.url)
                                putString(KEY_TITLE, meta.title)
                                putString(KEY_SITE, meta.site)
                                putString(KEY_THUMBNAIL, meta.thumbnailUrl)
                                putLong(KEY_DURATION, meta.durationSeconds)
                                putString(KEY_FORMATTED_DURATION, meta.formattedDuration)
                                putBoolean(KEY_IS_DIRECT, meta.isDirectFile)
                                putBoolean(KEY_IS_WIFI, netState.isWifi)
                                putInt(KEY_ACTIVE_COUNT, activeCount)
                                putString(KEY_FORMATS_JSON, formatsArr.toString())
                            }
                        },
                        onFailure = { err ->
                            AppLogger.log("BRIDGE", "Inspect failed for $url: ${err.message}")
                            errorBundle(err.message ?: "Could not inspect this link")
                        }
                    )
                }
            }

            METHOD_ENQUEUE -> {
                val url = arg?.trim().orEmpty()
                val ex = extras ?: Bundle()
                if (url.isBlank()) return errorBundle("Missing link")

                val title = ex.getString(KEY_TITLE).orEmpty().ifBlank { "Download" }
                val site = ex.getString(KEY_SITE).orEmpty().ifBlank { "Web" }
                val thumb = ex.getString(KEY_THUMBNAIL)
                val formatId = ex.getString(KEY_FORMAT_ID)
                val formatLabel = ex.getString(KEY_FORMAT_LABEL)
                val ext = ex.getString(KEY_EXT).orEmpty().ifBlank { "mp4" }
                val sizeBytes = ex.getLong(KEY_SIZE_BYTES, 0L)
                val isDirect = ex.getBoolean(KEY_IS_DIRECT, false)
                val isAudioOnly = ex.getBoolean(KEY_IS_AUDIO_ONLY, false)
                val mode = ex.getString(KEY_MODE) ?: MODE_WIFI_ONLY

                val format = MediaFormat(
                    formatId = formatId ?: "best",
                    label = formatLabel ?: "Best quality",
                    ext = ext,
                    fileSizeApprox = sizeBytes,
                    isAudioOnly = isAudioOnly
                )
                val meta = MediaMetadata(
                    url = url,
                    title = title,
                    thumbnailUrl = thumb,
                    durationSeconds = ex.getLong(KEY_DURATION, 0L),
                    site = site,
                    formats = listOf(format),
                    isDirectFile = isDirect
                )

                runBlocking {
                    SiphonApp.awaitEnginesReady()
                    val result = if (mode == MODE_MOBILE_DATA_NOW) {
                        repo.downloadNow(
                            url = url,
                            metadata = meta,
                            formatId = formatId,
                            formatLabel = formatLabel,
                            mobileDataApproved = true
                        )
                    } else {
                        repo.downloadLater(
                            url = url,
                            metadata = meta,
                            formatId = formatId,
                            formatLabel = formatLabel,
                            ruleId = null
                        )
                    }

                    result.fold(
                        onSuccess = { item ->
                            AppLogger.log("BRIDGE", "Enqueued ${item.title} ($mode) -> ${item.status}")
                            Bundle().apply {
                                putBoolean(KEY_OK, true)
                                putString(KEY_TITLE, item.title)
                                putString(KEY_STATUS, item.status.name)
                                putString(
                                    KEY_MESSAGE,
                                    if (mode == MODE_MOBILE_DATA_NOW) {
                                        "Downloading in SIPHON"
                                    } else if (net.getCurrentState().isUsableForDownload) {
                                        "Starting over WiFi in SIPHON"
                                    } else {
                                        "Parked in SIPHON waitlist for WiFi"
                                    }
                                )
                            }
                        },
                        onFailure = { err ->
                            AppLogger.log("BRIDGE", "Enqueue failed for $url: ${err.message}")
                            errorBundle(err.message ?: "Could not start download in SIPHON")
                        }
                    )
                }
            }

            else -> errorBundle("Unknown bridge method: $method")
        }
    }

    private fun errorBundle(message: String): Bundle = Bundle().apply {
        putBoolean(KEY_OK, false)
        putString(KEY_ERROR, message)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "com.lonerxone.siphon.bridge"
        const val METHOD_PING = "ping"
        const val METHOD_INSPECT = "inspect"
        const val METHOD_ENQUEUE = "enqueue"
        const val METHOD_ACTIVE_DOWNLOADS = "active_downloads"
        const val KEY_ACTIVE_COUNT = "activeCount"
        const val KEY_ACTIVE_JSON = "activeJson"

        const val MODE_WIFI_ONLY = "WIFI_ONLY"
        const val MODE_MOBILE_DATA_NOW = "MOBILE_DATA_NOW"

        const val KEY_OK = "ok"
        const val KEY_ERROR = "error"
        const val KEY_URL = "url"
        const val KEY_TITLE = "title"
        const val KEY_SITE = "site"
        const val KEY_THUMBNAIL = "thumbnailUrl"
        const val KEY_DURATION = "durationSeconds"
        const val KEY_FORMATTED_DURATION = "formattedDuration"
        const val KEY_IS_DIRECT = "isDirectFile"
        const val KEY_IS_WIFI = "isWifi"
        const val KEY_SSID = "ssid"
        const val KEY_FORMATS_JSON = "formatsJson"
        const val KEY_FORMAT_ID = "formatId"
        const val KEY_FORMAT_LABEL = "formatLabel"
        const val KEY_EXT = "ext"
        const val KEY_SIZE_BYTES = "sizeBytes"
        const val KEY_IS_AUDIO_ONLY = "isAudioOnly"
        const val KEY_MODE = "mode"
        const val KEY_STATUS = "status"
        const val KEY_MESSAGE = "message"
    }
}
