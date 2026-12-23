package com.gpic.android.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gpic.android.ui.theme.tabular
import kotlin.math.PI
import kotlin.math.sin

/**
 * Mintday-style odometer counter: animates each changed character with a vertical slide + fade
 * while preserving tabular numerals so numbers never jitter horizontally.
 */
@Composable
fun RollingCounterText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
) {
    val resolvedStyle = style.tabular().let { base ->
        if (fontWeight != null) base.copy(fontWeight = fontWeight) else base
    }
    Row(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = text
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        text.forEachIndexed { index, ch ->
            if (ch.isDigit()) {
                AnimatedContent(
                    targetState = ch,
                    transitionSpec = {
                        val direction = if (targetState >= initialState) 1 else -1
                        (slideInVertically(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium,
                            ),
                        ) { fullHeight -> (fullHeight * 0.65f * direction).toInt() } +
                            fadeIn(animationSpec = tween(140)))
                            .togetherWith(
                                slideOutVertically(
                                    animationSpec = tween(140, easing = FastOutSlowInEasing),
                                ) { fullHeight -> (-fullHeight * 0.65f * direction).toInt() } +
                                    fadeOut(animationSpec = tween(110)),
                            )
                            .using(SizeTransform(clip = false))
                    },
                    label = "rollChar_$index",
                ) { targetChar ->
                    Text(
                        text = targetChar.toString(),
                        style = resolvedStyle,
                        color = color,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            } else {
                Text(
                    text = ch.toString(),
                    style = resolvedStyle,
                    color = color,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                )
            }
        }
    }
}

/**
 * Mintday's 10-segment rounded vertical pill meter with spring fill animation per pill.
 * Supports an indeterminate wave pulse when total bytes are not yet known.
 */
@Composable
fun SegmentedPillMeter(
    progress: Float,
    modifier: Modifier = Modifier,
    segments: Int = 10,
    activeColor: Color,
    trackColor: Color,
    pillHeight: Dp = 14.dp,
    indeterminate: Boolean = false,
    contentDescription: String? = null,
) {
    val safeSegments = segments.coerceAtLeast(1)
    val clamped = progress.coerceIn(0f, 1f)
    val pulsePhase = if (indeterminate) {
        val transition = rememberInfiniteTransition(label = "pillMeterIndeterminate")
        val phase by transition.animateFloat(
            initialValue = 0f,
            targetValue = safeSegments.toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "pillWave",
        )
        phase
    } else {
        0f
    }

    val semMod = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }

    Row(
        modifier = semMod.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until safeSegments) {
            val targetFill = if (indeterminate) {
                val dist = kotlin.math.abs(((i - pulsePhase) + safeSegments) % safeSegments)
                val wrapDist = minOf(dist, safeSegments - dist)
                (1f - (wrapDist / 2.2f)).coerceIn(0f, 1f)
            } else {
                val segStart = i.toFloat() / safeSegments
                val segSpan = 1f / safeSegments
                ((clamped - segStart) / segSpan).coerceIn(0f, 1f)
            }

            val animatedFill by animateFloatAsState(
                targetValue = targetFill,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
                label = "pillSeg_$i",
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(pillHeight)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(trackColor),
                contentAlignment = Alignment.BottomCenter,
            ) {
                if (animatedFill > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(pillHeight)
                            .graphicsLayer {
                                val s = 0.72f + 0.28f * animatedFill
                                scaleY = s
                                alpha = animatedFill.coerceIn(0f, 1f)
                            }
                            .clip(RoundedCornerShape(percent = 50))
                            .background(activeColor),
                    )
                }
            }
        }
    }
}

/**
 * Subtle Compose Canvas particle stream of tiny glowing gold & mint photo coins
 * arcing from left (source) into the right-hand cloud vault during active uploads.
 */
@Composable
fun FlyingTransferParticles(
    active: Boolean,
    modifier: Modifier = Modifier,
    goldColor: Color = Color(0xFFF5C451),
    mintColor: Color = Color(0xFF43B577),
) {
    if (!active) return
    val transition = rememberInfiniteTransition(label = "transferParticles")
    val clock by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "particleClock",
    )

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val particleCount = 6
        for (i in 0 until particleCount) {
            val offsetPhase = (clock + i.toFloat() / particleCount) % 1f
            // Ease along quadratic Bezier from left-bottom -> mid-high arc -> right vault center
            val t = offsetPhase
            val inv = 1f - t
            val startX = w * (0.06f + (i % 2) * 0.05f)
            val startY = h * (0.72f - (i % 3) * 0.14f)
            val ctrlX = w * (0.48f + (i % 3) * 0.05f)
            val ctrlY = h * (0.05f + (i % 2) * 0.16f)
            val endX = w * 0.90f
            val endY = h * (0.42f + (i % 2) * 0.10f)

            val x = inv * inv * startX + 2f * inv * t * ctrlX + t * t * endX
            val y = inv * inv * startY + 2f * inv * t * ctrlY + t * t * endY

            // Smooth fade-in and fade-out along the arc
            val envelope = sin(t * PI).toFloat().coerceIn(0f, 1f)
            val baseColor = if (i % 2 == 0) goldColor else mintColor
            val radius = (3.0.dp.toPx() + (i % 2) * 1.1.dp.toPx()) * (0.75f + 0.35f * envelope)

            // Soft outer glow
            drawCircle(
                color = baseColor.copy(alpha = 0.28f * envelope),
                radius = radius * 2.1f,
                center = Offset(x, y),
            )
            // Crisp glowing coin core
            drawCircle(
                color = baseColor.copy(alpha = 0.92f * envelope),
                radius = radius,
                center = Offset(x, y),
            )
            // Tiny specular highlight dot
            drawCircle(
                color = Color.White.copy(alpha = 0.7f * envelope),
                radius = radius * 0.38f,
                center = Offset(x - radius * 0.25f, y - radius * 0.25f),
            )
        }
    }
}
