package com.numberone.numberone.core.ui.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sin
import kotlin.random.Random

private data class NyParticle(
    val xFraction: Float,
    val speed: Float,
    val phase: Float,
    val radius: Float,
    val color: Color
)

@Composable
fun NewYear2027TopBar(
    isAuth: Boolean,
    modifier: Modifier = Modifier
) {
    val show = remember { System.currentTimeMillis() < 1799366400000L }
    if (!show) return

    val goldLight = Color(0xFFF3DFAE)
    val gold = Color(0xFFE5C687)
    val warmGold = Color(0xFFFFD166)
    val cream = Color(0xFFFFF4D2)
    val transition = rememberInfiniteTransition(label = "ny2027_lights")

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        listOf(Color(0xFF0D1017), Color(0xFF231D11), Color(0xFF0D1017))
                    )
                )
                .border(0.5.dp, gold.copy(alpha = 0.35f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = buildAnnotatedString {
                    append("✨ كل عام وأنتم بخير بمناسبة رأس السنة 2027 🎉 — أطيب الأمنيات من ")
                    withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold, color = cream)) {
                        append("Number One")
                    }
                },
                color = goldLight,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
        }

        if (isAuth) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val colors = listOf(goldLight, warmGold, cream)
                repeat(12) { idx ->
                    val alpha by transition.animateFloat(
                        initialValue = 0.35f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 900, delayMillis = idx * 90, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "dot_alpha_$idx"
                    )
                    val scale by transition.animateFloat(
                        initialValue = 0.8f,
                        targetValue = 1.25f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 900, delayMillis = idx * 90, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "dot_scale_$idx"
                    )
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .scale(scale)
                            .alpha(alpha)
                            .background(colors[idx % colors.size], CircleShape)
                    )
                }
            }
        }
    }
}

@Composable
fun NewYear2027Sparkles(
    isAuth: Boolean,
    modifier: Modifier = Modifier
) {
    val show = remember { System.currentTimeMillis() < 1799366400000L }
    if (!show) return

    val count = if (isAuth) 20 else 10
    val palette = listOf(Color(0xFFF3DFAE), Color(0xFFFFD166), Color(0xFFFFF4D2))
    val particles = remember(count) {
        val rnd = Random(2027)
        List(count) {
            NyParticle(
                xFraction = rnd.nextFloat(),
                speed = 0.08f + rnd.nextFloat() * 0.10f,
                phase = rnd.nextFloat() * 6.283185f,
                radius = if (isAuth) (2.2f + rnd.nextFloat() * 3.0f) else (1.6f + rnd.nextFloat() * 2.0f),
                color = palette[it % palette.size]
            )
        }
    }

    val transition = rememberInfiniteTransition(label = "ny2027_fall")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 9000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "fall_progress"
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        for (p in particles) {
            val yNorm = (progress * (p.speed * 10f) + p.phase) % 1f
            val y = yNorm * h
            val sway = sin((progress * 6.283185f) + p.phase) * 14f
            val x = (p.xFraction * w + sway).coerceIn(0f, w)
            val edgeFade = when {
                yNorm < 0.1f -> yNorm / 0.1f
                yNorm > 0.9f -> (1f - yNorm) / 0.1f
                else -> 1f
            }.coerceIn(0f, 1f)

            drawCircle(
                color = p.color.copy(alpha = 0.72f * edgeFade),
                radius = p.radius,
                center = Offset(x, y)
            )
        }
    }
}
