package com.lonerxone.siphon.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/**
 * Shared motion tokens for SIPHON so every press, section transition, card expand,
 * and progress update moves with one crisp, physical feel.
 */
object SiphonMotion {
    val QuickEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

    fun <T> snappySpring() = spring<T>(
        dampingRatio = 0.78f,
        stiffness = 620f
    )

    fun <T> fluidSpring() = spring<T>(
        dampingRatio = 0.86f,
        stiffness = 440f
    )

    fun sizeSpring() = spring<IntSize>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 480f
    )

    fun offsetSpring() = spring<IntOffset>(
        dampingRatio = 0.84f,
        stiffness = 500f
    )

    fun <T> fastTween(durationMs: Int = 200) = tween<T>(
        durationMillis = durationMs,
        easing = QuickEasing
    )
}
