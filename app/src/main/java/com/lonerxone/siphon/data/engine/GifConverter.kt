package com.lonerxone.siphon.data.engine

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File
import java.io.IOException
import java.util.Locale

data class VideoProbe(
    val width: Int,
    val height: Int,
    val fps: Double,
    val durationSeconds: Double
)

/**
 * Converts an MP4 (such as an X animated_gif) into a real looping .gif using the FFmpeg
 * binary already bundled with `youtubedl-android:ffmpeg` (0 bytes added to the APK).
 *
 * Keeps the source frame rate (capped at 25 fps) and original dimensions unless the
 * estimated GIF would be very large (> 20 MB).
 */
object GifConverter {

    fun probeVideo(file: File): VideoProbe {
        var width = 0
        var height = 0
        var fps = 0.0
        var durationSec = 0.0

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    if (fmt.containsKey(MediaFormat.KEY_WIDTH)) width = fmt.getInteger(MediaFormat.KEY_WIDTH)
                    if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) height = fmt.getInteger(MediaFormat.KEY_HEIGHT)
                    if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        fps = try {
                            fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble()
                        } catch (_: Exception) {
                            try {
                                fmt.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble()
                            } catch (_: Exception) {
                                0.0
                            }
                        }
                    }
                    if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        durationSec = fmt.getLong(MediaFormat.KEY_DURATION) / 1_000_000.0
                    }
                    break
                }
            }
        } catch (_: Exception) {
        } finally {
            try {
                extractor.release()
            } catch (_: Exception) {
            }
        }

        if (width <= 0 || height <= 0 || durationSec <= 0.0) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                if (width <= 0) width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                if (height <= 0) height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                if (durationSec <= 0.0) {
                    durationSec = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000.0
                }
            } catch (_: Exception) {
            } finally {
                try {
                    retriever.release()
                } catch (_: Exception) {
                }
            }
        }

        return VideoProbe(width, height, fps, durationSec)
    }

    /**
     * Converts [inputMp4] to [outputGif] using palettegen/paletteuse for high quality.
     * Preserves source FPS (capped at 25) and original dimensions unless estimated GIF > 20 MB.
     */
    fun convertMp4ToGif(context: Context, inputMp4: File, outputGif: File): File {
        val ffmpeg = findBundledFfmpeg(context)
            ?: throw IOException("Bundled FFmpeg binary was not found on this device.")

        val probe = probeVideo(inputMp4)
        val plan = MediaDetector.planGifConversion(
            sourceWidth = probe.width,
            sourceHeight = probe.height,
            sourceFps = probe.fps,
            durationSeconds = probe.durationSeconds
        )

        val fpsStr = String.format(Locale.US, "%.2f", plan.targetFps).trimEnd('0').trimEnd('.')
        val scalePart = if (plan.targetWidth > 0) ",scale=${plan.targetWidth}:-1:flags=lanczos" else ""
        val filterComplex =
            "fps=$fpsStr$scalePart,split[s0][s1];[s0]palettegen=stats_mode=diff[p];[s1][p]paletteuse=dither=bayer:bayer_scale=3"

        if (outputGif.exists()) outputGif.delete()

        val pb = ProcessBuilder(
            ffmpeg.absolutePath,
            "-y",
            "-i", inputMp4.absolutePath,
            "-vf", filterComplex,
            "-loop", "0",
            outputGif.absolutePath
        )
        val env = pb.environment()
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val existingLd = env["LD_LIBRARY_PATH"].orEmpty()
        env["LD_LIBRARY_PATH"] = listOf(nativeDir, ffmpeg.parent.orEmpty(), existingLd)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(":")
        pb.redirectErrorStream(true)

        val process = pb.start()
        val output = try {
            process.inputStream.bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            ""
        }
        val code = process.waitFor()
        if (code != 0 || !outputGif.exists() || outputGif.length() < 16L) {
            outputGif.delete()
            val reason = output.lines().lastOrNull { it.isNotBlank() } ?: "exit code $code"
            throw IOException("Could not convert MP4 to GIF: $reason")
        }
        return outputGif
    }

    private fun findBundledFfmpeg(context: Context): File? {
        val candidates = listOf(
            File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so"),
            File(context.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg"),
            File(context.filesDir, "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg")
        )
        return candidates.firstOrNull { it.exists() && it.canExecute() }
    }
}
