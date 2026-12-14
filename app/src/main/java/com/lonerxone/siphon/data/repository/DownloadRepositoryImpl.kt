package com.lonerxone.siphon.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.lonerxone.siphon.data.datastore.UserPreferencesRepository
import com.lonerxone.siphon.data.db.dao.DownloadDao
import com.lonerxone.siphon.data.db.entity.DownloadItem
import com.lonerxone.siphon.data.db.entity.DownloadStatus
import com.lonerxone.siphon.data.db.entity.EngineType
import com.lonerxone.siphon.data.engine.DownloadEngineRouter
import com.lonerxone.siphon.data.engine.PageMediaFinder
import com.lonerxone.siphon.data.engine.model.MediaMetadata
import com.lonerxone.siphon.data.logging.AppLogger
import com.lonerxone.siphon.data.network.NetworkMonitor
import com.lonerxone.siphon.data.storage.StorageManager
import com.lonerxone.siphon.data.storage.StorageStatus
import com.lonerxone.siphon.service.DownloadService
import com.lonerxone.siphon.ui.components.evictThumbnail
import com.lonerxone.siphon.ui.components.pruneOrphanThumbnails
import com.yausername.youtubedl_android.YoutubeDL
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DownloadRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloadDao: DownloadDao,
    private val engineRouter: DownloadEngineRouter,
    private val storageManager: StorageManager,
    private val preferencesRepository: UserPreferencesRepository,
    private val networkMonitor: NetworkMonitor,
    private val scheduler: WaitlistScheduler,
    private val pageMediaFinder: PageMediaFinder
) : DownloadRepository {

    override val allDownloads: Flow<List<DownloadItem>> = downloadDao.getAllDownloads()
    override val activeDownloads: Flow<List<DownloadItem>> = downloadDao.getActiveDownloads()
    override val waitlistDownloads: Flow<List<DownloadItem>> = downloadDao.getWaitlistDownloads()
    override val recentCompleted: Flow<List<DownloadItem>> = downloadDao.getRecentCompleted()
    override val allCompleted: Flow<List<DownloadItem>> = downloadDao.getAllCompleted()

    private val pruneMutex = Mutex()
    @Volatile
    private var lastPruneAtMs: Long = 0L

    init {
        // Wire scheduler dispatch callback to start service
        scheduler.onDispatchItem = { item ->
            startDownloadService(item.id)
        }
        scheduler.onPauseItemForNoWifi = { id ->
            val engine = engineRouter.selectEngine("")
            CoroutineScope(Dispatchers.IO).launch {
                val pausedItem = downloadDao.getById(id)
                if (pausedItem != null && !pausedItem.mobileDataApproved) {
                    engineRouter.selectEngine(pausedItem.url).pause(id)
                }
            }
        }
    }

    override suspend fun fetchMetadata(url: String): Result<MediaMetadata> {
        val cleanUrl = extractUrlOrRaw(url)

        // X / Twitter status posts: inspect via PageMediaFinder first so GIFs (animated_gif) and
        // multi-media tweets (GIF + images + videos) are returned with exact types in ~0.3s.
        // If it's a single normal video, let yt-dlp provide resolution options (with PageMediaFinder as backup).
        // If PageMediaFinder fails (e.g. login-gated/age-restricted), try yt-dlp with local browser cookies.
        if (com.lonerxone.siphon.data.engine.MediaDetector.isXStatusUrl(cleanUrl)) {
            val xFast = pageMediaFinder.find(cleanUrl)
            val meta = xFast.getOrNull()
            if (meta != null) {
                val isSingleNormalVideo = meta.formats.size == 1 &&
                    meta.formats[0].kind == com.lonerxone.siphon.data.engine.model.MediaKind.VIDEO &&
                    !meta.formats[0].isMp4Gif
                if (!isSingleNormalVideo) return xFast
                val ytdlp = engineRouter.selectEngine(cleanUrl).fetchMetadata(cleanUrl)
                return if (ytdlp.isSuccess) ytdlp else xFast
            }
            val ytdlp = engineRouter.selectEngine(cleanUrl).fetchMetadata(cleanUrl)
            return if (ytdlp.isSuccess) ytdlp else xFast
        }

        // Fast-path GIF / image / gallery sites (Tenor, Giphy, Imgur, Pinterest, .gifv) directly via PageMediaFinder (~0.3s)
        if (pageMediaFinder.shouldPreferPageFinder(cleanUrl)) {
            val fast = pageMediaFinder.find(cleanUrl)
            if (fast.isSuccess) return fast
        }

        val engine = engineRouter.selectEngine(cleanUrl)
        val primary = engine.fetchMetadata(cleanUrl)
        if (primary.isSuccess) return primary

        // The engine could not read the link: scan the page (Reddit JSON, HTML/OG/GIFs)
        val fallback = pageMediaFinder.find(cleanUrl)
        return if (fallback.isSuccess) fallback else primary
    }

    private fun extractUrlOrRaw(raw: String): String {
        val trimmed = raw.trim()
        val match = Regex("""https?://\S+""").find(trimmed)
        return match?.value?.trimEnd(')', ']', '.', ',', '"', '\'') ?: trimmed
    }

    override suspend fun downloadNow(
        url: String,
        metadata: MediaMetadata,
        formatId: String?,
        formatLabel: String?,
        mobileDataApproved: Boolean
    ): Result<DownloadItem> = withContext(Dispatchers.IO) {
        val netState = networkMonitor.getCurrentState()
        val prefs = preferencesRepository.userPreferencesFlow.first()

        val format = metadata.formats.find { it.formatId == formatId }
            ?: metadata.formats.firstOrNull()
        val estimatedSize = format?.fileSizeApprox ?: 0L

        // Storage pre-flight check: 2x free space required
        val storageCheck = storageManager.checkStorageStatus(estimatedSize)
        if (storageCheck is StorageStatus.InsufficientSpace) {
            val reqMb = storageCheck.requiredBytes / (1024 * 1024)
            val freeMb = storageCheck.freeBytes / (1024 * 1024)
            return@withContext Result.failure(
                IllegalStateException("Not enough free storage. Needs about ${reqMb}MB but only ${freeMb}MB is available.")
            )
        }

        val engineType = engineRouter.determineEngineType(url)
        val maxPos = downloadDao.getMaxPosition() ?: 0

        val item = DownloadItem(
            id = UUID.randomUUID().toString(),
            url = url,
            title = metadata.title,
            thumbnailUrl = metadata.thumbnailUrl,
            site = metadata.site,
            engine = engineType,
            formatId = formatId,
            formatLabel = formatLabel ?: format?.label,
            status = DownloadStatus.QUEUED,
            pausedByUser = false,
            totalBytes = estimatedSize,
            mobileDataApproved = mobileDataApproved,
            position = maxPos + 1
        )

        downloadDao.insert(item)

        // Remember last used format
        formatId?.let { preferencesRepository.setLastUsedFormat(it) }

        // Start Foreground Service
        startDownloadService(item.id)

        Result.success(item)
    }

    override suspend fun downloadLater(
        url: String,
        metadata: MediaMetadata,
        formatId: String?,
        formatLabel: String?,
        ruleId: String?
    ): Result<DownloadItem> = withContext(Dispatchers.IO) {
        val prefs = preferencesRepository.userPreferencesFlow.first()
        val effectiveRuleId = ruleId ?: prefs.defaultWaitlistRuleId
        val engineType = engineRouter.determineEngineType(url)
        val maxPos = downloadDao.getMaxPosition() ?: 0
        val format = metadata.formats.find { it.formatId == formatId }
            ?: metadata.formats.firstOrNull()

        val item = DownloadItem(
            id = UUID.randomUUID().toString(),
            url = url,
            title = metadata.title,
            thumbnailUrl = metadata.thumbnailUrl,
            site = metadata.site,
            engine = engineType,
            formatId = formatId,
            formatLabel = formatLabel ?: format?.label,
            status = DownloadStatus.WAITING,
            pausedByUser = false,
            totalBytes = format?.fileSizeApprox ?: 0L,
            ruleId = effectiveRuleId,
            position = maxPos + 1
        )

        downloadDao.insert(item)
        formatId?.let { preferencesRepository.setLastUsedFormat(it) }

        // Trigger scheduler evaluation: if conditions are met, it will start immediately
        val currentNet = networkMonitor.getCurrentState()
        scheduler.evaluateQueue(currentNet)

        Result.success(item)
    }

    override suspend fun addBatchLinks(urls: List<String>, ruleId: String?): Int = withContext(Dispatchers.IO) {
        var added = 0
        val prefs = preferencesRepository.userPreferencesFlow.first()
        val effectiveRuleId = ruleId ?: prefs.defaultWaitlistRuleId
        val maxPos = downloadDao.getMaxPosition() ?: 0

        for ((index, rawUrl) in urls.withIndex()) {
            val trimmed = rawUrl.trim()
            if (trimmed.isBlank()) continue
            val engineType = engineRouter.determineEngineType(trimmed)
            val domain = try {
                val host = java.net.URI(trimmed).host ?: "Web"
                if (host.startsWith("www.")) host.substring(4) else host
            } catch (_: Exception) {
                "Web"
            }
            val cleanTitle = try {
                val uri = java.net.URI(trimmed)
                val seg = uri.path?.substringAfterLast('/')?.takeIf { it.isNotBlank() && it.length > 2 }
                if (seg != null) "$domain • ${seg.take(50)}" else trimmed.removePrefix("https://").removePrefix("http://").take(60)
            } catch (_: Exception) {
                trimmed.take(60)
            }
            val item = DownloadItem(
                id = UUID.randomUUID().toString(),
                url = trimmed,
                title = cleanTitle,
                site = domain,
                engine = engineType,
                status = DownloadStatus.WAITING,
                pausedByUser = false,
                ruleId = effectiveRuleId,
                position = maxPos + index + 1
            )
            downloadDao.insert(item)
            added++
        }

        scheduler.evaluateQueue(networkMonitor.getCurrentState())
        added
    }

    override suspend fun pauseDownload(id: String) = withContext(Dispatchers.IO) {
        // CRITICAL INVARIANT: Manual pause marks pausedByUser = true
        downloadDao.updateStatus(id, DownloadStatus.PAUSED_BY_USER, pausedByUser = true)
        val engine = engineRouter.selectEngine("")
        (downloadDao.getById(id)?.let { engineRouter.selectEngine(it.url) } ?: engine).pause(id); Unit
    }

    override suspend fun resumeDownload(id: String) = withContext(Dispatchers.IO) {
        // User explicitly taps Resume: resets pausedByUser = false
        val item = downloadDao.getById(id) ?: return@withContext
        val netState = networkMonitor.getCurrentState()

        if (netState.isUsableForDownload || item.mobileDataApproved) {
            downloadDao.updateStatus(id, DownloadStatus.QUEUED, pausedByUser = false)
            startDownloadService(id)
        } else {
            downloadDao.updateStatus(id, DownloadStatus.WAITING, pausedByUser = false)
            scheduler.evaluateQueue(netState)
        }
    }

    override suspend fun startNowFromWaitlist(id: String, allowMobileData: Boolean) = withContext(Dispatchers.IO) {
        val item = downloadDao.getById(id) ?: return@withContext
        if (allowMobileData && !item.mobileDataApproved) {
            downloadDao.updateMobileDataApproved(id, true)
        }
        downloadDao.updateStatus(id, DownloadStatus.QUEUED, pausedByUser = false)
        startDownloadService(id)
    }

    override suspend fun updateItemRule(id: String, ruleId: String?) = withContext(Dispatchers.IO) {
        downloadDao.updateRuleId(id, ruleId)
        scheduler.evaluateQueue(networkMonitor.getCurrentState())
    }

    override suspend fun reorderWaitlist(orderedIds: List<String>) = withContext(Dispatchers.IO) {
        orderedIds.forEachIndexed { idx, id ->
            downloadDao.updatePosition(id, idx + 1)
        }
    }

    override suspend fun cancelDownload(id: String) = withContext(Dispatchers.IO) {
        val item = downloadDao.getById(id)
        if (item != null) {
            val engine = engineRouter.selectEngine(item.url)
            engine.cancel(id)
            // Clean up staging files if any
            item.stagingPath?.let { path ->
                val file = File(path)
                if (file.exists()) file.delete()
            }
            downloadDao.deleteById(id)
        }
    }

    override suspend fun pauseAll() = withContext(Dispatchers.IO) {
        val activeNow = downloadDao.getActiveDownloads().first()
        val pausedResult = downloadDao.pauseAll()
        activeNow.forEach { engineRouter.selectEngine(it.url).pause(it.id) }
        pausedResult
    }

    override suspend fun resumeAll() = withContext(Dispatchers.IO) {
        downloadDao.resumeAll()
        scheduler.evaluateQueue(networkMonitor.getCurrentState())
    }

    override suspend fun deleteDownload(id: String, deleteFile: Boolean) = withContext(Dispatchers.IO) {
        val item = downloadDao.getById(id)
        if (item != null) {
            if (deleteFile) {
                deleteFinalFile(item.finalUri)
            }
            if (deleteFile && item.stagingPath != null) {
                val f = File(item.stagingPath)
                if (f.exists()) f.delete()
            }
            evictThumbnail(context, item.finalUri, item.thumbnailUrl)
            downloadDao.deleteById(id)
        }
    }

    override suspend fun renameDownload(id: String, newTitle: String): Unit = withContext(Dispatchers.IO) {
        val cleaned = newTitle.trim()
        if (cleaned.isBlank()) return@withContext
        val item = downloadDao.getById(id) ?: return@withContext
        downloadDao.updateTitle(id, cleaned)
        // Best-effort rename on the underlying SAF document when supported
        item.finalUri?.let { uriStr ->
            try {
                val uri = Uri.parse(uriStr)
                if (DocumentsContract.isDocumentUri(context, uri)) {
                    DocumentsContract.renameDocument(context.contentResolver, uri, cleaned)
                }
            } catch (_: Exception) {
            }
        }
        Unit
    }

    override suspend fun findExistingByUrl(url: String): DownloadItem? = withContext(Dispatchers.IO) {
        val existing = downloadDao.findByUrl(url.trim()) ?: return@withContext null
        if (existing.status == DownloadStatus.COMPLETED && !isUriAvailable(existing.finalUri)) {
            evictThumbnail(context, existing.finalUri, existing.thumbnailUrl)
            downloadDao.deleteById(existing.id)
            return@withContext null
        }
        existing
    }

    override suspend fun retryAllFailed() = withContext(Dispatchers.IO) {
        val failed = downloadDao.getFailedDownloads()
        val netState = networkMonitor.getCurrentState()
        for (item in failed) {
            if (netState.isUsableForDownload || item.mobileDataApproved) {
                downloadDao.updateStatus(item.id, DownloadStatus.QUEUED, pausedByUser = false, errorMessage = null)
                startDownloadService(item.id)
            } else {
                downloadDao.updateStatus(item.id, DownloadStatus.WAITING, pausedByUser = false, errorMessage = null)
            }
        }
        scheduler.evaluateQueue(netState)
    }

    override suspend fun updateEngine(): Result<String> = withContext(Dispatchers.IO) {
        try {
            // Uses youtubedl-android built-in yt-dlp binary update
            val status = YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.NIGHTLY)
            Result.success("yt-dlp engine updated successfully: $status")
        } catch (e: Exception) {
            Result.failure(Exception("Failed to update yt-dlp: ${e.message}", e))
        }
    }

    override suspend fun normalizeStuckDownloads() = withContext(Dispatchers.IO) {
        downloadDao.normalizeStuckDownloads()
    }

    override suspend fun getDownloadById(id: String): DownloadItem? {
        return downloadDao.getById(id)
    }

    override suspend fun pruneMissingCompletedFiles(force: Boolean): Int = withContext(Dispatchers.IO) {
        pruneMutex.withLock {
            val now = System.currentTimeMillis()
            if (!force && now - lastPruneAtMs < 350L) return@withLock 0
            lastPruneAtMs = now

            val completed = downloadDao.getCompletedOnce()
            if (completed.isEmpty()) {
                pruneOrphanThumbnails(context, emptySet())
                return@withLock 0
            }

            val missingItems = mutableListOf<DownloadItem>()
            val survivingUris = HashSet<String>(completed.size)

            for (item in completed) {
                val uriStr = item.finalUri
                if (isUriAvailable(uriStr)) {
                    if (!uriStr.isNullOrBlank()) survivingUris.add(uriStr)
                } else {
                    missingItems.add(item)
                }
            }

            if (missingItems.isNotEmpty()) {
                missingItems.forEach { item ->
                    evictThumbnail(context, item.finalUri, item.thumbnailUrl)
                }
                // SQLite bind parameter limit safety: delete in chunks of 200
                missingItems.map { it.id }.chunked(200).forEach { chunk ->
                    downloadDao.deleteByIds(chunk)
                }
                AppLogger.log("GALLERY_SYNC", "Pruned ${missingItems.size} deleted item(s) and thumbnails")
            }

            pruneOrphanThumbnails(context, survivingUris)
            missingItems.size
        }
    }

    override suspend fun verifyFileExistsOrPrune(id: String): Boolean = withContext(Dispatchers.IO) {
        val item = downloadDao.getById(id) ?: return@withContext false
        if (item.status != DownloadStatus.COMPLETED) return@withContext true
        if (isUriAvailable(item.finalUri)) return@withContext true

        evictThumbnail(context, item.finalUri, item.thumbnailUrl)
        downloadDao.deleteById(id)
        AppLogger.log("GALLERY_SYNC", "Removed missing item on open: ${item.title}")
        false
    }

    private fun isUriAvailable(uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        val uri = try {
            Uri.parse(uriString)
        } catch (_: Exception) {
            return false
        }

        val isMediaStore = uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY
        val isSafDocument = uri.scheme == "content" && DocumentsContract.isDocumentUri(context, uri)

        // Never wipe removable SD card entries if the card is temporarily unmounted
        val isRemovableSdUri = isSafDocument &&
            uri.authority == "com.android.externalstorage.documents" &&
            !uriString.contains("primary", ignoreCase = true)
        if (isRemovableSdUri && !storageManager.isSdCardMounted()) {
            return true
        }

        if (isMediaStore) {
            val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.SIZE,
                    MediaStore.MediaColumns.IS_TRASHED
                )
            } else {
                arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.SIZE
                )
            }

            var rowFound = false
            var trashed = false
            var cursorSize = -1L

            try {
                context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        rowFound = true
                        val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                        if (sizeIdx >= 0) {
                            cursorSize = cursor.getLong(sizeIdx)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            val trashIdx = cursor.getColumnIndex(MediaStore.MediaColumns.IS_TRASHED)
                            if (trashIdx >= 0 && cursor.getInt(trashIdx) == 1) {
                                trashed = true
                            }
                        }
                    }
                }
            } catch (_: SecurityException) {
                return false
            } catch (_: IllegalArgumentException) {
                return false
            } catch (_: Exception) {
                // Fall through to descriptor verification
            }

            if (!rowFound || trashed) return false

            return try {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    val afdLen = afd.length
                    // If both MediaStore and descriptor agree the file is 0 bytes, it is empty/deleted
                    !(afdLen == 0L && cursorSize <= 0L)
                } ?: false
            } catch (_: FileNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            } catch (_: Exception) {
                cursorSize != 0L
            }
        }

        if (uri.scheme == "file") {
            val path = uri.path ?: return false
            val file = File(path)
            return file.exists() && file.length() > 0L
        }

        if (isSafDocument) {
            return try {
                val doc = DocumentFile.fromSingleUri(context, uri)
                if (doc != null && !doc.exists()) {
                    false
                } else {
                    context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
                }
            } catch (_: FileNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            } catch (_: Exception) {
                false
            }
        }

        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun deleteFinalFile(uriString: String?) {
        if (uriString.isNullOrBlank()) return
        try {
            val uri = Uri.parse(uriString)
            if (DocumentsContract.isDocumentUri(context, uri)) {
                DocumentsContract.deleteDocument(context.contentResolver, uri)
            } else {
                context.contentResolver.delete(uri, null, null)
                context.contentResolver.notifyChange(uri, null)
            }
        } catch (_: Exception) {
            // The file may already be gone, or Android refuses to delete a file we do not own
        }
    }

    private fun startDownloadService(downloadId: String) {
        val intent = Intent(context, DownloadService::class.java).apply {
            action = DownloadService.ACTION_START_DOWNLOAD
            putExtra(DownloadService.EXTRA_DOWNLOAD_ID, downloadId)
        }
        try {
            context.startForegroundService(intent)
        } catch (e: Exception) {
            // Android can block starting a download service from the background
            CoroutineScope(Dispatchers.IO).launch {
                downloadDao.updateStatus(
                    downloadId,
                    DownloadStatus.WAITING,
                    pausedByUser = false,
                    errorMessage = "Could not start in the background. Open SIPHON to continue."
                )
            }
        }
    }
}
