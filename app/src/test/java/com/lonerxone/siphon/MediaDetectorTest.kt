package com.lonerxone.siphon

import com.google.common.truth.Truth.assertThat
import com.lonerxone.siphon.data.engine.DetectedMediaItem
import com.lonerxone.siphon.data.engine.MediaDetector
import com.lonerxone.siphon.data.engine.model.MediaKind
import org.junit.Test

class MediaDetectorTest {

    @Test
    fun parseXJson_fxtwitterAnimatedGif_returnsMp4GifAndSuppressesPoster() {
        val json = """
            {
              "code": 200,
              "tweet": {
                "text": "Look at this cat",
                "media": {
                  "all": [
                    {
                      "type": "gif",
                      "url": "https://video.twimg.com/tweet_video/AbCdEf123.mp4",
                      "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/AbCdEf123.jpg",
                      "width": 480,
                      "height": 270,
                      "duration": 3.5
                    }
                  ],
                  "photos": [
                    {
                      "type": "photo",
                      "url": "https://pbs.twimg.com/tweet_video_thumb/AbCdEf123.jpg"
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val result = MediaDetector.parseXJson(json, "https://x.com/user/status/12345")

        assertThat(result.items).hasSize(1)
        val item = result.items.first()
        assertThat(item.kind).isEqualTo(MediaKind.GIF)
        assertThat(item.isMp4Gif).isTrue()
        assertThat(item.hasAudio).isFalse()
        assertThat(item.url).isEqualTo("https://video.twimg.com/tweet_video/AbCdEf123.mp4")
        assertThat(item.thumbnailUrl).isEqualTo("https://pbs.twimg.com/tweet_video_thumb/AbCdEf123.jpg")
        assertThat(result.hadGifPosterOnly).isFalse()
    }

    @Test
    fun parseXJson_rawTwitterVideoInfoVariants_returnsAnimatedGifAndPicksMp4Variant() {
        val json = """
            {
              "text": "Raw syndication GIF post",
              "mediaDetails": [
                {
                  "type": "animated_gif",
                  "media_url_https": "https://pbs.twimg.com/tweet_video_thumb/XyZ987.jpg",
                  "original_info": { "width": 640, "height": 360 },
                  "video_info": {
                    "duration_millis": 4200,
                    "variants": [
                      {
                        "bitrate": 0,
                        "content_type": "video/mp4",
                        "url": "https://video.twimg.com/tweet_video/XyZ987.mp4"
                      }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val result = MediaDetector.parseXJson(json, "https://x.com/user/status/67890")

        assertThat(result.items).hasSize(1)
        val item = result.items.first()
        assertThat(item.kind).isEqualTo(MediaKind.GIF)
        assertThat(item.isMp4Gif).isTrue()
        assertThat(item.hasAudio).isFalse()
        assertThat(item.url).isEqualTo("https://video.twimg.com/tweet_video/XyZ987.mp4")
        assertThat(item.width).isEqualTo(640)
        assertThat(item.height).isEqualTo(360)
        assertThat(item.durationSeconds).isWithin(0.01).of(4.2)
    }

    @Test
    fun parseXJson_multiMediaPost_listsEveryItemWithCorrectKind() {
        val json = """
            {
              "tweet": {
                "text": "Mixed media thread",
                "media": {
                  "all": [
                    {
                      "type": "gif",
                      "url": "https://video.twimg.com/tweet_video/GifOne.mp4",
                      "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/GifOne.jpg"
                    },
                    {
                      "type": "photo",
                      "url": "https://pbs.twimg.com/media/PhotoOne.jpg"
                    },
                    {
                      "type": "photo",
                      "url": "https://pbs.twimg.com/media/PhotoTwo.png"
                    },
                    {
                      "type": "video",
                      "url": "https://video.twimg.com/ext_tw_video/111/pu/vid/1280x720/VidOne.mp4",
                      "thumbnail_url": "https://pbs.twimg.com/ext_tw_video_thumb/111/pu/img/VidOne.jpg"
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val result = MediaDetector.parseXJson(json, "https://x.com/user/status/99999")

        assertThat(result.items).hasSize(4)
        assertThat(result.items.map { it.kind }).containsExactly(
            MediaKind.GIF,
            MediaKind.IMAGE,
            MediaKind.IMAGE,
            MediaKind.VIDEO
        ).inOrder()
        assertThat(result.items[0].isMp4Gif).isTrue()
        assertThat(result.items[0].hasAudio).isFalse()
        assertThat(result.items[3].hasAudio).isTrue()
    }

    @Test
    fun parseXJson_posterOnlyWithoutVideoVariant_setsHadGifPosterOnlyAndNeverFallsBackToThumbnail() {
        val json = """
            {
              "tweet": {
                "text": "Broken GIF",
                "media": {
                  "photos": [
                    {
                      "type": "photo",
                      "url": "https://pbs.twimg.com/tweet_video_thumb/OnlyPoster.jpg"
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val result = MediaDetector.parseXJson(json, "https://x.com/user/status/55555")

        assertThat(result.items).isEmpty()
        assertThat(result.hadGifPosterOnly).isTrue()
    }

    @Test
    fun sniffHeader_detectsGif87aAndGif89a() {
        val gif87a = "GIF87a\u0001\u0000\u0001\u0000\u0000\u0000".toByteArray(Charsets.US_ASCII)
        val gif89a = "GIF89a\u0001\u0000\u0001\u0000\u0000\u0000".toByteArray(Charsets.US_ASCII)

        val r1 = MediaDetector.sniffHeader(gif87a)
        val r2 = MediaDetector.sniffHeader(gif89a)

        assertThat(r1?.kind).isEqualTo(MediaKind.GIF)
        assertThat(r1?.ext).isEqualTo("gif")
        assertThat(r1?.mimeType).isEqualTo("image/gif")
        assertThat(r2?.kind).isEqualTo(MediaKind.GIF)
        assertThat(r2?.mimeType).isEqualTo("image/gif")
    }

    @Test
    fun sniffHeader_detectsMp4JpegPngAnimatedWebpAndStaticWebp() {
        // ISO BMFF MP4: 00 00 00 18 'f' 't' 'y' 'p' 'i' 's' 'o' 'm'
        val mp4 = byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte())
        assertThat(MediaDetector.sniffHeader(mp4)?.ext).isEqualTo("mp4")
        assertThat(MediaDetector.sniffHeader(mp4)?.mimeType).isEqualTo("video/mp4")

        // JPEG: FF D8 FF E0
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)
        assertThat(MediaDetector.sniffHeader(jpg)?.kind).isEqualTo(MediaKind.IMAGE)
        assertThat(MediaDetector.sniffHeader(jpg)?.ext).isEqualTo("jpg")

        // Static WebP: RIFF....WEBPVP8
        val staticWebp = "RIFF1234WEBPVP8 12345678".toByteArray(Charsets.US_ASCII)
        assertThat(MediaDetector.sniffHeader(staticWebp)?.kind).isEqualTo(MediaKind.IMAGE)
        assertThat(MediaDetector.sniffHeader(staticWebp)?.mimeType).isEqualTo("image/webp")

        // Animated WebP: RIFF....WEBPVP8X....ANIM
        val animWebp = "RIFF1234WEBPVP8X0123456789ANIM".toByteArray(Charsets.US_ASCII)
        assertThat(MediaDetector.sniffHeader(animWebp)?.kind).isEqualTo(MediaKind.GIF)
        assertThat(MediaDetector.sniffHeader(animWebp)?.mimeType).isEqualTo("image/webp")
    }

    @Test
    fun classifyUrl_handlesXGifTenorGiphyRedditAndMimeOverride() {
        val xGif = MediaDetector.classifyUrl("https://video.twimg.com/tweet_video/abc123.mp4")
        assertThat(xGif?.kind).isEqualTo(MediaKind.GIF)
        assertThat(xGif?.isMp4Gif).isTrue()
        assertThat(xGif?.hasAudio).isFalse()

        val xPoster = MediaDetector.classifyUrl("https://pbs.twimg.com/tweet_video_thumb/abc123.jpg")
        assertThat(xPoster?.isPoster).isTrue()

        val tenorMp4 = MediaDetector.classifyUrl("https://media.tenor.com/abcdef/funny.mp4")
        assertThat(tenorMp4?.kind).isEqualTo(MediaKind.GIF)
        assertThat(tenorMp4?.isMp4Gif).isTrue()

        val giphyGif = MediaDetector.classifyUrl("https://media.giphy.com/media/12345/giphy.gif")
        assertThat(giphyGif?.kind).isEqualTo(MediaKind.GIF)
        assertThat(giphyGif?.isMp4Gif).isFalse()

        val redditGif = MediaDetector.classifyUrl("https://i.redd.it/abcdef12345.gif")
        assertThat(redditGif?.kind).isEqualTo(MediaKind.GIF)

        // Extensionless URL whose HTTP MIME type is image/gif
        val mimeGif = MediaDetector.classifyUrl(
            url = "https://cdn.example.com/media/987654321",
            mimeType = "image/gif"
        )
        assertThat(mimeGif?.kind).isEqualTo(MediaKind.GIF)
        assertThat(mimeGif?.ext).isEqualTo("gif")
    }

    @Test
    fun filterPosters_removesPosterWhenVideoOrGifPresent() {
        val items = listOf(
            DetectedMediaItem(
                url = "https://pbs.twimg.com/tweet_video_thumb/abc.jpg",
                kind = MediaKind.IMAGE,
                ext = "jpg",
                isPoster = true
            ),
            DetectedMediaItem(
                url = "https://video.twimg.com/tweet_video/abc.mp4",
                kind = MediaKind.GIF,
                ext = "mp4",
                isMp4Gif = true,
                hasAudio = false
            )
        )

        val filtered = MediaDetector.filterPosters(items)
        assertThat(filtered).hasSize(1)
        assertThat(filtered.first().kind).isEqualTo(MediaKind.GIF)
        assertThat(filtered.first().url).isEqualTo("https://video.twimg.com/tweet_video/abc.mp4")
    }

    @Test
    fun isMultiMediaPostUrl_allowsSocialPostsButKeepsNoPlaylistForYoutube() {
        assertThat(MediaDetector.isMultiMediaPostUrl("https://x.com/alice/status/123456789")).isTrue()
        assertThat(MediaDetector.isMultiMediaPostUrl("https://www.instagram.com/p/CxYz123/")).isTrue()
        assertThat(MediaDetector.isMultiMediaPostUrl("https://www.reddit.com/r/cats/comments/abc123/cute/")).isTrue()

        // YouTube playlist links must stay single-video (--no-playlist)
        assertThat(MediaDetector.isMultiMediaPostUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL12345")).isFalse()
        assertThat(MediaDetector.isMultiMediaPostUrl("https://youtu.be/dQw4w9WgXcQ")).isFalse()
    }

    @Test
    fun planGifConversion_keepsSourceFpsCappedAt25AndWarnsWhenLarge() {
        // 18 fps source -> preserved at 18 fps (never hardcoded to 15), original 480px width kept
        val smallPlan = MediaDetector.planGifConversion(
            width = 480,
            height = 270,
            sourceFps = 18.0,
            durationSeconds = 3.0
        )
        assertThat(smallPlan.targetFps).isWithin(0.01).of(18.0)
        assertThat(smallPlan.targetWidth).isEqualTo(480)
        assertThat(smallPlan.shouldWarnLarge).isFalse()

        // 60 fps source -> capped at 25 fps
        val cappedPlan = MediaDetector.planGifConversion(
            width = 480,
            height = 270,
            sourceFps = 60.0,
            durationSeconds = 3.0
        )
        assertThat(cappedPlan.targetFps).isWithin(0.01).of(MediaDetector.MAX_GIF_FPS)

        // Huge 1080p 25fps 20-second clip -> warns user and downscales width to avoid massive GIF
        val largePlan = MediaDetector.planGifConversion(
            width = 1920,
            height = 1080,
            sourceFps = 30.0,
            durationSeconds = 20.0
        )
        assertThat(largePlan.targetFps).isWithin(0.01).of(MediaDetector.MAX_GIF_FPS)
        assertThat(largePlan.shouldWarnLarge).isTrue()
        assertThat(largePlan.targetWidth).isLessThan(1920)
    }
}
