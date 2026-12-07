package com.lonerxone.siphon.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lonerxone.siphon.ui.theme.DarkBorder
import com.lonerxone.siphon.ui.theme.PrimaryGradientEnd
import com.lonerxone.siphon.ui.theme.PrimaryGradientStart
import com.lonerxone.siphon.ui.theme.SiphonMotion

@Composable
fun GradientProgressBar(
    progressPercent: Float, // 0.0 to 100.0
    modifier: Modifier = Modifier,
    height: Dp = 7.dp,
    indeterminate: Boolean = false,
    activeShimmer: Boolean = false
) {
    val targetFraction = (progressPercent / 100f).coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = SiphonMotion.fastTween(durationMillis = 220),
        label = "progressBarAnim"
    )

    val needsMotion = indeterminate || (activeShimmer && targetFraction > 0.01f && targetFraction < 0.995f)
    val sweep = if (needsMotion) {
        val infinite = rememberInfiniteTransition(label = "progressShimmer")
        val value by infinite.animateFloat(
            initialValue = -0.35f,
            targetValue = 1.35f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (indeterminate) 1150 else 1500, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "sweepPos"
        )
        value
    } else {
        -1f
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(DarkBorder)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val radius = CornerRadius(h / 2f, h / 2f)

            if (indeterminate) {
                val segWidth = w * 0.36f
                val startX = (sweep * w) - segWidth * 0.5f
                val brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        PrimaryGradientEnd.copy(alpha = 0.7f),
                        PrimaryGradientStart,
                        PrimaryGradientEnd.copy(alpha = 0.7f),
                        Color.Transparent
                    ),
                    startX = startX,
                    endX = startX + segWidth
                )
                drawRoundRect(
                    brush = brush,
                    topLeft = Offset(startX.coerceAtLeast(0f), 0f),
                    size = Size(segWidth.coerceAtMost(w), h),
                    cornerRadius = radius
                )
            } else if (animatedProgress > 0f) {
                val fillW = (w * animatedProgress).coerceAtLeast(h)
                val baseBrush = Brush.horizontalGradient(
                    colors = listOf(PrimaryGradientEnd, PrimaryGradientStart),
                    startX = 0f,
                    endX = fillW
                )
                drawRoundRect(
                    brush = baseBrush,
                    topLeft = Offset.Zero,
                    size = Size(fillW, h),
                    cornerRadius = radius
                )

                if (activeShimmer && sweep >= -0.35f) {
                    val shimmerCenter = sweep * fillW
                    val shimmerHalf = (fillW * 0.28f).coerceAtLeast(h * 3f)
                    val shimmerBrush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.42f),
                            Color.Transparent
                        ),
                        startX = shimmerCenter - shimmerHalf,
                        endX = shimmerCenter + shimmerHalf
                    )
                    drawRoundRect(
                        brush = shimmerBrush,
                        topLeft = Offset.Zero,
                        size = Size(fillW, h),
                        cornerRadius = radius
                    )
                }
            }
        }
    }
}
