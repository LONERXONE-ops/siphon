package com.lonerxone.siphon.ui.components

import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest

/**
 * Renders an animated preview for a GIF:
 * - For MP4/WebM-backed GIFs (such as X tweet_video), plays a muted, auto-looping ExoPlayer
 *   with the poster thumbnail visible underneath while the first frame buffers.
 * - For real .gif, animated .webp, and .apng files, renders via Coil's ImageDecoderDecoder
 *   (registered in SiphonApp for Android 9+ / minSdk 29).
 */
@OptIn(UnstableApi::class)
@Composable
fun AnimatedGifPreview(
    url: String,
    posterUrl: String? = null,
    isVideoBacked: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lower = url.substringBefore("?").lowercase()
    val useVideoPlayer = isVideoBacked ||
        lower.endsWith(".mp4") ||
        lower.endsWith(".webm") ||
        lower.endsWith(".m4v") ||
        lower.contains("tweet_video")

    Box(modifier = modifier) {
        if (useVideoPlayer) {
            // Show poster underneath while ExoPlayer buffers the first frame.
            if (!posterUrl.isNullOrBlank() && posterUrl != url) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(posterUrl)
                        .crossfade(200)
                        .build(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            val player = remember(url) {
                ExoPlayer.Builder(context).build().apply {
                    setMediaItem(MediaItem.fromUri(Uri.parse(url)))
                    repeatMode = Player.REPEAT_MODE_ALL
                    volume = 0f
                    playWhenReady = true
                    prepare()
                }
            }

            DisposableEffect(player) {
                onDispose {
                    player.release()
                }
            }

            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = player
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                update = { view ->
                    if (view.player !== player) {
                        view.player = player
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(url)
                    .crossfade(200)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
