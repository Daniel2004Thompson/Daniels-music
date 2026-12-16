package com.daniel.danielsmusic.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.daniel.danielsmusic.R
import kotlinx.coroutines.delay

private val SplashBackground = Color(0xFF0A0713)
private val SplashInk = Color(0xFFF6F1FF)
private val SplashMuted = Color(0xFFD8D0EC)

private fun ramp(value: Float, start: Float, end: Float): Float =
    ((value - start) / (end - start)).coerceIn(0f, 1f)

private fun lerp(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

/**
 * Branded launch screen shown right after the system splash. It uses the same
 * deep ink canvas, emblem, and spacing as the native splash so the handoff feels
 * like one continuous screen, then fades into the app.
 */
@Composable
fun SplashScreen(onFinished: () -> Unit) {
    val appear = remember { Animatable(0f) }
    val exit = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        appear.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        )
        delay(320L)
        exit.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
        )
        onFinished()
    }

    val glowTransition = rememberInfiniteTransition(label = "splash-glow")
    val glow by glowTransition.animateFloat(
        initialValue = 0.68f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "splash-glow-value",
    )

    val progress = appear.value
    val dismiss = exit.value
    val exitAlpha = 1f - dismiss

    val logoRamp = ramp(progress, 0f, 0.6f)
    val titleRamp = ramp(progress, 0.28f, 0.78f)
    val taglineRamp = ramp(progress, 0.45f, 0.9f)
    val progressRamp = ramp(progress, 0.6f, 1f)

    val density = LocalDensity.current
    val titleShift = with(density) { 16.dp.toPx() } * (1f - titleRamp)
    val taglineShift = with(density) { 12.dp.toPx() } * (1f - taglineRamp)

    // The emblem is visible from the first frame so it lines up with the
    // native Android 12+ splash, then gently lifts while fading out.
    val logoScale = lerp(0.97f, 1f, logoRamp) * lerp(1f, 1.05f, dismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SplashBackground)
            .drawBehind {
                val width = size.width
                val height = size.height
                val violetAlpha = 0.24f * glow
                val magentaAlpha = 0.14f * glow

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            BrandColors.Violet.copy(alpha = violetAlpha),
                            Color.Transparent,
                        ),
                        center = Offset(width * 0.16f, height * 0.14f),
                        radius = width * 0.98f,
                    ),
                    radius = width * 0.98f,
                    center = Offset(width * 0.16f, height * 0.14f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            BrandColors.Magenta.copy(alpha = magentaAlpha),
                            Color.Transparent,
                        ),
                        center = Offset(width * 0.94f, height * 0.8f),
                        radius = width * 0.9f,
                    ),
                    radius = width * 0.9f,
                    center = Offset(width * 0.94f, height * 0.8f),
                )
            },
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .graphicsLayer { alpha = exitAlpha },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.graphicsLayer {
                    alpha = exitAlpha
                    scaleX = logoScale
                    scaleY = logoScale
                },
            ) {
                Box(
                    modifier = Modifier
                        .size(184.dp)
                        .background(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    BrandColors.Violet.copy(alpha = 0.30f * glow),
                                    BrandColors.Magenta.copy(alpha = 0.10f * glow),
                                    Color.Transparent,
                                ),
                            ),
                            shape = CircleShape,
                        ),
                )
                Image(
                    painter = painterResource(R.drawable.ic_splash_emblem),
                    contentDescription = null,
                    modifier = Modifier.size(136.dp),
                )
            }

            Spacer(Modifier.height(28.dp))

            Text(
                text = "Daniels Music",
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                color = SplashInk,
                modifier = Modifier.graphicsLayer {
                    alpha = titleRamp * exitAlpha
                    translationY = titleShift
                },
            )

            Spacer(Modifier.height(10.dp))

            Text(
                text = "YOUR MUSIC, YOUR PLAYER",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 2.2.sp,
                color = SplashMuted,
                modifier = Modifier.graphicsLayer {
                    alpha = taglineRamp * exitAlpha
                    translationY = taglineShift
                },
            )

            Spacer(Modifier.height(38.dp))

            SplashProgress(
                alpha = progressRamp * exitAlpha,
            )
        }

        Text(
            text = "v3.0.0",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            letterSpacing = 1.2.sp,
            color = SplashMuted.copy(alpha = 0.55f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 24.dp)
                .graphicsLayer { alpha = progressRamp * exitAlpha },
        )
    }
}

@Composable
private fun SplashProgress(alpha: Float) {
    val transition = rememberInfiniteTransition(label = "splash-progress")
    val sweep by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
        ),
        label = "splash-progress-sweep",
    )

    Canvas(
        modifier = Modifier
            .width(96.dp)
            .height(3.dp)
            .graphicsLayer { this.alpha = alpha },
    ) {
        val trackHeight = 2.dp.toPx()
        val top = (size.height - trackHeight) / 2f
        val radius = CornerRadius(trackHeight / 2f, trackHeight / 2f)

        drawRoundRect(
            color = Color.White.copy(alpha = 0.10f),
            topLeft = Offset(0f, top),
            size = Size(size.width, trackHeight),
            cornerRadius = radius,
        )

        val barWidth = size.width * 0.38f
        val startX = -barWidth + (size.width + barWidth) * sweep
        drawRoundRect(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    BrandColors.Violet,
                    BrandColors.Magenta,
                    Color.Transparent,
                ),
                startX = startX,
                endX = startX + barWidth,
            ),
            topLeft = Offset(startX, top),
            size = Size(barWidth, trackHeight),
            cornerRadius = radius,
        )
    }
}
