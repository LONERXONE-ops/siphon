package com.lonerxone.siphon

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.net.ConnectivityManager
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.ImageDecoderDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.lonerxone.siphon.data.db.dao.DownloadDao
import com.lonerxone.siphon.data.logging.AppLogger
import com.lonerxone.siphon.data.repository.DownloadRepository
import com.lonerxone.siphon.data.repository.WaitlistScheduler
import com.lonerxone.siphon.data.update.UpdateManager
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Protocol
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@HiltAndroidApp
class SiphonApp : Application(), ImageLoaderFactory {

    companion object {
        private val enginesReady = CompletableDeferred<Unit>()

        suspend fun awaitEnginesReady(timeoutMs: Long = 15_000L) {
            withTimeoutOrNull(timeoutMs) { enginesReady.await() }
        }
    }

    @Inject lateinit var downloadDao: DownloadDao
    @Inject lateinit var downloadRepository: DownloadRepository
    @Inject lateinit var scheduler: WaitlistScheduler
    @Inject lateinit var updateManager: UpdateManager

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        AppLogger.init(base)
        installCrashLogger()
    }

    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val trace = Log.getStackTraceString(throwable)
                AppLogger.logCrash(thread.name, trace)
                saveCrashReport("SIPHON crashed on thread ${thread.name}\n\n$trace")
            } catch (e: Throwable) {
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun saveCrashReport(text: String) {
        val resolver = contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "siphon-crash.txt")
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SIPHON")
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
        resolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
    }

    override fun onCreate() {
        super.onCreate()

        // Initialize heavy native engines off the main thread for fast cold startup
        CoroutineScope(Dispatchers.IO).launch {
            try {
                downloadDao.normalizeStuckDownloads()
                downloadRepository.pruneMissingCompletedFiles(force = true)
                scheduler.startListening()
                updateManager.check(autoDownload = true)
            } catch (e: Exception) {
                Log.e("SiphonApp", "Error during startup sync", e)
            }

            try {
                YoutubeDL.getInstance().init(this@SiphonApp)
                FFmpeg.getInstance().init(this@SiphonApp)
                Aria2c.getInstance().init(this@SiphonApp)
            } catch (e: Exception) {
                Log.e("SiphonApp", "Failed to initialize native download engines", e)
            } finally {
                enginesReady.complete(Unit)
            }

            try {
                warmUpEngine()
                autoUpdateEngine()
            } catch (e: Exception) {
                Log.e("SiphonApp", "Error during engine warmup", e)
            }
        }
    }

    /**
     * Sites change all the time. Keep yt-dlp fresh by updating it in the background
     * (at most every 6 hours, and never on mobile data).
     */
    private fun warmUpEngine() {
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            try {
                com.lonerxone.siphon.ui.browser.BrowserHolder.warmUp(applicationContext)
            } catch (e: Exception) {
            }
        }, 3000)
        // loads Python and yt-dlp into memory once, so the first real link opens faster
        try {
            val request = YoutubeDLRequest(emptyList())
            request.addOption("--version")
            YoutubeDL.getInstance().execute(request = request, processId = "warmup") { _, _, _ -> }
        } catch (e: Exception) {
        }
    }

    private fun autoUpdateEngine() {
        val prefs = getSharedPreferences("siphon_engine", MODE_PRIVATE)
        val last = prefs.getLong("last_update", 0L)
        if (System.currentTimeMillis() - last < 6L * 60 * 60 * 1000) return

        val cm = getSystemService(ConnectivityManager::class.java)
        if (cm == null || cm.activeNetwork == null || cm.isActiveNetworkMetered) return

        CoroutineScope(Dispatchers.IO).launch {
            try {
                YoutubeDL.getInstance().updateYoutubeDL(applicationContext, YoutubeDL.UpdateChannel.NIGHTLY)
                prefs.edit().putLong("last_update", System.currentTimeMillis()).apply()
            } catch (e: Exception) {
                Log.w("SiphonApp", "Engine auto-update failed", e)
            }
        }
    }

    override fun newImageLoader(): ImageLoader {
        val client = OkHttpClient.Builder()
            .connectionPool(ConnectionPool(12, 5, TimeUnit.MINUTES))
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
                    )
                    .build()
                chain.proceed(request)
            }
            .build()

        return ImageLoader.Builder(this)
            .okHttpClient(client)
            .components {
                add(ImageDecoderDecoder.Factory())
            }
            .crossfade(180)
            .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("images"))
                    .maxSizePercent(0.03)
                    .build()
            }
            .build()
    }
}