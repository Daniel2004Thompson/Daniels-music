package com.daniel.danielsmusic.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Fixed brand colors used for gradients and highlights. These intentionally do
 * not change with the wallpaper-based dynamic color scheme so the app always
 * keeps its aurora personality.
 */
object BrandColors {
    val Indigo = Color(0xFF6C5CE7)
    val DeepViolet = Color(0xFF7B5CFF)
    val Violet = Color(0xFF9D7BFF)
    val Magenta = Color(0xFFE45FA8)
    val Pink = Color(0xFFFF8FB8)
    val Rose = Color(0xFFE0457B)
    val Coral = Color(0xFFF2703F)
    val Tangerine = Color(0xFFF2703F)
    val Amber = Color(0xFFFFC46B)
    val Gold = Color(0xFFC98A16)
    val Mint = Color(0xFF4FD8C8)
    val Teal = Color(0xFF1EA89E)
    val Ocean = Color(0xFF2E8BD9)
    val Plum = Color(0xFFB24BD8)
    val Ink = Color(0xFF1B1030)

    val Aurora: List<Color> = listOf(Violet, Magenta, Amber)
    val Button: List<Color> = listOf(Indigo, Magenta)
    val Sunset: List<Color> = listOf(Rose, Tangerine)
    val Lagoon: List<Color> = listOf(Teal, Indigo)
    val Warm: List<Color> = listOf(Gold, Coral)
    val Orchid: List<Color> = listOf(Plum, DeepViolet)

    val palettes: List<List<Color>> = listOf(Button, Sunset, Lagoon, Orchid, Warm)
    /** Darker subset that keeps white text readable on full-bleed hero cards. */
    val heroPalettes: List<List<Color>> = listOf(Button, Sunset, Lagoon, Orchid)
}

fun brandBrush(colors: List<Color> = BrandColors.Button): Brush =
    Brush.linearGradient(colors = colors)

/** Soft radial glows over the themed background; the canvas for every screen. */
@Composable
fun AuroraBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.5f
    val violetGlow = if (dark) 0.30f else 0.16f
    val pinkGlow = if (dark) 0.18f else 0.10f

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(scheme.background)
            .drawBehind {
                val width = size.width
                val height = size.height

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            BrandColors.Violet.copy(alpha = violetGlow),
                            Color.Transparent,
                        ),
                        center = Offset(width * 0.1f, height * 0.02f),
                        radius = width * 1.0f,
                    ),
                    radius = width * 1.0f,
                    center = Offset(width * 0.1f, height * 0.02f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            BrandColors.Magenta.copy(alpha = pinkGlow),
                            Color.Transparent,
                        ),
                        center = Offset(width * 1.02f, height * 0.62f),
                        radius = width * 0.85f,
                    ),
                    radius = width * 0.85f,
                    center = Offset(width * 1.02f, height * 0.62f),
                )
            },
        content = content,
    )
}

/** A rounded card filled with a brand gradient, with a colored soft shadow. */
@Composable
fun BrandCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    colors: List<Color> = BrandColors.Aurora,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .shadow(
                elevation = 16.dp,
                shape = shape,
                ambientColor = BrandColors.Violet.copy(alpha = 0.45f),
                spotColor = BrandColors.Magenta.copy(alpha = 0.45f),
            )
            .clip(shape)
            .background(Brush.linearGradient(colors))
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
        content = content,
    )
}

/** Frosted-glass style surface used for cards and sheets. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.62f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        ),
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
    size: Dp = 42.dp,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(containerColor)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                shape = CircleShape,
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else tint.copy(alpha = 0.35f),
            modifier = Modifier.size(size * 0.5f),
        )
    }
}

@Composable
fun GradientIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 44.dp,
) {
    Box(
        modifier = modifier
            .size(size)
            .shadow(
                elevation = if (enabled) 10.dp else 0.dp,
                shape = CircleShape,
                ambientColor = BrandColors.Violet.copy(alpha = 0.5f),
                spotColor = BrandColors.Magenta.copy(alpha = 0.5f),
            )
            .clip(CircleShape)
            .background(
                if (enabled) {
                    brandBrush()
                } else {
                    Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.surfaceContainerHigh,
                            MaterialTheme.colorScheme.surfaceContainerHigh,
                        ),
                    )
                },
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(size * 0.5f),
        )
    }
}

@Composable
fun GradientButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    Box(
        modifier = modifier
            .shadow(
                elevation = if (enabled) 14.dp else 0.dp,
                shape = RoundedCornerShape(50),
                ambientColor = BrandColors.Violet.copy(alpha = 0.4f),
                spotColor = BrandColors.Magenta.copy(alpha = 0.4f),
            )
            .clip(RoundedCornerShape(50))
            .background(
                if (enabled) {
                    brandBrush()
                } else {
                    Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.surfaceContainerHigh,
                            MaterialTheme.colorScheme.surfaceContainerHigh,
                        ),
                    )
                },
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White,
            )
        }
    }
}

@Composable
fun PillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    horizontalPadding: Dp = 14.dp,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(50)

    Box(
        modifier = modifier
            .clip(shape)
            .then(
                if (selected) {
                    Modifier.background(brandBrush())
                } else {
                    Modifier
                        .background(scheme.surfaceContainerHigh.copy(alpha = 0.55f))
                        .border(1.dp, scheme.outlineVariant.copy(alpha = 0.35f), shape)
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) Color.White else scheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) Color.White else scheme.onSurfaceVariant,
            )
        }
    }
}

/** Small animated equalizer bars shown next to the current track. */
@Composable
fun PlayingBars(
    color: Color,
    modifier: Modifier = Modifier,
    barCount: Int = 4,
) {
    val transition = rememberInfiniteTransition(label = "playing-bars")
    val phases = List(barCount) { index ->
        transition.animateFloat(
            initialValue = 0.3f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = 420 + index * 130,
                    easing = LinearEasing,
                ),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bar-$index",
        )
    }

    Row(
        modifier = modifier.height(14.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        phases.forEach { phase ->
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight(phase.value)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color),
            )
        }
    }
}

@Composable
fun SectionLabel(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
fun BrandMark(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
) {
    val shape = RoundedCornerShape(size * 0.32f)
    Box(
        modifier = modifier
            .size(size)
            .shadow(
                elevation = 12.dp,
                shape = shape,
                ambientColor = BrandColors.Violet.copy(alpha = 0.55f),
                spotColor = BrandColors.Magenta.copy(alpha = 0.55f),
            )
            .clip(shape)
            .background(brandBrush(BrandColors.Aurora)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(size * 0.55f),
        )
    }
}

/** Circular gradient icon tile used by empty states and list thumbnails. */
@Composable
fun GradientTile(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    colors: List<Color> = BrandColors.Button,
    shape: Shape = RoundedCornerShape(18.dp),
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(size * 0.46f),
        )
    }
}

/** Small uppercase caption used above hero titles. */
@Composable
fun Overline(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.White.copy(alpha = 0.85f),
) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.8.sp,
        color = color,
    )
}
