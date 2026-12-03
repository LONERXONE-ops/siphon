package com.lonerxone.siphon.data.update

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.lonerxone.siphon.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLongArray
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class UpToDate(val buildNumber: Int) : UpdateUiState
    data class Available(
        val buildNumber: Int,
        val sizeBytes: Long,
        val url: String,
        val metered: Boolean,
        val releaseNotes: String = ""
    ) : UpdateUiState
    data class Downloading(
        val percent: Int,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val speedBps: Long = 0L,
        val etaSeconds: Long = 0L
    ) : UpdateUiState
    data class ReadyToInstall(val path: String) : UpdateUiState
    data class NeedsPermission(val path: String) : UpdateUiState
    data class Error(val message: String) : UpdateUiState
}

@Singleton
class UpdateManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private val client: OkHttpClient by lazy {
        val dispatcher = Dispatcher().apply {
            maxRequests = 32
            maxRequestsPerHost = 12
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(12, 5, TimeUnit.MINUTES))
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private fun isMetered(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return cm?.isActiveNetworkMetered ?: true
    }

    /** Looks for a newer build. With [autoDownload], it also fetches it right away on Wi-Fi. */
    fun check(autoDownload: Boolean = false) {
        val current = _state.value
        if (current is UpdateUiState.Checking || current is UpdateUiState.Downloading) return
        if (current is UpdateUiState.ReadyToInstall) return

        scope.launch {
            _state.value = UpdateUiState.Checking
            try {
                val body = fetchReleaseJson()
                if (body == null) {
                    _state.value = UpdateUiState.Error("No update has been published yet.")
                    return@launch
                }

                val root = JSONObject(body)
                val notes = sanitizeNotes(root.optString("body", ""))
                val assets = root.getJSONArray("assets")
                val pattern = Regex("""siphon-(\d+)\.apk""")
                var found: UpdateUiState.Available? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val match = pattern.matchEntire(asset.optString("name")) ?: continue
                    found = UpdateUiState.Available(
                        buildNumber = match.groupValues[1].toInt(),
                        sizeBytes = asset.optLong("size"),
                        url = asset.getString("browser_download_url"),
                        metered = isMetered(),
                        releaseNotes = notes
                    )
                    break
                }

                val release = found
                if (release == null) {
                    _state.value = UpdateUiState.Error("The latest release has no APK attached.")
                } else if (release.buildNumber > BuildConfig.VERSION_CODE) {
                    val cached = cachedApkFor(release.buildNumber)
                    if (isValidApk(cached)) {
                        _state.value = UpdateUiState.ReadyToInstall(cached.absolutePath)
                    } else {
                        _state.value = release
                        if (autoDownload && !release.metered) {
                            download()
                        }
                    }
                } else {
                    cleanOldUpdateApks(keepBuild = BuildConfig.VERSION_CODE)
                    _state.value = UpdateUiState.UpToDate(BuildConfig.VERSION_CODE)
                }
            } catch (e: Exception) {
                _state.value = UpdateUiState.Error(describe("Could not check for updates", e))
            }
        }
    }

    /** Called when MainActivity resumes so granting install permission smoothly advances to install. */
    fun onAppResumed() {
        val current = _state.value
        if (current is UpdateUiState.NeedsPermission && context.packageManager.canRequestPackageInstalls()) {
            _state.value = UpdateUiState.ReadyToInstall(current.path)
            install()
        }
    }

    private fun sanitizeNotes(raw: String): String {
        val cleaned = raw
            .replace("\r", "")
            .lines()
            .map { it.trim().trimStart('#', '*', '•', '-', '–', '—').trim() }
            .filter { it.isNotBlank() && !it.startsWith("Automated build", ignoreCase = true) }
            .take(3)
            .joinToString(" • ")
            .replace(Regex("""[—–-]"""), " ")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
        return cleaned.take(180)
    }

    private fun fetchReleaseJson(): String? {
        val req = Request.Builder()
            .url(RELEASE_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SIPHON-Updater/${BuildConfig.VERSION_CODE}")
            .build()
        client.newCall(req).execute().use { resp ->
            return when (resp.code) {
                200 -> resp.body?.string()
                404 -> null
                else -> throw IllegalStateException("GitHub returned HTTP ${resp.code}")
            }
        }
    }

    fun download() {
        val available = _state.value as? UpdateUiState.Available ?: return

        scope.launch {
            _state.value = UpdateUiState.Downloading(
                percent = 0,
                downloadedBytes = 0L,
                totalBytes = available.sizeBytes
            )
            try {
                val file = downloadApk(available)
                _state.value = UpdateUiState.ReadyToInstall(file.absolutePath)
            } catch (e: Exception) {
                _state.value = UpdateUiState.Error(describe("Download failed", e))
            }
        }
    }

    private fun describe(prefix: String, e: Exception): String {
        val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        return "$prefix: $detail"
    }

    private class Probe(val url: String, val total: Long, val rangeOk: Boolean)

    private fun probe(startUrl: String): Probe {
        val req = Request.Builder()
            .url(startUrl)
            .header("User-Agent", "SIPHON-Updater/${BuildConfig.VERSION_CODE}")
            .header("Accept-Encoding", "identity")
            .header("Range", "bytes=0-0")
            .build()

        client.newCall(req).execute().use { resp ->
            val finalUrl = resp.request.url.toString()
            if (resp.code == 206) {
                val range = resp.header("Content-Range") ?: ""
                val total = range.substringAfterLast('/').toLongOrNull() ?: -1L
                return Probe(finalUrl, total, total > 0L)
            }
            if (resp.isSuccessful) {
                val length = resp.header("Content-Length")?.toLongOrNull()
                    ?: resp.body?.contentLength()
                    ?: -1L
                val acceptRanges = resp.header("Accept-Ranges")?.lowercase() ?: ""
                return Probe(finalUrl, length, acceptRanges.contains("bytes") && length > 0L)
            }
            throw IOException("HTTP ${resp.code}")
        }
    }

    private fun cachedApkFor(buildNumber: Int): File {
        return File(File(context.cacheDir, "update"), "siphon-$buildNumber.apk")
    }

    private fun cleanOldUpdateApks(keepBuild: Int) {
        try {
            val dir = File(context.cacheDir, "update")
            if (!dir.exists()) return
            val keepName = "siphon-$keepBuild.apk"
            dir.listFiles()?.forEach { f ->
                if (f.name != keepName) f.deleteRecursively()
            }
        } catch (_: Exception) {
        }
    }

    private fun isValidApk(file: File): Boolean {
        if (!file.exists() || file.length() < 1_000_000L) return false
        val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0) ?: return false
        return info.packageName == context.packageName
    }

    private fun downloadApk(available: UpdateUiState.Available): File {
        val dir = File(context.cacheDir, "update")
        val target = File(dir, "siphon-${available.buildNumber}.apk")

        // Reuse an already-downloaded valid APK immediately
        if (isValidApk(target)) return target

        dir.deleteRecursively()
        dir.mkdirs()

        val probe = probe(available.url)
        val total = if (probe.total > 0L) probe.total else available.sizeBytes

        if (probe.rangeOk && total > 2_000_000L) {
            try {
                parallelDownload(probe.url, total, target)
            } catch (_: Exception) {
                // Clean fallback to single-stream download if CDN/proxy rejects parallel ranges
                target.delete()
                singleDownload(probe.url, total, target)
            }
        } else {
            singleDownload(probe.url, total, target)
        }

        if (!isValidApk(target)) {
            target.delete()
            throw IllegalStateException("The downloaded file is not a valid app package")
        }
        return target
    }

    private fun singleDownload(url: String, total: Long, target: File) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "SIPHON-Updater/${BuildConfig.VERSION_CODE}")
            .header("Accept-Encoding", "identity")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val stream = resp.body?.byteStream() ?: throw IOException("Empty response body")
            stream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    var done = 0L
                    var lastTick = System.currentTimeMillis()
                    var lastBytes = 0L
                    var smoothSpeed = 0L

                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        done += read

                        val now = System.currentTimeMillis()
                        if (now - lastTick >= 200L) {
                            val instant = ((done - lastBytes) * 1000L) / maxOf(1L, now - lastTick)
                            smoothSpeed = if (smoothSpeed == 0L) instant else (instant * 4 + smoothSpeed * 6) / 10
                            val percent = if (total > 0L) ((done * 100) / total).toInt().coerceIn(0, 100) else 0
                            val eta = if (smoothSpeed > 0L && total > done) (total - done) / smoothSpeed else 0L
                            _state.value = UpdateUiState.Downloading(percent, done, total, smoothSpeed, eta)
                            lastTick = now
                            lastBytes = done
                        }
                    }
                    output.flush()
                    _state.value = UpdateUiState.Downloading(100, done, maxOf(total, done), smoothSpeed, 0L)
                }
            }
        }
    }

    /** Six parallel HTTP/2 connections with 256 KB buffers and per-segment retries. */
    private fun parallelDownload(url: String, total: Long, target: File) {
        val parts = PARALLEL_PARTS
        val chunk = total / parts
        val starts = LongArray(parts) { it * chunk }
        val ends = LongArray(parts) { if (it == parts - 1) total - 1 else it * chunk + chunk - 1 }
        val done = AtomicLongArray(parts)
        val stop = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)

        RandomAccessFile(target, "rw").use { it.setLength(total) }

        val pool = Executors.newFixedThreadPool(parts)
        try {
            val futures = (0 until parts).map { i ->
                pool.submit(Callable {
                    try {
                        var retries = 0
                        val segLen = ends[i] - starts[i] + 1
                        while (done.get(i) < segLen) {
                            if (stop.get()) return@Callable
                            val before = done.get(i)
                            val from = starts[i] + before
                            try {
                                val req = Request.Builder()
                                    .url(url)
                                    .header("User-Agent", "SIPHON-Updater/${BuildConfig.VERSION_CODE}")
                                    .header("Accept-Encoding", "identity")
                                    .header("Range", "bytes=$from-${ends[i]}")
                                    .build()
                                client.newCall(req).execute().use { resp ->
                                    if (resp.code != 206) {
                                        throw IOException("Server refused range request (HTTP ${resp.code})")
                                    }
                                    val stream = resp.body?.byteStream() ?: throw IOException("Empty segment stream")
                                    RandomAccessFile(target, "rw").use { raf ->
                                        raf.seek(from)
                                        stream.use { input ->
                                            val buffer = ByteArray(BUFFER_BYTES)
                                            while (true) {
                                                if (stop.get()) return@Callable
                                                val read = input.read(buffer)
                                                if (read == -1) break
                                                raf.write(buffer, 0, read)
                                                done.addAndGet(i, read.toLong())
                                            }
                                        }
                                    }
                                }
                            } catch (e: IOException) {
                                retries++
                                if (retries > 3) throw e
                                Thread.sleep(350L * retries)
                            }
                            if (done.get(i) == before) {
                                retries++
                                if (retries > 3) throw IOException("Connection stalled while downloading update")
                                Thread.sleep(350L * retries)
                            } else {
                                retries = 0
                            }
                        }
                    } catch (t: Throwable) {
                        failure.compareAndSet(null, t)
                        stop.set(true)
                        throw t
                    }
                })
            }

            var lastTick = System.currentTimeMillis()
            var lastBytes = 0L
            var smoothSpeed = 0L

            while (futures.any { !it.isDone } && failure.get() == null) {
                Thread.sleep(200L)
                val now = System.currentTimeMillis()
                var soFar = 0L
                for (i in 0 until parts) soFar += done.get(i)
                val instant = ((soFar - lastBytes) * 1000L) / maxOf(1L, now - lastTick)
                smoothSpeed = if (smoothSpeed == 0L) instant else (instant * 4 + smoothSpeed * 6) / 10
                val percent = ((soFar * 100) / total).toInt().coerceIn(0, 100)
                val eta = if (smoothSpeed > 0L && total > soFar) (total - soFar) / smoothSpeed else 0L
                _state.value = UpdateUiState.Downloading(percent, soFar, total, smoothSpeed, eta)
                lastTick = now
                lastBytes = soFar
            }

            futures.forEach { f ->
                try {
                    f.get()
                } catch (_: ExecutionException) {
                }
            }
            failure.get()?.let { throw it }
        } finally {
            stop.set(true)
            pool.shutdownNow()
        }

        if (target.length() != total) throw IOException("File size mismatch after download")
        _state.value = UpdateUiState.Downloading(100, total, total, 0L, 0L)
    }

    /** Opens the installer for the downloaded update. */
    fun install() {
        val path = when (val s = _state.value) {
            is UpdateUiState.ReadyToInstall -> s.path
            is UpdateUiState.NeedsPermission -> s.path
            else -> return
        }
        val file = File(path)
        if (!file.exists()) {
            _state.value = UpdateUiState.Error("The update file is missing. Check for updates again.")
            return
        }

        if (!context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            _state.value = UpdateUiState.NeedsPermission(path)
            return
        }

        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (e: Exception) {
            _state.value = UpdateUiState.Error(describe("Could not open the installer", e))
        }
    }

    fun openReleasePage() {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(RELEASE_PAGE))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private companion object {
        const val PARALLEL_PARTS = 6
        const val BUFFER_BYTES = 256 * 1024
        const val RELEASE_URL = "https://api.github.com/repos/LONERXONE-ops/siphon/releases/tags/latest"
        const val RELEASE_PAGE = "https://github.com/LONERXONE-ops/siphon/releases/tag/latest"
    }
}
