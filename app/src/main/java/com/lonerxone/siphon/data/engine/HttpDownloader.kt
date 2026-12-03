package com.lonerxone.siphon.data.engine

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLongArray
import java.util.concurrent.atomic.AtomicReference

class DownloadPausedException : IOException("Download paused")

class HttpResult(
    val contentType: String,
    val contentDisposition: String?,
    val bytes: Long
)

/**
 * Shared token-bucket rate limiter so both single-stream and parallel segmented
 * downloads accurately respect the user's speed limit preset.
 */
private class RateLimiter(speedLimitKbps: Long) {
    private val bytesPerSec: Long = if (speedLimitKbps > 0L) speedLimitKbps * 1024L else 0L
    private var windowStartNs: Long = System.nanoTime()
    private var bytesInWindow: Long = 0L

    fun acquire(bytes: Int) {
        if (bytesPerSec <= 0L || bytes <= 0) return
        var sleepMs = 0L
        synchronized(this) {
            val now = System.nanoTime()
            val elapsedNs = now - windowStartNs
            if (elapsedNs >= 1_000_000_000L) {
                windowStartNs = now
                bytesInWindow = 0L
            }
            bytesInWindow += bytes
            if (bytesInWindow > bytesPerSec) {
                val expectedNs = (bytesInWindow * 1_000_000_000L) / bytesPerSec
                val waitNs = expectedNs - (System.nanoTime() - windowStartNs)
                if (waitNs > 0L) {
                    sleepMs = (waitNs / 1_000_000L).coerceAtMost(500L)
                }
            }
        }
        if (sleepMs > 0L) {
            try {
                Thread.sleep(sleepMs)
            } catch (_: InterruptedException) {
            }
        }
    }
}

/**
 * High-speed HTTP downloader backed by a tuned OkHttpClient (HTTP/2 + connection pooling).
 * Splits range-capable files into configurable parallel segments with reliable per-segment
 * resume, exponential backoff retries, partial-file validation, and speed-limit support.
 */
object HttpDownloader {

    private const val MIN_PARALLEL_BYTES = 512L * 1024
    private const val BUFFER_BYTES = 256 * 1024
    private const val DEFAULT_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

    internal val sharedClient: OkHttpClient by lazy {
        val dispatcher = Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(24, 5, TimeUnit.MINUTES))
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val client: OkHttpClient get() = sharedClient

    private class Probe(
        val finalUrl: String,
        val total: Long,
        val rangeOk: Boolean,
        val contentType: String,
        val disposition: String?
    )

    fun download(
        url: String,
        headers: Map<String, String>,
        partFile: File,
        isCancelled: () -> Boolean,
        onProgress: (done: Long, total: Long, speedBps: Long) -> Unit,
        segmentCount: Int = 4,
        speedLimitKbps: Long = 0L
    ): HttpResult {
        val segsFile = File(partFile.path + ".segs")
        val probe = probe(url, headers)
        val effectiveSegments = segmentCount.coerceIn(1, 8)
        val limiter = RateLimiter(speedLimitKbps)

        // A parallel partial file is only valid if the server still supports ranges and size matches
        if (segsFile.exists() && !(probe.rangeOk && probe.total > 0L)) {
            partFile.delete()
            segsFile.delete()
        }

        val hasSequentialPartial = !segsFile.exists() && partFile.exists() && partFile.length() > 0L

        if (!hasSequentialPartial &&
            effectiveSegments > 1 &&
            probe.rangeOk &&
            probe.total >= MIN_PARALLEL_BYTES
        ) {
            try {
                downloadParallel(
                    probe = probe,
                    headers = headers,
                    partFile = partFile,
                    segsFile = segsFile,
                    parts = effectiveSegments,
                    limiter = limiter,
                    isCancelled = isCancelled,
                    onProgress = onProgress
                )
                return HttpResult(probe.contentType, probe.disposition, probe.total)
            } catch (e: DownloadPausedException) {
                throw e
            } catch (_: Exception) {
                // Server rejected parallel connections: cleanly fall back to single stream
                partFile.delete()
                segsFile.delete()
            }
        }

        val bytes = downloadSingle(
            url = probe.finalUrl,
            headers = headers,
            partFile = partFile,
            limiter = limiter,
            isCancelled = isCancelled,
            onProgress = onProgress
        )
        return HttpResult(probe.contentType, probe.disposition, bytes)
    }

    private fun buildRequest(
        url: String,
        headers: Map<String, String>,
        range: String? = null,
        method: String = "GET"
    ): Request {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", DEFAULT_AGENT)
            .header("Accept", "*/*")
            .header("Accept-Encoding", "identity")

        headers.forEach { (name, value) ->
            if (value.isNotBlank() &&
                !name.equals("Accept-Encoding", ignoreCase = true) &&
                !name.equals("Range", ignoreCase = true)
            ) {
                builder.header(name, value)
            }
        }
        if (range != null) builder.header("Range", range)
        if (method == "HEAD") builder.head()
        return builder.build()
    }

    private fun probe(startUrl: String, headers: Map<String, String>): Probe {
        // First try a 1-byte Range request which simultaneously confirms Accept-Ranges & exact total length
        client.newCall(buildRequest(startUrl, headers, range = "bytes=0-0")).execute().use { resp ->
            val finalUrl = resp.request.url.toString()
            val contentType = (resp.header("Content-Type") ?: "").substringBefore(";").trim().lowercase()
            val disposition = resp.header("Content-Disposition")
            val acceptRanges = resp.header("Accept-Ranges")?.lowercase() ?: ""

            if (resp.code == 206) {
                val rangeHeader = resp.header("Content-Range") ?: ""
                val total = rangeHeader.substringAfterLast('/').toLongOrNull() ?: -1L
                return Probe(finalUrl, total, total > 0L, contentType, disposition)
            }
            if (resp.isSuccessful) {
                val length = resp.header("Content-Length")?.toLongOrNull()
                    ?: resp.body?.contentLength()
                    ?: -1L
                val rangeOk = acceptRanges.contains("bytes") && length > 0L
                return Probe(finalUrl, length, rangeOk, contentType, disposition)
            }
            if (resp.code == 416) {
                // Server rejected range 0-0 (e.g. empty file or strict range server), fall back to HEAD/GET
            } else {
                throw IOException("Server returned HTTP ${resp.code}")
            }
        }

        // Fallback HEAD probe
        client.newCall(buildRequest(startUrl, headers, method = "HEAD")).execute().use { resp ->
            val finalUrl = resp.request.url.toString()
            val contentType = (resp.header("Content-Type") ?: "").substringBefore(";").trim().lowercase()
            val disposition = resp.header("Content-Disposition")
            val length = resp.header("Content-Length")?.toLongOrNull() ?: -1L
            val acceptRanges = resp.header("Accept-Ranges")?.lowercase() ?: ""
            return Probe(finalUrl, length, acceptRanges.contains("bytes") && length > 0L, contentType, disposition)
        }
    }

    private fun downloadSingle(
        url: String,
        headers: Map<String, String>,
        partFile: File,
        limiter: RateLimiter,
        isCancelled: () -> Boolean,
        onProgress: (Long, Long, Long) -> Unit
    ): Long {
        var attempt = 0
        var lastError: IOException? = null

        while (attempt <= 3) {
            if (isCancelled()) throw DownloadPausedException()
            var startAt = if (partFile.exists()) partFile.length() else 0L

            try {
                val req = buildRequest(url, headers, range = if (startAt > 0L) "bytes=$startAt-" else null)
                client.newCall(req).execute().use { resp ->
                    if (resp.code == 416) {
                        partFile.delete()
                        startAt = 0L
                        attempt++
                        return@use
                    }
                    if (resp.code != 200 && resp.code != 206) {
                        throw IOException("Server returned HTTP ${resp.code}")
                    }
                    val resumed = resp.code == 206 && startAt > 0L
                    if (!resumed) startAt = 0L

                    val remaining = resp.body?.contentLength() ?: -1L
                    val total = if (remaining > 0L) remaining + startAt else 0L
                    var done = startAt
                    var lastTick = System.currentTimeMillis()
                    var lastBytes = done
                    var smoothSpeed = 0L

                    val input = resp.body?.byteStream() ?: throw IOException("Empty response body")
                    input.use { stream ->
                        FileOutputStream(partFile, resumed).use { output ->
                            val buffer = ByteArray(BUFFER_BYTES)
                            while (true) {
                                if (isCancelled()) {
                                    output.flush()
                                    throw DownloadPausedException()
                                }
                                val read = stream.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                limiter.acquire(read)
                                done += read

                                val now = System.currentTimeMillis()
                                if (now - lastTick >= 250L) {
                                    val instant = ((done - lastBytes) * 1000L) / maxOf(1L, now - lastTick)
                                    smoothSpeed = if (smoothSpeed == 0L) instant else (instant * 35 + smoothSpeed * 65) / 100
                                    onProgress(done, total, smoothSpeed)
                                    lastTick = now
                                    lastBytes = done
                                }
                            }
                            output.flush()
                        }
                    }

                    if (total > 0L && done < total) throw IOException("Connection closed early")
                    return done
                }
            } catch (e: DownloadPausedException) {
                throw e
            } catch (e: IOException) {
                lastError = e
                attempt++
                if (attempt > 3) throw e
                backoffSleep(attempt)
            }
        }
        throw lastError ?: IOException("Download failed")
    }

    private fun downloadParallel(
        probe: Probe,
        headers: Map<String, String>,
        partFile: File,
        segsFile: File,
        parts: Int,
        limiter: RateLimiter,
        isCancelled: () -> Boolean,
        onProgress: (Long, Long, Long) -> Unit
    ) {
        val total = probe.total
        val chunk = total / parts
        val starts = LongArray(parts) { it * chunk }
        val ends = LongArray(parts) { if (it == parts - 1) total - 1 else it * chunk + chunk - 1 }
        val done = AtomicLongArray(parts)

        // Validate and resume existing segmented partial file
        var resumedValid = false
        if (segsFile.exists() && partFile.exists() && partFile.length() == total) {
            val lines = try {
                segsFile.readLines()
            } catch (_: Exception) {
                emptyList()
            }
            if (lines.size == parts + 2 && lines[0] == total.toString() && lines[1] == parts.toString()) {
                var allValid = true
                for (i in 0 until parts) {
                    val segLen = ends[i] - starts[i] + 1
                    val saved = lines[i + 2].toLongOrNull()
                    if (saved == null || saved < 0L || saved > segLen) {
                        allValid = false
                        break
                    }
                    done.set(i, saved)
                }
                resumedValid = allValid
            }
        }

        if (!resumedValid) {
            partFile.delete()
            segsFile.delete()
            RandomAccessFile(partFile, "rw").use { it.setLength(total) }
        }

        fun saveSegsAtomic() {
            try {
                val tmp = File(segsFile.path + ".tmp")
                val text = buildString {
                    append(total).append('\n')
                    append(parts).append('\n')
                    for (i in 0 until parts) {
                        append(done.get(i))
                        if (i < parts - 1) append('\n')
                    }
                }
                tmp.writeText(text)
                if (segsFile.exists()) segsFile.delete()
                if (!tmp.renameTo(segsFile)) {
                    segsFile.writeText(text)
                    tmp.delete()
                }
            } catch (_: Exception) {
            }
        }
        saveSegsAtomic()

        val stop = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val pool = Executors.newFixedThreadPool(parts)

        try {
            val futures = (0 until parts).map { i ->
                pool.submit(Callable<Unit> {
                    try {
                        var retries = 0
                        while (true) {
                            val segLen = ends[i] - starts[i] + 1
                            if (done.get(i) >= segLen) break
                            if (stop.get()) throw DownloadPausedException()

                            val before = done.get(i)
                            try {
                                val from = starts[i] + before
                                val req = buildRequest(probe.finalUrl, headers, range = "bytes=$from-${ends[i]}")
                                client.newCall(req).execute().use { resp ->
                                    if (resp.code != 206) {
                                        throw IOException("Server refused range request (HTTP ${resp.code})")
                                    }
                                    val stream = resp.body?.byteStream() ?: throw IOException("Empty segment stream")
                                    RandomAccessFile(partFile, "rw").use { raf ->
                                        raf.seek(from)
                                        stream.use { input ->
                                            val buffer = ByteArray(BUFFER_BYTES)
                                            while (true) {
                                                if (stop.get()) throw DownloadPausedException()
                                                val read = input.read(buffer)
                                                if (read == -1) break
                                                raf.write(buffer, 0, read)
                                                limiter.acquire(read)
                                                done.addAndGet(i, read.toLong())
                                            }
                                        }
                                    }
                                }
                            } catch (e: DownloadPausedException) {
                                throw e
                            } catch (e: IOException) {
                                retries++
                                if (retries > 4) throw e
                                backoffSleep(retries)
                            }

                            if (done.get(i) == before) {
                                retries++
                                if (retries > 4) throw IOException("Server stopped sending segment data")
                                backoffSleep(retries)
                            } else {
                                retries = 0
                            }
                        }
                    } catch (t: Throwable) {
                        if (t !is DownloadPausedException) failure.set(t)
                        stop.set(true)
                        throw t
                    }
                })
            }

            var lastTick = System.currentTimeMillis()
            var lastBytes = (0 until parts).sumOf { done.get(it) }
            var lastSave = lastTick
            var smoothSpeed = 0L

            while (futures.any { !it.isDone } && failure.get() == null) {
                Thread.sleep(250)
                if (isCancelled()) stop.set(true)

                val now = System.currentTimeMillis()
                val soFar = (0 until parts).sumOf { done.get(it) }
                val instant = ((soFar - lastBytes) * 1000L) / maxOf(1L, now - lastTick)
                smoothSpeed = if (smoothSpeed == 0L) instant else (instant * 35 + smoothSpeed * 65) / 100
                onProgress(soFar, total, smoothSpeed)
                lastTick = now
                lastBytes = soFar

                if (now - lastSave > 1000L) {
                    saveSegsAtomic()
                    lastSave = now
                }
            }

            stop.set(true)
            saveSegsAtomic()

            futures.forEach { future ->
                try {
                    future.get()
                } catch (_: ExecutionException) {
                }
            }

            val problem = failure.get()
            if (problem != null) throw problem
            if (isCancelled()) throw DownloadPausedException()

            val finished = (0 until parts).sumOf { done.get(it) }
            if (finished < total || partFile.length() != total) {
                throw IOException("Segmented download verification failed ($finished of $total bytes)")
            }
            segsFile.delete()
        } finally {
            pool.shutdownNow()
        }
    }

    private fun backoffSleep(attempt: Int) {
        val delayMs = (500L shl (attempt - 1).coerceAtMost(3)).coerceAtMost(4000L)
        try {
            Thread.sleep(delayMs)
        } catch (_: InterruptedException) {
        }
    }
}
