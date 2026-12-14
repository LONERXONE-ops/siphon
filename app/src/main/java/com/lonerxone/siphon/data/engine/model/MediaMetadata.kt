package com.lonerxone.siphon.data.engine.model

enum class MediaKind {
    GIF,
    VIDEO,
    IMAGE,
    AUDIO,
    FILE
}

data class MediaFormat(
    val formatId: String,
    val label: String,             // e.g. "1080p MP4", "GIF (MP4)", "Save as GIF"
    val ext: String,               // mp4, gif, m4a, webm, jpg, etc.
    val fileSizeApprox: Long = 0L, // in bytes
    val isAudioOnly: Boolean = false,
    val resolution: String? = null,
    val kind: MediaKind = MediaKind.VIDEO,
    val previewUrl: String? = null,
    val sourceUrl: String? = null,
    val isMp4Gif: Boolean = false,
    val hasAudio: Boolean = true,
    val estimatedGifBytes: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Double = 0.0,
    val durationSeconds: Double = 0.0
) {
    val formattedSize: String
        get() {
            if (fileSizeApprox <= 0) return "Unknown size"
            val mb = fileSizeApprox / (1024.0 * 1024.0)
            return if (mb >= 1000) {
                String.format("%.1f GB", mb / 1024.0)
            } else if (mb >= 1.0) {
                String.format("%.1f MB", mb)
            } else {
                String.format("%.0f KB", fileSizeApprox / 1024.0)
            }
        }
}

data class MediaMetadata(
    val url: String,
    val title: String,
    val thumbnailUrl: String? = null,
    val durationSeconds: Long = 0L,
    val site: String = "",
    val formats: List<MediaFormat> = emptyList(),
    val isDirectFile: Boolean = false,
    val hasAudio: Boolean = true
) {
    val formattedDuration: String
        get() {
            if (durationSeconds <= 0) return ""
            val m = durationSeconds / 60
            val s = durationSeconds % 60
            return String.format("%d:%02d", m, s)
        }
}
